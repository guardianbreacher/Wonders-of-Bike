package com.pedaltrails;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Bluetooth fallback. Works with the standard sensors most fitness gear speaks:
 *  - FTMS smart bikes / trainers (Indoor Bike Data 0x2AD2): cadence, power, resistance
 *  - Cycling Speed & Cadence sensors (0x2A5B), e.g. a cheap crank-arm cadence pod
 *  - Cycling Power meters (0x2A63) with crank revolution data
 * Also works with Grupetto running on the Peloton, which re-broadcasts the
 * bike's own data as an FTMS bike.
 */
public class BleSource implements MetricSource {
    private static final String TAG = "PedalTrails.BLE";

    static final UUID FTMS = uuid16(0x1826);
    static final UUID CSC = uuid16(0x1816);
    static final UUID CPS = uuid16(0x1818);
    static final UUID INDOOR_BIKE_DATA = uuid16(0x2AD2);
    static final UUID CSC_MEASUREMENT = uuid16(0x2A5B);
    static final UUID CPS_MEASUREMENT = uuid16(0x2A63);
    static final UUID CCCD = uuid16(0x2902);

    static UUID uuid16(int v) {
        return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", v));
    }

    private final Context context;
    private final String savedAddress;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private volatile boolean running;
    private BluetoothGatt gatt;
    private String deviceName = "Bluetooth sensor";
    private ScanCallback autoScan;

    // crank revolution tracking for CSC / CPS
    private int lastCrankRevs = -1;
    private int lastCrankTime = -1;
    private long lastCrankChangeAt;
    private float crankCadence;
    private float lastPower = Float.NaN;

    public BleSource(Context c, String savedAddress) {
        this.context = c.getApplicationContext();
        this.savedAddress = savedAddress;
    }

    @Override public String name() { return deviceName; }

    static BluetoothAdapter adapter(Context c) {
        BluetoothManager m = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    @Override public void start(Listener l) {
        listener = l;
        running = true;
        BluetoothAdapter a = adapter(context);
        if (a == null) { l.onFailed("This device has no Bluetooth."); return; }
        if (!a.isEnabled()) { l.onFailed("Bluetooth is turned off."); return; }
        if (savedAddress != null && savedAddress.length() > 0) {
            connect(a.getRemoteDevice(savedAddress));
        } else {
            l.onStatus("Looking for a Bluetooth sensor...");
            autoScan = scan(context, new ScanListener() {
                @Override public void onFound(BluetoothDevice d, String label) {
                    stopScan();
                    connect(d);
                }
            });
            if (autoScan == null) { l.onFailed("Bluetooth scanning isn't available."); return; }
            main.postDelayed(new Runnable() { @Override public void run() {
                if (running && gatt == null) {
                    stopScan();
                    listener.onFailed("No Bluetooth cadence sensor found.");
                }
            }}, 15000);
        }
    }

    private void stopScan() {
        if (autoScan != null) {
            stopScan(context, autoScan);
            autoScan = null;
        }
    }

    @Override public void stop() {
        running = false;
        main.removeCallbacksAndMessages(null);
        stopScan();
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
    }

    // ---------- scanning (also used by Settings) ----------

    public interface ScanListener { void onFound(BluetoothDevice device, String label); }

    /** Scans for fitness sensors. Returns the callback to pass to stopScan, or null. */
    public static ScanCallback scan(Context c, final ScanListener l) {
        BluetoothAdapter a = adapter(c);
        if (a == null || !a.isEnabled()) return null;
        BluetoothLeScanner s = a.getBluetoothLeScanner();
        if (s == null) return null;
        List<ScanFilter> filters = new ArrayList<ScanFilter>();
        filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(FTMS)).build());
        filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(CSC)).build());
        filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(CPS)).build());
        ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                BluetoothDevice d = r.getDevice();
                ScanRecord rec = r.getScanRecord();
                String n = d.getName();
                if ((n == null || n.length() == 0) && rec != null) n = rec.getDeviceName();
                if (n == null || n.length() == 0) n = d.getAddress();
                String kind = "sensor";
                if (rec != null && rec.getServiceUuids() != null) {
                    List<ParcelUuid> u = rec.getServiceUuids();
                    if (u.contains(new ParcelUuid(FTMS))) kind = "smart bike";
                    else if (u.contains(new ParcelUuid(CPS))) kind = "power meter";
                    else if (u.contains(new ParcelUuid(CSC))) kind = "cadence sensor";
                }
                l.onFound(d, n + " (" + kind + ")");
            }
        };
        try {
            s.startScan(filters, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        } catch (SecurityException e) {
            Log.w(TAG, "scan not permitted", e);
            return null;
        }
        return cb;
    }

    public static void stopScan(Context c, ScanCallback cb) {
        BluetoothAdapter a = adapter(c);
        if (a == null || cb == null) return;
        try {
            BluetoothLeScanner s = a.getBluetoothLeScanner();
            if (s != null) s.stopScan(cb);
        } catch (Exception ignored) {}
    }

    // ---------- connection ----------

    private void connect(BluetoothDevice d) {
        if (!running) return;
        if (d.getName() != null) deviceName = d.getName();
        listener.onStatus("Connecting to " + deviceName + "...");
        gatt = d.connectGatt(context, true, callback, BluetoothDevice.TRANSPORT_LE);
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED && running) {
                listener.onStatus(deviceName + " disconnected; reconnecting...");
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattCharacteristic ch = find(g, FTMS, INDOOR_BIKE_DATA);
            if (ch == null) ch = find(g, CSC, CSC_MEASUREMENT);
            if (ch == null) ch = find(g, CPS, CPS_MEASUREMENT);
            if (ch == null) {
                listener.onFailed(deviceName + " doesn't report cadence.");
                return;
            }
            g.setCharacteristicNotification(ch, true);
            BluetoothGattDescriptor desc = ch.getDescriptor(CCCD);
            if (desc != null) {
                boolean indicate = (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0;
                desc.setValue(indicate ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                        : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                g.writeDescriptor(desc);
            }
            listener.onStatus(deviceName + " connected");
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v == null) return;
            try {
                UUID u = ch.getUuid();
                if (INDOOR_BIKE_DATA.equals(u)) listener.onMetrics(parseIndoorBike(v));
                else if (CSC_MEASUREMENT.equals(u)) listener.onMetrics(parseCsc(v));
                else if (CPS_MEASUREMENT.equals(u)) listener.onMetrics(parseCps(v));
            } catch (Exception e) {
                Log.w(TAG, "parse error", e);
            }
        }
    };

    private static BluetoothGattCharacteristic find(BluetoothGatt g, UUID svc, UUID chr) {
        BluetoothGattService s = g.getService(svc);
        return s == null ? null : s.getCharacteristic(chr);
    }

    // ---------- parsing (all little-endian, per Bluetooth SIG specs) ----------

    static int u8(byte[] b, int i) { return b[i] & 0xFF; }
    static int u16(byte[] b, int i) { return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8); }
    static int s16(byte[] b, int i) { return (short) u16(b, i); }

    /** FTMS Indoor Bike Data. */
    static Metrics parseIndoorBike(byte[] b) {
        int flags = u16(b, 0);
        int i = 2;
        float cadence = Float.NaN, power = Float.NaN, resistance = Float.NaN;
        if ((flags & 0x0001) == 0) i += 2;          // instantaneous speed (present when bit clear)
        if ((flags & 0x0002) != 0) i += 2;          // average speed
        if ((flags & 0x0004) != 0) { cadence = u16(b, i) / 2f; i += 2; }
        if ((flags & 0x0008) != 0) i += 2;          // average cadence
        if ((flags & 0x0010) != 0) i += 3;          // total distance
        if ((flags & 0x0020) != 0) { resistance = s16(b, i); i += 2; }
        if ((flags & 0x0040) != 0) { power = s16(b, i); i += 2; }
        if ((flags & 0x0080) != 0) i += 2;          // average power
        if ((flags & 0x0100) != 0) i += 5;          // expended energy
        float hr = Float.NaN;
        if ((flags & 0x0200) != 0 && i < b.length) hr = u8(b, i); // heart rate, if the bike has a strap paired
        return new Metrics(cadence, power, resistance, hr, SystemClock.elapsedRealtime());
    }

    /** Cycling Speed and Cadence Measurement. */
    Metrics parseCsc(byte[] b) {
        int flags = u8(b, 0);
        int i = 1;
        if ((flags & 0x01) != 0) i += 6;            // wheel revolutions + event time
        if ((flags & 0x02) != 0) updateCrank(u16(b, i), u16(b, i + 2));
        return new Metrics(currentCrankCadence(), Float.NaN, Float.NaN);
    }

    /** Cycling Power Measurement. */
    Metrics parseCps(byte[] b) {
        int flags = u16(b, 0);
        lastPower = s16(b, 2);
        int i = 4;
        if ((flags & 0x0001) != 0) i += 1;          // pedal power balance
        if ((flags & 0x0004) != 0) i += 2;          // accumulated torque
        if ((flags & 0x0010) != 0) i += 6;          // wheel revolution data
        if ((flags & 0x0020) != 0) updateCrank(u16(b, i), u16(b, i + 2));
        return new Metrics(currentCrankCadence(), lastPower, Float.NaN);
    }

    private void updateCrank(int revs, int time1024) {
        long now = SystemClock.elapsedRealtime();
        if (lastCrankRevs >= 0) {
            int dRevs = (revs - lastCrankRevs) & 0xFFFF;
            int dTime = (time1024 - lastCrankTime) & 0xFFFF;
            if (dRevs > 0 && dTime > 0) {
                crankCadence = dRevs * 60f * 1024f / dTime;
                lastCrankChangeAt = now;
            }
        } else {
            lastCrankChangeAt = now;
        }
        lastCrankRevs = revs;
        lastCrankTime = time1024;
    }

    private float currentCrankCadence() {
        // No new crank revolution for 3 s means the rider stopped.
        if (SystemClock.elapsedRealtime() - lastCrankChangeAt > 8000) crankCadence = 0;
        return crankCadence;
    }
}
