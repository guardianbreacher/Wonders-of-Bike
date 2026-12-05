package com.pedaltrails;

import android.content.Context;

/** Picks the cadence source from settings. */
public final class Sources {
    private Sources() {}

    public static MetricSource create(Context c, Prefs p) {
        String src = p.source();
        if (Prefs.SRC_PELOTON.equals(src)) return new PelotonBikeSource(c, p.pelotonModel());
        if (Prefs.SRC_BLE.equals(src)) return new BleSource(c, p.bleAddress(), p.bleKind());
        if (Prefs.SRC_MANUAL.equals(src)) return new ManualSource();
        // Auto: the bike's own sensors on a Peloton, else a saved Bluetooth sensor, else on-screen.
        if (PelotonBikeSource.isAvailable(c)) return new PelotonBikeSource(c, p.pelotonModel());
        if (p.bleAddress().length() > 0) return new BleSource(c, p.bleAddress(), p.bleKind());
        return new ManualSource();
    }
}
