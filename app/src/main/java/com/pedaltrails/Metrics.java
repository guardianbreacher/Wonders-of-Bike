package com.pedaltrails;

import android.os.SystemClock;

/** One reading from whatever is measuring the rider. Unknown values are NaN. */
public final class Metrics {
    public final float cadence;    // pedal revolutions per minute
    public final float power;      // watts
    public final float resistance; // bike resistance, 0-100 on Peloton
    public final float heartRate;  // beats per minute, from a smart bike that reports it
    public final long timeMs;      // SystemClock.elapsedRealtime() when read

    public Metrics(float cadence, float power, float resistance) {
        this(cadence, power, resistance, SystemClock.elapsedRealtime());
    }

    public Metrics(float cadence, float power, float resistance, long timeMs) {
        this(cadence, power, resistance, Float.NaN, timeMs);
    }

    public Metrics(float cadence, float power, float resistance, float heartRate, long timeMs) {
        this.cadence = cadence;
        this.power = power;
        this.resistance = resistance;
        this.heartRate = heartRate;
        this.timeMs = timeMs;
    }

    public static final Metrics EMPTY = new Metrics(Float.NaN, Float.NaN, Float.NaN, 0);

    public boolean isFresh(long maxAgeMs) {
        return timeMs > 0 && SystemClock.elapsedRealtime() - timeMs <= maxAgeMs;
    }
}
