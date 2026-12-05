package com.pedaltrails;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A Bluetooth heart-rate strap or watch (standard Heart Rate service 0x180D).
 * Runs alongside whatever measures cadence. Some straps accept only one
 * connection at a time: if the Peloton's own app is connected to it, close that first.
 */
public class HeartRateMonitor {
    private static final String TAG = "PedalTrails.HR";
    static final UUID HR_SERVICE = BleSource.uuid16(0x180D);
    static final UUID HR_MEASUREMENT = BleSource.uuid16(0x2A37);

    private final Context context;
    private final String address;
    private BluetoothGatt gatt;
    private volatile float bpm = Float.NaN;
    private volatile long at;
    private volatile String status = "";

    public HeartRateMonitor(Context c, String address) {
        context = c.getApplicationContext();
        this.address = address;
    }

    /** Latest heart rate, or NaN if none in the last 5 seconds. */
    public float bpm() {
        return SystemClock.elapsedRealtime() - at < 5000 ? bpm : Float.NaN;
    }

    public String status() { return status; }

    public void start() {
        BluetoothAdapter a = BleSource.adapter(context);
        if (a == null || !a.isEnabled() || address == null || address.length() == 0) return;
        try {
            status = "Heart rate: connecting";
            gatt = a.getRemoteDevice(address).connectGatt(context, true, cb, BluetoothDevice.TRANSPORT_LE);
        } catch (Exception e) {
            Log.w(TAG, "connect failed", e);
            status = "Heart rate: can't connect";
        }
    }

    public void stop() {
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int s, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) g.discoverServices();
            else if (state == BluetoothProfile.STATE_DISCONNECTED) status = "Heart rate: reconnecting";
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int s) {
            BluetoothGattService svc = g.getService(HR_SERVICE);
            BluetoothGattCharacteristic ch = svc == null ? null : svc.getCharacteristic(HR_MEASUREMENT);
            if (ch == null) { status = "Heart rate: not a heart-rate device"; return; }
            g.setCharacteristicNotification(ch, true);
            BluetoothGattDescriptor d = ch.getDescriptor(BleSource.CCCD);
            if (d != null) {
                d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                g.writeDescriptor(d);
            }
            status = "Heart rate connected";
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v == null || v.length < 2) return;
            bpm = parse(v);
            at = SystemClock.elapsedRealtime();
        }
    };

    /** Heart Rate Measurement: flags bit 0 = 16-bit value. */
    static float parse(byte[] v) {
        return (v[0] & 0x01) != 0 ? BleSource.u16(v, 1) : (v[1] & 0xFF);
    }

    // ---- scanning (Settings) ----

    public static ScanCallback scan(Context c, final BleSource.ScanListener l) {
        BluetoothAdapter a = BleSource.adapter(c);
        if (a == null || !a.isEnabled()) return null;
        BluetoothLeScanner s = a.getBluetoothLeScanner();
        if (s == null) return null;
        List<ScanFilter> f = new ArrayList<ScanFilter>();
        f.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(HR_SERVICE)).build());
        ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                BluetoothDevice d = r.getDevice();
                String n = d.getName();
                if ((n == null || n.length() == 0) && r.getScanRecord() != null) n = r.getScanRecord().getDeviceName();
                if (n == null || n.length() == 0) n = d.getAddress();
                l.onFound(d, n + " (heart rate)");
            }
        };
        try {
            s.startScan(f, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        } catch (SecurityException e) {
            return null;
        }
        return cb;
    }
}
