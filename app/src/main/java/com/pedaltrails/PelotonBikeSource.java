package com.pedaltrails;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads cadence, power and resistance from the Peloton bike's own sensors.
 *
 * Peloton does not publish an API for this. The approach mirrors the open-source
 * Grupetto project (github.com/doudar/grupetto): the bike tablet runs a system
 * service, com.onepeloton.affernetservice, which owns the serial link to the
 * bike. We bind to it with a raw Binder and read the same flat "BikeData" parcel
 * that Peloton's own app reads. Any Peloton software update could change this,
 * which is why the app falls back to Bluetooth or on-screen control.
 *
 *  - Bike+ and newer (Build.MODEL contains "PLTN-T", G700, PLTN-ATR):
 *      action ...IBikeInterface, poll transaction 14 every 200 ms.
 *  - Original Bike:
 *      action ...IV1Interface, register a callback (transaction 1); the service
 *      then calls us back with transaction 1 (onSensorDataChange).
 *
 * The BikeData parcel starts: long rpm, long power (watts x100), long stepper
 * position, long load cell, int current resistance, int target resistance.
 */
public class PelotonBikeSource implements MetricSource {
    private static final String TAG = "PedalTrails.Peloton";

    public static final String PKG = "com.onepeloton.affernetservice";
    static final String ACTION_V2 = PKG + ".IBikeInterface";
    static final String ACTION_V1 = PKG + ".IV1Interface";
    static final String CALLBACK_V1 = PKG + ".IV1Callback";
    static final int V2_READ_BIKE_DATA = 14;
    static final int V1_REGISTER = 1;
    static final int V1_UNREGISTER = 2;
    static final int V1_ON_SENSOR_DATA = 1;
    static final long FIRST_DATA_TIMEOUT_MS = 6000;

    private enum Proto { V1, V2 }

    private final Context context;
    private final String modelPref;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Proto> toTry = new ArrayList<Proto>();
    private Listener listener;
    private volatile boolean running;

    private Proto current;
    private ServiceConnection connection;
    private volatile IBinder service;
    private volatile long lastDataAt;
    private Thread pollThread;
    private final Binder v1Callback = new V1Callback();

    public PelotonBikeSource(Context context, String modelPref) {
        this.context = context.getApplicationContext();
        this.modelPref = modelPref;
    }

    /** True if this tablet looks like a Peloton with the sensor service installed. */
    public static boolean isAvailable(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return "Peloton".equalsIgnoreCase(Build.BRAND);
        }
    }

    public static boolean looksLikeBikePlus() {
        String m = Build.MODEL == null ? "" : Build.MODEL;
        String mu = m.toUpperCase(java.util.Locale.US);
        return mu.contains("PLTN-T") || mu.contains("G700") || mu.startsWith("PLTN-ATR");
    }

    @Override public String name() {
        if (current == Proto.V2) return "Peloton Bike+";
        if (current == Proto.V1) return "Peloton Bike";
        return "Peloton bike";
    }

    @Override public void start(Listener l) {
        listener = l;
        running = true;
        toTry.clear();
        if (Prefs.MODEL_V1.equals(modelPref)) {
            toTry.add(Proto.V1);
        } else if (Prefs.MODEL_V2.equals(modelPref)) {
            toTry.add(Proto.V2);
        } else if (looksLikeBikePlus()) {
            toTry.add(Proto.V2);
            toTry.add(Proto.V1);
        } else {
            toTry.add(Proto.V1);
            toTry.add(Proto.V2);
        }
        tryNext();
    }

    @Override public void stop() {
        running = false;
        main.removeCallbacksAndMessages(null);
        disconnect();
    }

    private void tryNext() {
        disconnect();
        if (!running) return;
        if (toTry.isEmpty()) {
            listener.onFailed("Couldn't read the Peloton's sensors on this software version.");
            return;
        }
        current = toTry.remove(0);
        listener.onStatus("Connecting to " + name() + "...");
        Intent intent = buildIntent(current);
        connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder b) {
                service = b;
                Log.i(TAG, "Connected " + current + " via " + n);
                if (current == Proto.V2) startPolling(); else registerV1();
            }
            @Override public void onServiceDisconnected(ComponentName n) {
                service = null;
                if (running) listener.onStatus(name() + " disconnected; retrying...");
            }
        };
        boolean ok;
        try {
            ok = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
        } catch (SecurityException e) {
            Log.w(TAG, "bind refused", e);
            ok = false;
        }
        if (!ok) {
            Log.w(TAG, "bindService false for " + current);
            connection = null;
            tryNext();
            return;
        }
        final Proto attempt = current;
        lastDataAt = 0;
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (running && current == attempt && lastDataAt == 0) {
                    Log.w(TAG, "No data from " + attempt + "; trying next");
                    tryNext();
                }
            }
        }, FIRST_DATA_TIMEOUT_MS);
        main.removeCallbacks(staleCheck);
        main.postDelayed(staleCheck, 3000);
    }

    private final Runnable staleCheck = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (lastDataAt > 0 && SystemClock.elapsedRealtime() - lastDataAt > 4000) {
                listener.onStatus(name() + ": no data");
            }
            main.postDelayed(this, 2000);
        }
    };

    private Intent buildIntent(Proto p) {
        String action = p == Proto.V2 ? ACTION_V2 : ACTION_V1;
        Intent probe = new Intent(action);
        List<ResolveInfo> found = context.getPackageManager().queryIntentServices(probe, 0);
        if (found != null) {
            for (ResolveInfo ri : found) {
                if (ri.serviceInfo != null && PKG.equals(ri.serviceInfo.packageName)) {
                    return new Intent(action).setComponent(
                            new ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name));
                }
            }
        }
        return new Intent(action).setPackage(PKG);
    }

    private void disconnect() {
        Thread t = pollThread;
        pollThread = null;
        if (t != null) t.interrupt();
        if (current == Proto.V1 && service != null) {
            try { transactV1(V1_UNREGISTER); } catch (Exception ignored) {}
        }
        if (connection != null) {
            try { context.unbindService(connection); } catch (Exception ignored) {}
            connection = null;
        }
        service = null;
    }

    private void deliver(Parcel p, boolean v1) {
        long rpm = p.readLong();
        long power = p.readLong();
        p.readLong(); // stepper motor position
        p.readLong(); // load cell reading
        int currentRes = p.readInt();
        int targetRes = p.readInt();
        float resistance = v1 ? currentRes : targetRes;
        boolean first = lastDataAt == 0;
        lastDataAt = SystemClock.elapsedRealtime();
        if (first) listener.onStatus(name() + " connected");
        listener.onMetrics(new Metrics(rpm, power / 100f, resistance));
    }

    // ---- Bike+ : polling ----

    private void startPolling() {
        final Thread t = new Thread(new Runnable() {
            @Override public void run() {
                int errors = 0;
                while (running && pollThread == Thread.currentThread()) {
                    IBinder b = service;
                    if (b == null) { sleep(500); continue; }
                    Parcel data = Parcel.obtain();
                    Parcel reply = Parcel.obtain();
                    try {
                        data.writeInterfaceToken(ACTION_V2);
                        if (!b.transact(V2_READ_BIKE_DATA, data, reply, 0)) {
                            throw new IllegalStateException("transaction rejected");
                        }
                        reply.readException();
                        if (reply.readInt() != 0) deliver(reply, false);
                        errors = 0;
                    } catch (Exception e) {
                        errors++;
                        Log.w(TAG, "Bike+ read failed (" + errors + ")", e);
                        if (errors >= 10) {
                            main.post(new Runnable() { @Override public void run() {
                                if (running) tryNext();
                            }});
                            break;
                        }
                    } finally {
                        data.recycle();
                        reply.recycle();
                    }
                    sleep(200);
                }
            }
        }, "PelotonPoller");
        pollThread = t;
        t.start();
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    // ---- Original Bike : callback ----

    private void registerV1() {
        try {
            transactV1(V1_REGISTER);
        } catch (Exception e) {
            Log.w(TAG, "V1 register failed", e);
            main.post(new Runnable() { @Override public void run() { if (running) tryNext(); } });
        }
    }

    private void transactV1(int code) throws Exception {
        IBinder b = service;
        if (b == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ACTION_V1);
            data.writeStrongBinder(v1Callback);
            data.writeString("PedalTrails");
            if (!b.transact(code, data, reply, 0)) throw new IllegalStateException("rejected");
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private class V1Callback extends Binder {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == V1_ON_SENSOR_DATA) {
                try {
                    data.enforceInterface(CALLBACK_V1);
                    if (data.readInt() != 0 && running) deliver(data, true);
                    return true;
                } catch (Exception e) {
                    Log.w(TAG, "bad V1 data", e);
                    return false;
                }
            }
            if (code == 2 || code == 3) { // sensor error / calibration status: ignore
                return true;
            }
            try {
                return super.onTransact(code, data, reply, flags);
            } catch (android.os.RemoteException e) {
                return false;
            }
        }
    }
}
