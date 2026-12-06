package com.pedaltrails;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Where videos and courses live.
 *  1. The app's own folder: /sdcard/Android/data/com.pedaltrails/files/
 *     (always works, no permission needed; copy files here with adb push)
 *  2. /sdcard/WondersOfCardio/ (needs the storage permission; the older /sdcard/WondersOfExercise/, /sdcard/WondersOfBike/ and /sdcard/PedalTrails/ still work)
 */
public class Library {
    static final String[] VIDEO_EXT = {".mp4", ".m4v", ".mkv", ".webm", ".3gp", ".mov"};

    private final Context context;
    public final List<String> errors = new ArrayList<String>();

    public Library(Context c) { context = c; }

    public File appFolder() {
        File f = context.getExternalFilesDir(null);
        if (f != null && !f.exists()) f.mkdirs();
        return f;
    }

    public File sharedFolder() {
        return new File(Environment.getExternalStorageDirectory(), "WondersOfCardio");
    }

    /** Folder names used before the app was renamed (v0.6 to v0.13, and v0.5 and earlier). */
    public File[] olderFolders() {
        File root = Environment.getExternalStorageDirectory();
        return new File[] { new File(root, "WondersOfExercise"), new File(root, "WondersOfBike"), new File(root, "PedalTrails") };
    }

    /** Folder name used before the app was renamed (v0.5 and earlier). */
    public File legacyFolder() {
        return new File(Environment.getExternalStorageDirectory(), "PedalTrails");
    }

    public List<File> folders() {
        List<File> out = new ArrayList<File>();
        File a = appFolder();
        if (a != null) out.add(a);
        File s = sharedFolder();
        if (s.isDirectory() && s.canRead()) out.add(s);
        for (File l : olderFolders()) if (l.isDirectory() && l.canRead()) out.add(l);
        return out;
    }

    public List<File> videos() {
        List<File> out = new ArrayList<File>();
        for (File dir : folders()) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) if (f.isFile() && isVideo(f.getName())) out.add(f);
        }
        File[] arr = out.toArray(new File[0]);
        Arrays.sort(arr, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return Arrays.asList(arr);
    }

    static boolean isVideo(String name) {
        String n = name.toLowerCase(Locale.US);
        for (String e : VIDEO_EXT) if (n.endsWith(e)) return true;
        return false;
    }

    public String resolveVideo(String name) {
        if (StreamResolver.isRemote(name)) return name; // archive.org, Plex, any http(s) video
        if (name.startsWith("content://") || name.startsWith("/")) {
            return name.startsWith("/") && !new File(name).exists() ? null : name;
        }
        for (File dir : folders()) {
            File f = new File(dir, name);
            if (f.isFile()) return f.getAbsolutePath();
        }
        return null;
    }

    /** Reads every courses.json (and *.course.json) in the library folders. */
    public List<Course> courses() {
        errors.clear();
        List<Course> out = new ArrayList<Course>();
        for (File dir : folders()) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            Arrays.sort(files);
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.US);
                if (!(n.equals("courses.json") || n.endsWith(".course.json"))) continue;
                try {
                    out.addAll(Course.parseAll(readText(f), new Course.VideoResolver() {
                        @Override public String resolve(String name) { return resolveVideo(name); }
                    }, errors));
                } catch (Exception e) {
                    errors.add(f.getName() + ": " + e.getMessage());
                }
            }
        }
        return out;
    }

    /** Drops an example course file into the app folder the first time. */
    public void writeExampleIfMissing() {
        File dir = appFolder();
        if (dir == null) return;
        File ex = new File(dir, "courses.example.json");
        if (ex.exists()) return;
        try {
            InputStream in = context.getAssets().open("courses.example.json");
            OutputStream out = new FileOutputStream(ex);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();
        } catch (Exception ignored) {
        }
    }

    static String readText(File f) throws java.io.IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            return new String(buf, 0, off, "UTF-8");
        } finally {
            in.close();
        }
    }
}
