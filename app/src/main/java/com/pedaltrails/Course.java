package com.pedaltrails;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * An exercise course: a playlist of video stretches, each with optional
 * cadence / resistance targets and a coaching cue. A segment is measured in
 * video, not clock time: it ends when you've ridden to its end point, so a
 * harder effort really does get you there sooner.
 */
public class Course implements Serializable {
    public String name = "Ride";
    public String description = "";
    /** When set, segments are generated once the video length is known. */
    public boolean autoIntervals;
    public final List<Segment> segments = new ArrayList<Segment>();

    public static class Segment implements Serializable {
        public String label = "";
        public String video;          // absolute file path or content:// URI
        public String videoName;      // what courses.json said, for messages
        public double startSec = 0;
        public double endSec = -1;    // -1 = to end of video
        public float cadMin = Float.NaN, cadMax = Float.NaN;
        public float resMin = Float.NaN, resMax = Float.NaN;
        public String cue = "";

        public boolean hasCadenceTarget() { return !Float.isNaN(cadMin); }
        public boolean hasResistanceTarget() { return !Float.isNaN(resMin); }
    }

    // ----------------- built-in courses -----------------

    public static Course freeRide(String video, String title) {
        Course c = new Course();
        c.name = title;
        c.baseName = title;
        c.description = "Ride the whole trail at your own pace.";
        Segment s = new Segment();
        s.label = "Free ride";
        s.video = video;
        s.videoName = title;
        c.segments.add(s);
        c.autoIntervals = true;   // fitted to the video (and class) once its length is known
        return c;
    }

    public static Course intervalRide(String video, String title) {
        Course c = freeRide(video, title);
        c.description = "Warm up, coached intervals, then cool down.";
        c.intervalsWanted = true;
        return c;
    }

    // Workout settings, applied once the video's length is known.
    public String baseName = "";
    public boolean intervalsWanted;
    public String level = "medium";     // easy | medium | hard
    public int classMinutes = 0;        // 0 = whole video
    public int classIndex = 0;
    public int classCount = 1;

    /** Splits a video into classes of the given length (video time). Mirrors the web app. */
    public static double[][] classRanges(double dur, int minutes) {
        double len = minutes * 60.0;
        if (len <= 0 || len >= dur - 30) return new double[][]{{0, dur}};
        java.util.List<double[]> r = new ArrayList<double[]>();
        for (double a = 0; a < dur; a += len) r.add(new double[]{a, Math.min(dur, a + len)});
        if (r.size() > 1 && r.get(r.size() - 1)[1] - r.get(r.size() - 1)[0] < len * 0.25) {
            double[] last = r.remove(r.size() - 1);
            r.get(r.size() - 1)[1] = last[1];
        }
        return r.toArray(new double[0][]);
    }

    /** Builds the chosen class (free ride or intervals) over the video. Keeps the course fit-able again. */
    public void buildIntervals(double durationSec) {
        String video = segments.get(0).video;
        String videoName = segments.get(0).videoName;
        if (baseName == null || baseName.length() == 0) baseName = name;
        double[][] ranges = classRanges(durationSec, classMinutes);
        classCount = ranges.length;
        classIndex = Math.max(0, Math.min(classIndex, classCount - 1));
        double a = ranges[classIndex][0], b = ranges[classIndex][1];
        boolean toEnd = b >= durationSec - 0.5;
        segments.clear();
        String lv = level == null ? "medium" : level;
        name = baseName + (classCount > 1 ? " · Class " + (classIndex + 1) : "")
                + (intervalsWanted ? " · " + Character.toUpperCase(lv.charAt(0)) + lv.substring(1) + " intervals" : "");
        if (!intervalsWanted) {
            add(video, videoName, "Free ride", a, toEnd ? -1 : b, Float.NaN, Float.NaN, Float.NaN, Float.NaN, "");
            return;
        }
        int blkSec, cadOff, resOff; String[] pat;
        if ("easy".equals(lv)) { blkSec = 240; cadOff = -5; resOff = -10; pat = new String[]{"cruise", "climb", "recover", "push"}; }
        else if ("hard".equals(lv)) { blkSec = 120; cadOff = 5; resOff = 10; pat = new String[]{"push", "climb", "recover", "sprint", "climb", "recover", "sprint"}; }
        else { blkSec = 180; cadOff = 0; resOff = 0; pat = new String[]{"cruise", "climb", "cruise", "push", "recover", "sprint"}; }
        double d = b - a;
        double warm = d < 240 ? d * 0.2 : clamp(d * 0.12, 30, 300);
        double cool = d < 240 ? d * 0.15 : clamp(d * 0.08, 30, 240);
        double mid = d - warm - cool;
        int n = Math.max(2, (int) Math.round(mid / blkSec));
        double blk = mid / n;
        add(video, videoName, "Warm up", a, a + warm, 60 + cadOff, 75 + cadOff, r(20 + resOff), r(30 + resOff), "Ease in and find your legs.");
        for (int k = 0; k < n; k++) {
            String t = pat[k % pat.length];
            String label; float c0, c1, r0, r1; String cue;
            if ("climb".equals(t)) { label = "Climb"; c0 = 60; c1 = 70; r0 = 50; r1 = 60; cue = "Hill ahead: add resistance, slow your legs."; }
            else if ("push".equals(t)) { label = "Push"; c0 = 85; c1 = 95; r0 = 40; r1 = 50; cue = "Pick it up: faster legs."; }
            else if ("sprint".equals(t)) { label = "Sprint"; c0 = 95; c1 = 110; r0 = 35; r1 = 45; cue = "Sprint! Spin as fast as you can hold."; }
            else if ("recover".equals(t)) { label = "Recover"; c0 = 65; c1 = 75; r0 = 25; r1 = 35; cue = "Recover. Easy breathing."; }
            else { label = "Cruise"; c0 = 70; c1 = 80; r0 = 30; r1 = 40; cue = "Settle into a steady rhythm."; }
            double s0 = a + warm + k * blk;
            add(video, videoName, label, s0, s0 + blk, c0 + cadOff, c1 + cadOff, r(r0 + resOff), r(r1 + resOff), cue);
        }
        add(video, videoName, "Cool down", b - cool, toEnd ? -1 : b, 60 + cadOff, 70 + cadOff, r(15 + resOff), r(25 + resOff), "Bring it home gently.");
    }

    private static double clamp(double x, double lo, double hi) { return Math.max(lo, Math.min(hi, x)); }
    private static float r(float v) { return Math.max(0, Math.min(100, v)); }

    private void add(String video, String videoName, String label, double start, double end,
                     float c0, float c1, float r0, float r1, String cue) {
        Segment s = new Segment();
        s.video = video;
        s.videoName = videoName;
        s.label = label;
        s.startSec = start;
        s.endSec = end;
        s.cadMin = c0; s.cadMax = c1; s.resMin = r0; s.resMax = r1;
        s.cue = cue;
        segments.add(s);
    }

    // ----------------- courses.json -----------------

    public interface VideoResolver {
        /** Returns a playable path/URI for a file name in courses.json, or null. */
        String resolve(String name);
    }

    /** Parses a courses.json document. Problems are appended to {@code errors}. */
    public static List<Course> parseAll(String json, VideoResolver resolver, List<String> errors)
            throws JSONException {
        List<Course> out = new ArrayList<Course>();
        JSONObject root = new JSONObject(json);
        JSONArray arr = root.getJSONArray("courses");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Course c = new Course();
            c.name = o.optString("name", "Course " + (i + 1));
            c.description = o.optString("description", "");
            JSONArray segs = o.getJSONArray("segments");
            String lastVideo = null;
            boolean ok = true;
            for (int j = 0; j < segs.length(); j++) {
                JSONObject so = segs.getJSONObject(j);
                Segment s = new Segment();
                String vname = so.optString("video", lastVideo);
                if (vname == null) {
                    errors.add(c.name + ": segment " + (j + 1) + " has no video");
                    ok = false;
                    break;
                }
                lastVideo = vname;
                s.videoName = vname;
                s.video = resolver.resolve(vname);
                if (s.video == null) {
                    errors.add(c.name + ": can't find video \"" + vname + "\"");
                    ok = false;
                    break;
                }
                s.label = so.optString("label", "Segment " + (j + 1));
                s.startSec = parseTime(so.opt("start"), 0);
                s.endSec = parseTime(so.opt("end"), -1);
                s.cue = so.optString("cue", "");
                float[] cr = range(so.opt("cadence"), 5);
                s.cadMin = cr[0]; s.cadMax = cr[1];
                float[] rr = range(so.opt("resistance"), 5);
                s.resMin = rr[0]; s.resMax = rr[1];
                c.segments.add(s);
            }
            if (ok && !c.segments.isEmpty()) out.add(c);
        }
        return out;
    }

    /** Accepts seconds (90), or "m:ss" / "h:mm:ss" strings. */
    static double parseTime(Object v, double dflt) {
        if (v == null || v == JSONObject.NULL) return dflt;
        if (v instanceof Number) return ((Number) v).doubleValue();
        String s = v.toString().trim();
        if (s.length() == 0 || s.equalsIgnoreCase("end")) return dflt;
        String[] parts = s.split(":");
        double t = 0;
        for (String p : parts) t = t * 60 + Double.parseDouble(p);
        return t;
    }

    /** Accepts [min, max] or a single number (± slack). */
    static float[] range(Object v, float slack) throws JSONException {
        if (v == null || v == JSONObject.NULL) return new float[]{Float.NaN, Float.NaN};
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            return new float[]{(float) a.getDouble(0), (float) a.getDouble(a.length() - 1)};
        }
        float x = Float.parseFloat(v.toString());
        return new float[]{x - slack, x + slack};
    }
}
