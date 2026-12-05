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
        c.description = "Ride the whole trail at your own pace.";
        Segment s = new Segment();
        s.label = "Free ride";
        s.video = video;
        s.videoName = title;
        c.segments.add(s);
        return c;
    }

    public static Course intervalRide(String video, String title) {
        Course c = freeRide(video, title);
        c.name = title + " intervals";
        c.description = "Warm up, a mix of cruise, climb, push and sprint, then cool down.";
        c.autoIntervals = true;
        return c;
    }

    /** Fills in an interval workout across a video of the given length. */
    public void buildIntervals(double durationSec) {
        String video = segments.get(0).video;
        String videoName = segments.get(0).videoName;
        segments.clear();
        double warm = durationSec * 0.15, cool = durationSec * 0.10;
        double middle = durationSec - warm - cool;
        String[] labels = {"Cruise", "Climb", "Cruise", "Push", "Cruise", "Sprint"};
        float[][] cad = {{70, 80}, {60, 70}, {70, 80}, {85, 95}, {70, 80}, {95, 110}};
        float[][] res = {{30, 40}, {50, 60}, {30, 40}, {40, 50}, {30, 40}, {35, 45}};
        String[] cues = {
                "Settle into a steady rhythm.",
                "Hill ahead: add resistance and slow your legs down.",
                "Recover. Easy breathing.",
                "Pick it up: faster legs, a little more load.",
                "Recover and enjoy the view.",
                "Sprint! Spin as fast as you can hold."
        };
        add(video, videoName, "Warm up", 0, warm, 60, 75, 20, 30, "Ease in and find your legs.");
        double block = middle / labels.length;
        for (int i = 0; i < labels.length; i++) {
            double a = warm + i * block;
            add(video, videoName, labels[i], a, a + block, cad[i][0], cad[i][1], res[i][0], res[i][1], cues[i]);
        }
        add(video, videoName, "Cool down", warm + middle, -1, 60, 70, 15, 25, "Bring it home gently.");
        autoIntervals = false;
    }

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
