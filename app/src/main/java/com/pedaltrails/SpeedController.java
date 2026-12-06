package com.pedaltrails;

/**
 * Turns pedaling into video playback speed, with a bit of momentum so the
 * trail glides rather than jerks: it speeds up quickly when you push and
 * coasts down gently when you ease off, like a real bike.
 */
public class SpeedController {
    /** Below this the video is paused (you've coasted to a stop). */
    public static final float STOP_BELOW = 0.18f;
    /** Slowest speed we ask the player for while moving. */
    public static final float MIN_PLAY = 0.3f;

    private float current = 0f;
    private float target = 0f;

    public float target() { return target; }
    public float current() { return current; }

    /** Cadence zone in force: the segment's target if it has one, else the settings zone. */
    public static float[] zone(Course.Segment seg, Prefs p) {
        if (seg != null && seg.hasCadenceTarget()) return new float[]{seg.cadMin, seg.cadMax};
        return new float[]{p.zoneMin(), p.zoneMax()};
    }

    /** True if this play mode only lets the video move inside a cadence zone. */
    public static boolean gated(Prefs p) { return !Prefs.PLAY_FOLLOW.equals(p.playMode()); }

    /** Target speed, applying the "only play in my zone" modes. */
    public static float targetFor(Metrics m, Prefs p, Course.Segment seg) {
        if (!gated(p)) return targetFor(m, p);
        float c = Float.isNaN(m.cadence) ? 0 : m.cadence;
        float[] z = zone(seg, p);
        if (c < z[0] || c > z[1] || c <= 0) return 0;
        if (Prefs.PLAY_ZONE.equals(p.playMode())) return 1f;
        return targetFor(m, p);
    }

    /** Target speed (1.0 = filmed walking pace) for these metrics. */
    public static float targetFor(Metrics m, Prefs p) {
        float speed;
        if (Prefs.DRIVE_POWER.equals(p.drive())) {
            float c = Float.isNaN(m.cadence) ? 0 : m.cadence;
            float w = watts(m);
            if (w < 2 || c < p.stopCadence()) return 0;
            // Road physics (rolling resistance + air drag), like a bike game: video speed is the road speed
            // at these watts compared with the road speed at the "normal speed" watts.
            speed = (float) (roadSpeed(w) / Math.max(0.1, roadSpeed(Math.max(10f, p.refPower()))));
            speed *= Math.min(1f, c / 25f);   // very slow legs fade toward frame-by-frame
        } else {
            float c = Float.isNaN(m.cadence) ? 0 : m.cadence;
            if (c < p.stopCadence()) return 0;
            speed = c / Math.max(10f, p.refCadence());
        }
        return Math.min(speed, p.maxSpeed());
    }

    /** Watts from the bike, or ESTIMATED from cadence and resistance (rough, Peloton-like curve). */
    public static float watts(Metrics m) {
        if (!Float.isNaN(m.power)) return m.power;
        return estimatePower(Float.isNaN(m.cadence) ? 0 : m.cadence, m.resistance);
    }

    /** About 120 W at 80 rpm and resistance 40. Peloton's own formula is unpublished. */
    public static float estimatePower(float cad, float res) {
        if (cad <= 0) return 0;
        float r = Float.isNaN(res) ? 35 : res;
        return (float) (cad * 0.425 * Math.exp(0.0315 * r));
    }

    /** Flat-road speed (m/s) for an 85 kg rider and bike: 0.004 rolling, CdA 0.32. */
    static double roadSpeed(double watts) {
        if (watts <= 0) return 0;
        double lo = 0, hi = 40;
        for (int k = 0; k < 40; k++) { double v = (lo + hi) / 2; if (3.335 * v + 0.196 * v * v * v < watts) lo = v; else hi = v; }
        return lo;
    }

    private static boolean cadenceStopped(Metrics m, Prefs p) {
        return !Float.isNaN(m.cadence) && m.cadence < p.stopCadence();
    }

    /** Advances the smoothing by dt seconds and returns the speed to play at (0 = paused). */
    public float update(float newTarget, float dtSec, Prefs p) {
        target = newTarget;
        float tau = newTarget > current ? p.speedUpSec() : p.slowDownSec();
        // In the zone modes, leaving the zone should stop the video promptly.
        if (newTarget == 0 && gated(p)) tau = Math.min(tau, 0.4f);
        if (tau <= 0.01f) {
            current = newTarget;
        } else {
            current += (newTarget - current) * (1f - (float) Math.exp(-dtSec / tau));
        }
        if (Math.abs(current - newTarget) < 0.005f) current = newTarget;
        // The raw speed: the ride screen decides how to show very slow speeds
        // (frame by frame, or the player's slowest speed).
        return current < 0.02f ? 0f : current;
    }

    public void reset() { current = 0f; target = 0f; }
}
