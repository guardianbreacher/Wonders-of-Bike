package com.pedaltrails;

/**
 * Something that tells us how fast the rider is pedaling: the Peloton's own
 * sensors, a Bluetooth sensor, or the on-screen control.
 * Callbacks may arrive on any thread.
 */
public interface MetricSource {
    interface Listener {
        void onMetrics(Metrics m);
        /** Short human-readable status, e.g. "Peloton Bike+ connected". */
        void onStatus(String status);
        /** The source cannot work on this device; the caller should fall back. */
        void onFailed(String reason);
    }

    String name();
    void start(Listener listener);
    void stop();
}
