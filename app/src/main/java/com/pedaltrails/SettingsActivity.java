package com.pedaltrails;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanCallback;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Settings, Bluetooth pairing, a live sensor test and device diagnostics. */
public class SettingsActivity extends Activity implements MetricSource.Listener {
    private static final int REQ_LOCATION = 3;

    private Prefs prefs;
    private LinearLayout content;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout bleList, hrList;
    private TextView bleStatus, hrStatus;
    private boolean scanningHr;
    private ScanCallback scan;
    private final Set<String> seen = new HashSet<String>();

    private MetricSource testSource;
    private TextView testText;
    private volatile Metrics testMetrics = Metrics.EMPTY;
    private volatile String testStatus = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        content = Ui.column(this);
        content.setPadding(dp(40), dp(28), dp(40), dp(60));
        scroll.addView(content);
        setContentView(scroll);
        build();
    }

    @Override protected void onPause() {
        super.onPause();
        stopScan();
        stopTest();
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private void build() {
        content.removeAllViews();
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "Settings", 36, Ui.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(Ui.button(this, "Done", Ui.ACCENT, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        }), Ui.wrap(this, 6));
        content.addView(header);

        section("What controls the video speed");
        choice("Cadence source", "source", prefs.source(),
                new String[]{Prefs.SRC_AUTO, Prefs.SRC_PELOTON, Prefs.SRC_BLE, Prefs.SRC_MANUAL},
                new String[]{"Automatic", "Peloton bike", "Bluetooth sensor", "On-screen buttons"});
        choice("Peloton model", "pelotonModel", prefs.pelotonModel(),
                new String[]{Prefs.MODEL_AUTO, Prefs.MODEL_V1, Prefs.MODEL_V2},
                new String[]{"Detect", "Original Bike", "Bike+"});
        choice("Speed follows", "drive", prefs.drive(),
                new String[]{Prefs.DRIVE_POWER, Prefs.DRIVE_CADENCE},
                new String[]{"Power (watts)", "Cadence only"});

        choice("Ride style", "playMode", prefs.playMode(),
                new String[]{Prefs.PLAY_FOLLOW, Prefs.PLAY_ZONE, Prefs.PLAY_ZONE_FOLLOW},
                new String[]{"Outdoor: speed follows pedaling", "Zone: plays only in range", "Zone + speed follows"});
        choice("On-screen display", "hud", prefs.hud(),
                new String[]{"retro", "full", "off"},
                new String[]{"Retro", "Full", "Hidden"});
        content.addView(Ui.text(this, "Tap the video during a ride to switch between Retro, Full and Hidden.", 14, Ui.MUTED, false));
        stepper("Zone: lowest cadence", "zoneMin", prefs.zoneMin(), 5, 20, 140, "%.0f rpm",
                "With an \"Only in my zone\" setting, the video plays only between these cadences. Course segments with a cadence target use their own target instead.");
        stepper("Zone: highest cadence", "zoneMax", prefs.zoneMax(), 5, 40, 200, "%.0f rpm", null);

        section("You (for calories)");
        stepper("Age", "riderAge", prefs.riderAge(), 1, 10, 99, "%.0f", null);
        stepper("Weight", "riderWeightLb", prefs.riderWeightLb(), 5, 60, 500, "%.0f lb", null);
        choice("Sex", "riderSex", prefs.riderSex(), new String[]{"m", "f"}, new String[]{"Man", "Woman"});
        content.addView(Ui.text(this, "Defaults are an average U.S. man (199 lb, CDC; age 39, the U.S. median). With a heart-rate monitor, calories use your heart rate, age, weight and sex; without one, the work you do on the bike.", 14, Ui.MUTED, false));
        section("Workouts");
        choice("Interval intensity", "level", prefs.level(),
                new String[]{"easy", "medium", "hard"}, new String[]{"Easy", "Medium", "Hard"});
        stepper("Class length", "classMinutes", prefs.classMinutes(), 5, 0, 120, "%.0f min",
                "0 = the whole video. Longer videos are split into classes of this length (Class 1, Class 2...), and you pick one when the ride starts.");
        content.addView(Ui.text(this, "Pick Zone ride above to make interval classes work like a spin class: the video plays only while you hold each section's cadence, with on-screen cues.", 14, Ui.MUTED, false));

        section("Full display shows");
        toggle("Coach (interval classes)", "show_coach", prefs.showMetric("coach"));
        toggle("Cadence", "show_cad", prefs.showMetric("cad"));
        toggle("Resistance", "show_res", prefs.showMetric("res"));
        toggle("Output", "show_pow", prefs.showMetric("pow"));
        toggle("Heart rate", "show_hr", prefs.showMetric("hr"));
        toggle("Speed", "show_spd", prefs.showMetric("spd"));
        toggle("Ride time", "show_time", prefs.showMetric("time"));
        toggle("Distance", "show_dist", prefs.showMetric("dist"));
        toggle("Calories", "show_cal", prefs.showMetric("cal"));

        section("How the trail feels");
        stepper("Speed link: normal speed at", "refCadence", prefs.refCadence(), 5, 30, 130, "%.0f rpm",
                "Pedal at this cadence and the video plays at the speed you filmed it.");
        stepper("Power for normal speed", "refPower", prefs.refPower(), 10, 30, 400, "%.0f W",
                "Used when speed follows power. Bikes that don't report watts get an estimate from cadence and resistance.");
        stepper("Stop below", "stopCadence", prefs.stopCadence(), 1, 0, 60, "%.0f rpm",
                "Slower than this counts as stopped, and the trail coasts to a halt.");
        toggle("Very slow pedaling steps frame by frame", "frameStep", prefs.frameStep());
        stepper("Top speed", "maxSpeed", prefs.maxSpeed(), 0.25f, 1, 4, "%.2f×",
                "Higher speeds can stutter on big 4K files.");
        stepper("Speed-up time", "speedUpSec", prefs.speedUpSec(), 0.2f, 0, 5, "%.1f s", null);
        stepper("Coast-down time", "slowDownSec", prefs.slowDownSec(), 0.5f, 0, 10, "%.1f s",
                "How long the trail glides after you stop pedaling.");
        stepper("Walking pace when filmed", "filmedMph", prefs.filmedMph(), 0.25f, 1, 15, "%.2f mph",
                "Used for trail distance. A relaxed walk is about 3 mph.");
        toggle("Distances in km", "metric", prefs.metric());
        toggle("Play the video's own sound", "videoAudio", prefs.videoAudio());
        stepper("Video volume", "volume", prefs.volume(), 10, 0, 100, "%.0f%%",
                "Also: the volume slider on the ride screen (Full display), or the tablet's own volume buttons.");
        toggle("Fill the screen (crop edges)", "fillScreen", prefs.fillScreen());

        section("Bluetooth bike or sensor");
        bleStatus = Ui.text(this, prefs.bleAddress().length() > 0
                ? "Saved: " + prefs.bleName() + " (" + prefs.bleAddress() + ")" : "None saved", 16, Ui.MUTED, false);
        content.addView(bleStatus);
        LinearLayout bleRow = Ui.row(this);
        bleRow.addView(Ui.button(this, "Find sensors", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { startScan(false); }
        }), Ui.wrap(this, 4));
        bleRow.addView(Ui.button(this, "Forget saved sensor", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.put("bleAddress", "");
                prefs.put("bleName", "");
                prefs.put("bleKind", BleSource.KIND_STANDARD);
                bleStatus.setText("None saved");
            }
        }), Ui.wrap(this, 4));
        content.addView(bleRow);
        bleList = Ui.column(this);
        content.addView(bleList);

        section("Heart rate monitor (optional)");
        hrStatus = Ui.text(this, prefs.hrAddress().length() > 0
                ? "Saved: " + prefs.hrName() + " (" + prefs.hrAddress() + ")" : "None saved. Any Bluetooth chest strap, arm band or watch that broadcasts heart rate works.", 16, Ui.MUTED, false);
        content.addView(hrStatus);
        LinearLayout hrRow = Ui.row(this);
        hrRow.addView(Ui.button(this, "Find heart rate monitors", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { startScan(true); }
        }), Ui.wrap(this, 4));
        hrRow.addView(Ui.button(this, "Forget", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.put("hrAddress", "");
                prefs.put("hrName", "");
                hrStatus.setText("None saved");
            }
        }), Ui.wrap(this, 4));
        content.addView(hrRow);
        hrList = Ui.column(this);
        content.addView(hrList);

        section("Test");
        content.addView(Ui.button(this, "Show live sensor readings", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { startTest(); }
        }), Ui.wrap(this, 4));
        testText = Ui.text(this, "", 20, Ui.SUN, false);
        content.addView(testText);

        section("About this device");
        File dir = new Library(this).appFolder();
        TextView diag = Ui.text(this,
                "Brand: " + Build.BRAND + "   Model: " + Build.MODEL + "\n"
                        + "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
                        + "Peloton sensor service: " + (pelotonServiceInstalled() ? "installed" : "not found") + "\n"
                        + "Looks like Bike+: " + (PelotonBikeSource.looksLikeBikePlus() ? "yes" : "no") + "\n"
                        + "Video folder: " + (dir == null ? "unavailable" : dir.getAbsolutePath()) + "\n"
                        + "Wonders of Cardio 0.17.4", 15, Ui.MUTED, false);
        diag.setTextIsSelectable(true);
        content.addView(diag);
    }

    private boolean pelotonServiceInstalled() {
        try {
            getPackageManager().getPackageInfo(PelotonBikeSource.PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    // ---------------- widgets ----------------

    private void section(String title) {
        TextView t = Ui.text(this, title, 22, Ui.TEXT, true);
        t.setPadding(0, dp(26), 0, dp(6));
        content.addView(t);
    }

    private void choice(String title, final String key, String current, final String[] values, String[] labels) {
        LinearLayout row = Ui.row(this);
        row.addView(Ui.text(this, title, 18, Ui.TEXT, false), new LinearLayout.LayoutParams(dp(280), -2));
        final Button[] buttons = new Button[values.length];
        for (int i = 0; i < values.length; i++) {
            final int idx = i;
            buttons[i] = Ui.button(this, labels[i], values[i].equals(current) ? Ui.ACCENT : 0xFF2A3630,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            prefs.put(key, values[idx]);
                            for (int j = 0; j < buttons.length; j++) {
                                buttons[j].setBackground(Ui.rounded(j == idx ? Ui.ACCENT : 0xFF2A3630, dp(10)));
                            }
                        }
                    });
            buttons[i].setTextSize(17);
            row.addView(buttons[i], Ui.wrap(this, 4));
        }
        content.addView(row);
    }

    private void stepper(String title, final String key, float value, final float step, final float min,
                         final float max, final String fmt, String hint) {
        final float[] v = {value};
        LinearLayout row = Ui.row(this);
        LinearLayout labels = Ui.column(this);
        labels.addView(Ui.text(this, title, 18, Ui.TEXT, false));
        if (hint != null) labels.addView(Ui.text(this, hint, 14, Ui.MUTED, false));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        final TextView val = Ui.text(this, String.format(Locale.US, fmt, value), 20, Ui.TEXT, true);
        val.setMinWidth(dp(130));
        val.setGravity(android.view.Gravity.CENTER);
        row.addView(Ui.button(this, "−", 0xFF2A3630, new View.OnClickListener() {
            @Override public void onClick(View b) {
                v[0] = Math.max(min, Math.round((v[0] - step) * 100) / 100f);
                prefs.put(key, v[0]);
                val.setText(String.format(Locale.US, fmt, v[0]));
            }
        }), Ui.wrap(this, 4));
        row.addView(val);
        row.addView(Ui.button(this, "+", 0xFF2A3630, new View.OnClickListener() {
            @Override public void onClick(View b) {
                v[0] = Math.min(max, Math.round((v[0] + step) * 100) / 100f);
                prefs.put(key, v[0]);
                val.setText(String.format(Locale.US, fmt, v[0]));
            }
        }), Ui.wrap(this, 4));
        content.addView(row, Ui.fillWidth(this, 2));
    }

    private void toggle(String title, final String key, boolean value) {
        final boolean[] v = {value};
        LinearLayout row = Ui.row(this);
        row.addView(Ui.text(this, title, 18, Ui.TEXT, false), new LinearLayout.LayoutParams(0, -2, 1));
        final Button b = Ui.button(this, value ? "On" : "Off", value ? Ui.ACCENT : 0xFF2A3630, null);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View x) {
                v[0] = !v[0];
                prefs.put(key, v[0]);
                b.setText(v[0] ? "On" : "Off");
                b.setBackground(Ui.rounded(v[0] ? Ui.ACCENT : 0xFF2A3630, dp(10)));
            }
        });
        row.addView(b, Ui.wrap(this, 4));
        content.addView(row, Ui.fillWidth(this, 2));
    }

    // ---------------- Bluetooth scan ----------------

    private void startScan(final boolean hr) {
        scanningHr = hr;
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOCATION);
            return;
        }
        stopScan();
        final TextView st = hr ? hrStatus : bleStatus;
        (hr ? hrList : bleList).removeAllViews();
        seen.clear();
        st.setText(hr ? "Scanning for 15 seconds... put the strap on (they sleep until they feel a heartbeat)."
                : "Scanning for 15 seconds... pedal to wake the bike or sensor up. Smart bikes (FTMS), Echelon, Keiser M3, power meters and cadence sensors show up here.");
        BleSource.ScanListener l = new BleSource.ScanListener() {
            @Override public void onFound(final BluetoothDevice d, final String label) {
                handler.post(new Runnable() { @Override public void run() { addFound(d, label, hr); } });
            }
        };
        scan = hr ? HeartRateMonitor.scan(this, l) : BleSource.scan(this, l);
        if (scan == null) {
            st.setText("Can't scan: Bluetooth is off or unavailable.");
            return;
        }
        handler.postDelayed(new Runnable() { @Override public void run() {
            stopScan();
            if (seen.isEmpty()) st.setText("Nothing found. Is Location turned on? Some Android versions need it for Bluetooth scans.");
            else st.setText("Tap one to use it.");
        }}, 15000);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == REQ_LOCATION && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) startScan(scanningHr);
        else if (code == REQ_LOCATION) bleStatus.setText("Bluetooth scanning needs the location permission.");
    }

    private void addFound(final BluetoothDevice d, final String label, boolean hr) {
        if (!seen.add(d.getAddress())) return;
        if (hr) {
            hrList.addView(Ui.button(this, label, 0xFF2A3630, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    stopScan();
                    prefs.put("hrAddress", d.getAddress());
                    prefs.put("hrName", d.getName() != null ? d.getName() : label);
                    hrList.removeAllViews();
                    hrStatus.setText("Saved: " + prefs.hrName() + ". Heart rate shows during rides.");
                }
            }), Ui.wrap(this, 3));
            return;
        }
        bleList.addView(Ui.button(this, label, 0xFF2A3630, new View.OnClickListener() {
            @Override public void onClick(View v) {
                stopScan();
                prefs.put("bleAddress", d.getAddress());
                prefs.put("bleKind", BleSource.kindFor(d.getAddress()));
                String n = d.getName() != null ? d.getName() : label;
                prefs.put("bleName", n);
                if (!PelotonBikeSource.isAvailable(SettingsActivity.this) || Prefs.SRC_MANUAL.equals(prefs.source())) {
                    prefs.put("source", Prefs.SRC_BLE);
                }
                build();
                bleStatus.setText("Saved: " + n + ". Cadence source: " + prefs.source() + ".");
            }
        }), Ui.wrap(this, 3));
    }

    private void stopScan() {
        if (scan != null) BleSource.stopScan(this, scan);
        scan = null;
    }

    // ---------------- live test ----------------

    private void startTest() {
        stopTest();
        testSource = Sources.create(this, prefs);
        testStatus = "Starting " + testSource.name() + "...";
        testSource.start(this);
        handler.post(testTick);
    }

    private void stopTest() {
        handler.removeCallbacks(testTick);
        if (testSource != null) testSource.stop();
        testSource = null;
    }

    private final Runnable testTick = new Runnable() {
        @Override public void run() {
            Metrics m = testMetrics;
            String age = m.timeMs == 0 ? "no data yet" : m.isFresh(3000) ? "live" : "stale";
            testText.setText(testStatus + "\nCadence " + Ui.fmt0(m.cadence) + " rpm   Power " + Ui.fmt0(m.power)
                    + " W   Resistance " + Ui.fmt0(m.resistance) + "   (" + age + ")"
                    + (testSource instanceof ManualSource ? "\n(On-screen mode: nothing to read here; use the buttons during a ride.)" : ""));
            handler.postDelayed(this, 250);
        }
    };

    @Override public void onMetrics(Metrics m) { testMetrics = m; }
    @Override public void onStatus(String s) { testStatus = s; }
    @Override public void onFailed(String reason) { testStatus = "Failed: " + reason; }
}
