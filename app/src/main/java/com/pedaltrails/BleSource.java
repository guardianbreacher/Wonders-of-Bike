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

import android.util.SparseArray;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bluetooth fallback. Works with the standard sensors most fitness gear speaks:
 *  - FTMS smart bikes / trainers (Indoor Bike Data 0x2AD2): cadence, power, resistance
 *  - Cycling Speed & Cadence sensors (0x2A5B), e.g. a cheap crank-arm cadence pod
 *  - Cycling Power meters (0x2A63) with crank revolution data
 * Brand formats on top of the standards:
 *  - Echelon bikes (their own GATT service). Echelon's July 2025 firmware adds an
 *    authentication lock; locked bikes are detected and reported, not unlocked.
 *  - Keiser M3i / M3 bikes, which never connect: they broadcast their numbers in
 *    Bluetooth advertisements, which we listen to.
 * Bridges such as QZ that re-broadcast a bike as FTMS work as plain FTMS bikes.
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
    static final UUID ECH_SVC = UUID.fromString("0bf669f1-45f2-11e7-9598-0800200c9a66");
    static final UUID ECH_WRITE = UUID.fromString("0bf669f2-45f2-11e7-9598-0800200c9a66");
    static final UUID ECH_NOTIFY1 = UUID.fromString("0bf669f3-45f2-11e7-9598-0800200c9a66");
    static final UUID ECH_NOTIFY2 = UUID.fromString("0bf669f4-45f2-11e7-9598-0800200c9a66");
    static final int KEISER_COMPANY = 0x0102;

    public static final String KIND_STANDARD = "standard";
    public static final String KIND_ECHELON = "echelon";
    public static final String KIND_KEISER = "keiser";

    /** Kind of each device seen in the last scan, by address (Settings saves it). */
    private static final Map<String, String> seenKinds = new HashMap<String, String>();
    public static String kindFor(String address) {
        synchronized (seenKinds) { String k = seenKinds.get(address); return k == null ? KIND_STANDARD : k; }
    }

    static UUID uuid16(int v) {
        return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", v));
    }

    private final Context context;
    private final String savedAddress;
    private String kind;
    private final ArrayDeque<Runnable> gattOps = new ArrayDeque<Runnable>();
    private boolean gattBusy;
    private BluetoothGattCharacteristic echWrite;
    private int echCounter = 1;
    private boolean echPolling;
    private ScanCallback keiserScan;
    private long lastKeiserAt;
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
        this(c, savedAddress, KIND_STANDARD);
    }

    public BleSource(Context c, String savedAddress, String kind) {
        this.context = c.getApplicationContext();
        this.savedAddress = savedAddress;
        this.kind = kind == null ? KIND_STANDARD : kind;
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
            if (KIND_KEISER.equals(kind)) listenKeiser(savedAddress);
            else connect(a.getRemoteDevice(savedAddress));
        } else {
            l.onStatus("Looking for a Bluetooth sensor...");
            autoScan = scan(context, new ScanListener() {
                @Override public void onFound(BluetoothDevice d, String label) {
                    if (gatt != null || keiserScan != null) return;
                    stopScan();
                    kind = kindFor(d.getAddress());
                    if (KIND_KEISER.equals(kind)) listenKeiser(d.getAddress());
                    else connect(d);
                }
            });
            if (autoScan == null) { l.onFailed("Bluetooth scanning isn't available."); return; }
            main.postDelayed(new Runnable() { @Override public void run() {
                if (running && gatt == null && keiserScan == null) {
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
        if (keiserScan != null) { stopScan(context, keiserScan); keiserScan = null; }
        synchronized (gattOps) { gattOps.clear(); gattBusy = false; }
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
        // No filter: brand bikes (Echelon, Keiser) are recognised by name and data,
        // which scan filters can't match on. Unrecognised devices are ignored.
        ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                BluetoothDevice d = r.getDevice();
                ScanRecord rec = r.getScanRecord();
                String n = d.getName();
                if ((n == null || n.length() == 0) && rec != null) n = rec.getDeviceName();
                String what = classify(n, rec);
                if (what == null) return;
                String k = what.startsWith("Echelon") ? KIND_ECHELON : what.startsWith("Keiser") ? KIND_KEISER : KIND_STANDARD;
                synchronized (seenKinds) { seenKinds.put(d.getAddress(), k); }
                if (n == null || n.length() == 0) n = d.getAddress();
                l.onFound(d, n + " (" + what + ")");
            }
        };
        try {
            s.startScan(null, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        } catch (SecurityException e) {
            Log.w(TAG, "scan not permitted", e);
            return null;
        }
        return cb;
    }

    /** What a scanned device is, or null if it isn't something we can read. */
    static String classify(String name, ScanRecord rec) {
        List<ParcelUuid> u = rec == null ? null : rec.getServiceUuids();
        if (u != null) {
            if (u.contains(new ParcelUuid(FTMS))) return "smart bike";
            if (u.contains(new ParcelUuid(ECH_SVC))) return "Echelon bike";
            if (u.contains(new ParcelUuid(CPS))) return "power meter";
            if (u.contains(new ParcelUuid(CSC))) return "cadence sensor";
        }
        if (isEchelonBikeName(name)) return "Echelon bike";
        if (name != null && name.startsWith("M3") && rec != null) {
            SparseArray<byte[]> m = rec.getManufacturerSpecificData();
            if (m != null && m.get(KEISER_COMPANY) != null) return "Keiser M3 bike";
        }
        return null;
    }

    /** Echelon names its bikes ECH-...; its rowers, treadmills and stair climbers are excluded. */
    static boolean isEchelonBikeName(String n) {
        if (n == null) return false;
        String u = n.toUpperCase(java.util.Locale.US);
        if (!u.startsWith("ECH")) return false;
        return !(u.startsWith("ECH-ROW") || u.startsWith("ECH-STRIDE") || u.startsWith("ECH-UK-")
                || u.startsWith("ECH-FR-") || u.startsWith("ECH-SD-SPT") || u.startsWith("ECH-STAIR"));
    }

    // ---------- Keiser M3: listen to advertisements, never connect ----------

    private void listenKeiser(final String address) {
        BluetoothAdapter a = adapter(context);
        BluetoothLeScanner s = a == null ? null : a.getBluetoothLeScanner();
        if (s == null) { listener.onFailed("Bluetooth scanning isn't available."); return; }
        deviceName = "Keiser M3";
        List<ScanFilter> f = new ArrayList<ScanFilter>();
        f.add(new ScanFilter.Builder().setDeviceAddress(address).build());
        keiserScan = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                ScanRecord rec = r.getScanRecord();
                if (rec == null) return;
                byte[] data = rec.getManufacturerSpecificData(KEISER_COMPANY);
                Metrics m = data == null ? null : parseKeiser(data);
                if (m == null) return;
                if (lastKeiserAt == 0) listener.onStatus("Keiser M3 connected");
                lastKeiserAt = SystemClock.elapsedRealtime();
                listener.onMetrics(m);
            }
        };
        try {
            s.startScan(f, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), keiserScan);
        } catch (SecurityException e) {
            listener.onFailed("Bluetooth scanning isn't permitted.");
            return;
        }
        listener.onStatus("Listening for the Keiser M3... start pedaling to wake it.");
        // Keiser bikes go quiet when you stop; report zero cadence rather than freezing.
        main.postDelayed(new Runnable() { @Override public void run() {
            if (!running || keiserScan == null) return;
            if (lastKeiserAt > 0 && SystemClock.elapsedRealtime() - lastKeiserAt > 4000)
                listener.onMetrics(new Metrics(0, 0, Float.NaN));
            main.postDelayed(this, 1000);
        }}, 1000);
    }

    /**
     * Keiser M3i broadcast (manufacturer data, company 0x0102 already stripped by Android,
     * or still present as 02 01). Cadence and heart rate are in tenths.
     */
    static Metrics parseKeiser(byte[] b) {
        int i = 0;
        if (b.length >= 2 && u8(b, 0) == 2 && u8(b, 1) == 1) i = 2;
        if (b.length < i + 16) return null;
        int major = u8(b, i), minor = u8(b, i + 1);
        if (major != 0x06) return null;
        i += 2;                                     // now at data type
        float rpm = u16(b, i + 2) / 10f;
        int pulse = u16(b, i + 4);
        float power = u16(b, i + 6);
        float gear = (minor >= 0x21 && b.length > i + 14) ? u8(b, i + 14) : Float.NaN;
        float hr = pulse > 0 ? pulse / 10f : Float.NaN;
        return new Metrics(rpm, power, gear, hr, SystemClock.elapsedRealtime());
    }

    // ---------- Echelon ----------

    /** Echelon frames: F0, command, length, data..., checksum (sum of the bytes before it). */
    static byte[] echelonFrame(int cmd, int... data) {
        byte[] f = new byte[data.length + 4];
        f[0] = (byte) 0xF0; f[1] = (byte) cmd; f[2] = (byte) data.length;
        for (int k = 0; k < data.length; k++) f[3 + k] = (byte) data[k];
        int sum = 0;
        for (int k = 0; k < f.length - 1; k++) sum += f[k] & 0xFF;
        f[f.length - 1] = (byte) sum;
        return f;
    }

    /** Result of one Echelon notification: metrics, LOCKED, or null for frames we ignore. */
    static final Metrics ECHELON_LOCKED = new Metrics(Float.NaN, Float.NaN, Float.NaN, -1);
    static float echelonResistance = Float.NaN;
    static float echelonCadence = 0;

    static Metrics parseEchelon(byte[] b) {
        if (b.length < 2 || u8(b, 0) != 0xF0) return null;
        int cmd = u8(b, 1);
        if (cmd == 0xE0 && b.length == 8) return ECHELON_LOCKED;   // authentication challenge
        if (cmd == 0xD2 && b.length == 5) {
            echelonResistance = u8(b, 3);
            return new Metrics(echelonCadence, Float.NaN, echelonResistance, Float.NaN, SystemClock.elapsedRealtime());
        }
        if (cmd == 0xD1 && b.length == 13) {
            echelonCadence = u8(b, 10);
            return new Metrics(echelonCadence, Float.NaN, echelonResistance, Float.NaN, SystemClock.elapsedRealtime());
        }
        return null;
    }

    private void queue(Runnable op) {
        synchronized (gattOps) {
            gattOps.add(op);
            if (gattBusy) return;
            gattBusy = true;
        }
        nextOp();
    }

    private void nextOp() {
        Runnable r;
        synchronized (gattOps) {
            r = gattOps.poll();
            if (r == null) { gattBusy = false; return; }
        }
        try { r.run(); } catch (Exception e) { Log.w(TAG, "gatt op", e); nextOp(); }
    }

    private void queueNotify(final BluetoothGatt g, final BluetoothGattCharacteristic ch) {
        queue(new Runnable() { @Override public void run() {
            g.setCharacteristicNotification(ch, true);
            BluetoothGattDescriptor desc = ch.getDescriptor(CCCD);
            if (desc == null) { nextOp(); return; }
            boolean indicate = (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0;
            desc.setValue(indicate ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if (!g.writeDescriptor(desc)) nextOp();
        }});
    }

    private void queueWrite(final BluetoothGatt g, final byte[] data) {
        queue(new Runnable() { @Override public void run() {
            if (echWrite == null) { nextOp(); return; }
            echWrite.setValue(data);
            echWrite.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            if (!g.writeCharacteristic(echWrite)) nextOp();
        }});
    }

    private void startEchelon(final BluetoothGatt g, BluetoothGattService svc) {
        deviceName = deviceName.startsWith("ECH") ? "Echelon " + deviceName : deviceName;
        echWrite = svc.getCharacteristic(ECH_WRITE);
        BluetoothGattCharacteristic n1 = svc.getCharacteristic(ECH_NOTIFY1);
        BluetoothGattCharacteristic n2 = svc.getCharacteristic(ECH_NOTIFY2);
        if (n1 != null) queueNotify(g, n1);
        if (n2 != null) queueNotify(g, n2);
        byte[] a1 = echelonFrame(0xA1), a3 = echelonFrame(0xA3);
        queueWrite(g, a1); queueWrite(g, a1); queueWrite(g, a1); queueWrite(g, a1);
        queueWrite(g, a3); queueWrite(g, a1);
        queueWrite(g, echelonFrame(0xB0, 0x01));
        if (echPolling) { listener.onStatus(deviceName + " connected"); return; }
        echPolling = true;
        main.postDelayed(new Runnable() { @Override public void run() {
            if (!running || gatt != g) { echPolling = false; return; }
            queueWrite(g, echelonFrame(0xA0, echCounter));
            echCounter = echCounter >= 255 ? 1 : echCounter + 1;
            main.postDelayed(this, 1000);
        }}, 1500);
        listener.onStatus(deviceName + " connected");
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
                synchronized (gattOps) { gattOps.clear(); gattBusy = false; }
                listener.onStatus(deviceName + " disconnected; reconnecting...");
            }
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) { nextOp(); }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { nextOp(); }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattCharacteristic ch = find(g, FTMS, INDOOR_BIKE_DATA);
            BluetoothGattService ech = g.getService(ECH_SVC);
            if (ch == null && ech != null) { startEchelon(g, ech); return; }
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
                else if (ECH_NOTIFY1.equals(u) || ECH_NOTIFY2.equals(u)) {
                    Metrics m = parseEchelon(v);
                    if (m == ECHELON_LOCKED) {
                        running = false;
                        listener.onFailed("This Echelon bike has Echelon's 2025 firmware lock, which stops it sharing "
                                + "pedaling data with any app but Echelon's. Wonders of Exercise can't read it. "
                                + "A clip-on Bluetooth cadence sensor works instead.");
                    } else if (m != null) listener.onMetrics(m);
                }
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
