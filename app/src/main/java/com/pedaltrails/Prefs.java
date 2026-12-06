package com.pedaltrails;

import android.content.Context;
import android.content.SharedPreferences;

/** All user settings, with defaults tuned for a walking video on an indoor bike. */
public final class Prefs {
    public static final String SRC_AUTO = "auto";
    public static final String SRC_PELOTON = "peloton";
    public static final String SRC_BLE = "ble";
    public static final String SRC_MANUAL = "manual";

    public static final String MODEL_AUTO = "auto";
    public static final String MODEL_V1 = "bike";      // original Peloton Bike
    public static final String MODEL_V2 = "bikeplus";  // Bike+ / newer

    /** Follow: speed tracks pedaling. Zone: plays only while cadence is in range. */
    public static final String PLAY_FOLLOW = "follow";
    public static final String PLAY_ZONE = "zone";            // normal speed, only in zone
    public static final String PLAY_ZONE_FOLLOW = "zonefollow"; // in zone only, speed follows

    public static final String DRIVE_CADENCE = "cadence";
    public static final String DRIVE_POWER = "power";

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences("pedaltrails", Context.MODE_PRIVATE);
    }

    private String s(String k, String d) { return sp.getString(k, d); }
    private float f(String k, float d) { return sp.getFloat(k, d); }
    private boolean b(String k, boolean d) { return sp.getBoolean(k, d); }
    public void put(String k, String v) { sp.edit().putString(k, v).apply(); }
    public void put(String k, float v) { sp.edit().putFloat(k, v).apply(); }
    public void put(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }

    public String source() { return s("source", SRC_AUTO); }
    public String pelotonModel() { return s("pelotonModel", MODEL_AUTO); }
    public String drive() { return s("drive", DRIVE_POWER); }

    /** Cadence that plays the video at normal (1x) speed. */
    public float refCadence() { return f("refCadence", 75f); }
    /** Power that plays the video at normal speed when speed follows power. */
    public float refPower() { return f("refPower", 120f); }
    /** Below this cadence the video coasts to a stop. */
    public float stopCadence() { return f("stopCadence", 3f); }
    public float maxSpeed() { return f("maxSpeed", 2.0f); }
    /** Seconds for the video to catch up when you pedal harder / ease off. */
    public float speedUpSec() { return f("speedUpSec", 0.8f); }
    public float slowDownSec() { return f("slowDownSec", 2.0f); }
    /** How fast you were walking while filming, in mph. */
    public float filmedMph() { return f("filmedMph", 3.0f); }
    public boolean metric() { return b("metric", false); }
    /** Video volume, 0-100 (on top of the tablet's own media volume). */
    public int volume() { return Math.round(f("volume", 100f)); }
    /** Very slow pedaling steps the video forward frame by frame instead of stopping. */
    public boolean frameStep() { return b("frameStep", true); }
    public boolean videoAudio() { return b("videoAudio", true); }
    public boolean fillScreen() { return b("fillScreen", true); }

    /** On-screen display during rides: full, min (default) or off. */
    public String hud() { return s("hud", "retro"); }
    public String playMode() { return s("playMode", PLAY_FOLLOW); }
    /** Cadence zone used by the zone modes when a course segment sets no target. */
    public float zoneMin() { return f("zoneMin", 60f); }
    /** Rider, for calories. Defaults: an average U.S. man (CDC: 199 lb; U.S. median age 39). */
    public float riderAge() { return f("riderAge", 39f); }
    public float riderWeightLb() { return f("riderWeightLb", 199f); }
    public String riderSex() { return s("riderSex", "m"); }
    public float zoneMax() { return f("zoneMax", 110f); }

    /** Saved online videos, as a JSON array of {"title","url"}. */
    public String links() { return s("links", "[]"); }

    public String hrAddress() { return s("hrAddress", ""); }
    public String hrName() { return s("hrName", ""); }

    public String bleAddress() { return s("bleAddress", ""); }
    public String bleName() { return s("bleName", ""); }
    public String level() { return s("level", "medium"); }
    public float classMinutes() { return f("classMinutes", 0f); }
    public boolean showMetric(String key) { return b("show_" + key, true); }
    public String bleKind() { return s("bleKind", BleSource.KIND_STANDARD); }
}
