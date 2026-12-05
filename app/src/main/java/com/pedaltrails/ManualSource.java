package com.pedaltrails;

import android.os.Handler;
import android.os.Looper;

/** On-screen cadence: the rider (or a tester at a desk) sets it with buttons. */
public class ManualSource implements MetricSource {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile float cadence = 0;
    private Listener listener;
    private boolean running;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            Listener l = listener;
            if (l != null) l.onMetrics(new Metrics(cadence, Float.NaN, Float.NaN));
            handler.postDelayed(this, 250);
        }
    };

    @Override public String name() { return "On-screen control"; }

    public float getCadence() { return cadence; }

    public void setCadence(float rpm) {
        cadence = Math.max(0, Math.min(150, rpm));
    }

    @Override public void start(Listener l) {
        listener = l;
        running = true;
        l.onStatus("On-screen control");
        handler.post(tick);
    }

    @Override public void stop() {
        running = false;
        handler.removeCallbacks(tick);
    }
}
