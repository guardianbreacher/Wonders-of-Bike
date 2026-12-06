package com.pedaltrails;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.widget.EditText;
import android.widget.ImageView;
import org.json.JSONArray;
import org.json.JSONObject;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;
import java.util.Locale;

/** Home screen: pick a course or one of your trail videos. */
public class MainActivity extends Activity {
    private static final int REQ_PICK_VIDEO = 1;
    private static final int REQ_STORAGE = 2;

    private Prefs prefs;
    private Library library;
    private LinearLayout content;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        library = new Library(this);
        library.writeExampleIfMissing();
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        content = Ui.column(this);
        content.setPadding(dp(40), dp(28), dp(40), dp(40));
        scroll.addView(content);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
        }
        handleIncoming(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIncoming(i);
    }

    /** Videos and links handed over by other apps ("Open with" / "Share"). */
    private void handleIncoming(Intent i) {
        if (i == null) return;
        String action = i.getAction();
        if (Intent.ACTION_VIEW.equals(action) && i.getData() != null) {
            String u = i.getData().toString();
            if (StreamResolver.isRemote(u)) saveLink(u, "");
            ride(Course.freeRide(u, titleFor(u, "")));
        } else if (Intent.ACTION_SEND.equals(action)) {
            Uri stream = i.getParcelableExtra(Intent.EXTRA_STREAM);
            String text = i.getStringExtra(Intent.EXTRA_TEXT);
            String url = firstUrl(text);
            if (stream != null) {
                ride(Course.freeRide(stream.toString(), "Shared video"));
            } else if (url != null) {
                String title = i.getStringExtra(Intent.EXTRA_SUBJECT);
                saveLink(url, title == null ? "" : title);
                ride(Course.freeRide(url, titleFor(url, title)));
            }
        }
        setIntent(new Intent());
    }

    static String firstUrl(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("https?://\\S+").matcher(text);
        return m.find() ? m.group() : null;
    }

    static String titleFor(String url, String title) {
        if (title != null && title.trim().length() > 0) return title.trim();
        Uri u = Uri.parse(url);
        java.util.List<String> segs = u.getPathSegments();
        String last = segs.isEmpty() ? u.getHost() : segs.get(segs.size() - 1);
        if (url.contains("/library/metadata/")) return "Plex video";
        if (YouTubePlayer.videoId(url) != null) return "YouTube video";
        return pretty(Uri.decode(String.valueOf(last)));
    }

    // ---------------- saved links ----------------

    private JSONArray links() {
        try { return new JSONArray(prefs.links()); } catch (Exception e) { return new JSONArray(); }
    }

    private void saveLink(String url, String title) {
        JSONArray a = links();
        JSONArray out = new JSONArray();
        try {
            JSONObject o = new JSONObject();
            o.put("url", url);
            o.put("title", titleFor(url, title));
            out.put(o);
            for (int k = 0; k < a.length(); k++) {
                JSONObject e = a.getJSONObject(k);
                if (!url.equals(e.optString("url"))) out.put(e);
            }
        } catch (Exception ignored) {}
        prefs.put("links", out.toString());
    }

    private void removeLink(String url) {
        JSONArray a = links(), out = new JSONArray();
        for (int k = 0; k < a.length(); k++) {
            JSONObject e = a.optJSONObject(k);
            if (e != null && !url.equals(e.optString("url"))) out.put(e);
        }
        prefs.put("links", out.toString());
        refresh();
    }

    private void addLinkDialog() {
        LinearLayout box = Ui.column(this);
        box.setPadding(dp(24), dp(12), dp(24), 0);
        final EditText url = new EditText(this);
        url.setHint("YouTube, archive.org, Plex or a video link");
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText name = new EditText(this);
        name.setHint("Name (optional)");
        box.addView(url);
        box.addView(name);
        box.addView(Ui.text(this, "Works with YouTube, archive.org item pages, Plex \"View XML\" links, and direct "
                + ".mp4 / .webm / .mkv / .m3u8 links.", 14, 0xFF777777, false));
        new AlertDialog.Builder(this)
                .setTitle("Add an online video")
                .setView(box)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String u = url.getText().toString().trim();
                        if (!StreamResolver.isRemote(u)) {
                            Toast.makeText(MainActivity.this, "That doesn't look like a web link (http:// or https://).", Toast.LENGTH_LONG).show();
                            return;
                        }
                        saveLink(u, name.getText().toString());
                        refresh();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        refresh();
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private void refresh() {
        content.removeAllViews();

        LinearLayout header = Ui.row(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(72), dp(72));
        llp.setMargins(0, 0, dp(16), 0);
        header.addView(logo, llp);
        LinearLayout titles = Ui.column(this);
        titles.addView(Ui.text(this, "Wonders of Exercise", 40, Ui.TEXT, true));
        titles.addView(Ui.text(this, "Ride through real places. The trail moves as fast as you pedal.", 18, Ui.MUTED, false));
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(Ui.button(this, "Refresh", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { refresh(); }
        }), Ui.wrap(this, 6));
        header.addView(Ui.button(this, "Settings", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, SettingsActivity.class)); }
        }), Ui.wrap(this, 6));
        content.addView(header);

        TextView src = Ui.text(this, "Speed control: " + describeSource(), 16, Ui.SUN, false);
        src.setPadding(0, dp(10), 0, dp(6));
        content.addView(src);

        // ---- courses
        List<Course> courses = library.courses();
        if (!courses.isEmpty()) {
            section("Exercise courses");
            for (final Course c : courses) {
                LinearLayout card = card();
                LinearLayout info = Ui.column(this);
                info.addView(Ui.text(this, c.name, 24, Ui.TEXT, true));
                String desc = c.segments.size() + " segment" + (c.segments.size() == 1 ? "" : "s");
                if (c.description.length() > 0) desc = c.description + "  ·  " + desc;
                info.addView(Ui.text(this, desc, 16, Ui.MUTED, false));
                card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
                card.addView(Ui.button(this, "Ride", Ui.ACCENT, new View.OnClickListener() {
                    @Override public void onClick(View v) { ride(c); }
                }), Ui.wrap(this, 4));
                content.addView(card, Ui.fillWidth(this, 6));
            }
        }

        // ---- videos
        List<File> videos = library.videos();
        section("Your trail videos");
        if (videos.isEmpty()) {
            content.addView(help(), Ui.fillWidth(this, 6));
        }
        for (final File f : videos) {
            LinearLayout card = card();
            LinearLayout info = Ui.column(this);
            info.addView(Ui.text(this, pretty(f.getName()), 22, Ui.TEXT, true));
            info.addView(Ui.text(this, f.getName() + "  ·  " + sizeOf(f), 14, Ui.MUTED, false));
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(Ui.button(this, "Free ride", Ui.ACCENT, new View.OnClickListener() {
                @Override public void onClick(View v) { ride(Course.freeRide(f.getAbsolutePath(), pretty(f.getName()))); }
            }), Ui.wrap(this, 4));
            card.addView(Ui.button(this, "Interval class", 0xFF5E4A1B, new View.OnClickListener() {
                @Override public void onClick(View v) { ride(Course.intervalRide(f.getAbsolutePath(), pretty(f.getName()))); }
            }), Ui.wrap(this, 4));
            content.addView(card, Ui.fillWidth(this, 6));
        }

        content.addView(Ui.button(this, "Open a video from another folder...", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { pickVideo(); }
        }), Ui.wrap(this, 6));

        // ---- online videos
        section("Online videos");
        JSONArray saved = links();
        for (int k = 0; k < saved.length(); k++) {
            JSONObject o = saved.optJSONObject(k);
            if (o == null) continue;
            final String url = o.optString("url");
            final String title = o.optString("title", titleFor(url, ""));
            LinearLayout card = card();
            LinearLayout info = Ui.column(this);
            info.addView(Ui.text(this, title, 22, Ui.TEXT, true));
            TextView ut = Ui.text(this, shorten(url), 14, Ui.MUTED, false);
            ut.setSingleLine(true);
            info.addView(ut);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(Ui.button(this, "Free ride", Ui.ACCENT, new View.OnClickListener() {
                @Override public void onClick(View v) { ride(Course.freeRide(url, title)); }
            }), Ui.wrap(this, 4));
            card.addView(Ui.button(this, "Interval class", 0xFF5E4A1B, new View.OnClickListener() {
                @Override public void onClick(View v) { ride(Course.intervalRide(url, title)); }
            }), Ui.wrap(this, 4));
            card.addView(Ui.button(this, "Remove", 0xFF3A4A42, new View.OnClickListener() {
                @Override public void onClick(View v) { removeLink(url); }
            }), Ui.wrap(this, 4));
            content.addView(card, Ui.fillWidth(this, 6));
        }
        content.addView(Ui.button(this, "Add an online video (YouTube, archive.org, Plex, web link)...", 0xFF3A4A42,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { addLinkDialog(); }
                }), Ui.wrap(this, 6));

        if (!library.errors.isEmpty()) {
            section("Course file problems");
            for (String e : library.errors) content.addView(Ui.text(this, "• " + e, 16, Ui.SUN, false));
        }
    }

    private String describeSource() {
        String s = prefs.source();
        if (Prefs.SRC_MANUAL.equals(s)) return "on-screen buttons";
        if (Prefs.SRC_BLE.equals(s)) return "Bluetooth sensor" + (prefs.bleName().length() > 0 ? " (" + prefs.bleName() + ")" : "");
        if (Prefs.SRC_PELOTON.equals(s)) return "Peloton bike sensors";
        if (PelotonBikeSource.isAvailable(this)) return "Peloton bike sensors (automatic)";
        if (prefs.bleAddress().length() > 0) return "Bluetooth sensor " + prefs.bleName() + " (automatic)";
        return "on-screen buttons (no bike sensors found; see Settings)";
    }

    private void section(String title) {
        TextView t = Ui.text(this, title, 22, Ui.TEXT, true);
        t.setPadding(0, dp(22), 0, dp(6));
        content.addView(t);
    }

    private LinearLayout card() {
        LinearLayout card = Ui.row(this);
        card.setBackground(Ui.rounded(Ui.CARD, dp(14)));
        card.setPadding(dp(20), dp(14), dp(14), dp(14));
        return card;
    }

    private View help() {
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.rounded(Ui.CARD, dp(14)));
        card.setPadding(dp(20), dp(16), dp(20), dp(16));
        File dir = library.appFolder();
        String path = dir == null ? "/sdcard/Android/data/com.pedaltrails/files" : dir.getAbsolutePath();
        card.addView(Ui.text(this, "No videos yet", 20, Ui.TEXT, true));
        TextView t = Ui.text(this,
                "Copy your trail videos (MP4 works best) to this folder from a computer:\n\n"
                        + "    adb push my_trail.mp4 " + path + "/\n\n"
                        + "or put them in /sdcard/WondersOfExercise/. Then tap Refresh.", 16, Ui.MUTED, false);
        t.setTextIsSelectable(true);
        card.addView(t);
        return card;
    }

    /** Hides Plex tokens and long paths in what we show on screen. */
    static String shorten(String url) {
        String u = url.replaceAll("(?i)(X-Plex-Token=)[^&]+", "$1•••");
        return u.length() > 90 ? u.substring(0, 87) + "..." : u;
    }

    static String pretty(String fileName) {
        String n = fileName;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replace('_', ' ').replace('-', ' ').trim();
        if (n.length() > 0) n = Character.toUpperCase(n.charAt(0)) + n.substring(1);
        return n;
    }

    static String sizeOf(File f) {
        double mb = f.length() / (1024.0 * 1024.0);
        return mb > 1024 ? String.format(Locale.US, "%.1f GB", mb / 1024) : String.format(Locale.US, "%.0f MB", mb);
    }

    private void ride(Course c) {
        c.level = prefs.level();
        c.classMinutes = Math.round(prefs.classMinutes());
        Intent i = new Intent(this, RideActivity.class);
        i.putExtra(RideActivity.EXTRA_COURSE, c);
        startActivity(i);
    }

    private void pickVideo() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("video/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(i, REQ_PICK_VIDEO);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No file picker on this device. Copy videos with adb instead.", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_PICK_VIDEO && res == RESULT_OK && data != null && data.getData() != null) {
            Uri u = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            ride(Course.freeRide(u.toString(), "Picked video"));
        }
    }
}
