package com.pedaltrails;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Turns a link someone pastes into something the video player can open.
 *
 *  - archive.org/details/ITEM: looks up the item's files and picks a video
 *    that streams well (the original if its bitrate is modest, else
 *    archive.org's H.264 copy).
 *  - Plex "View XML" links (http://server:32400/library/metadata/123?X-Plex-Token=...):
 *    finds the media file and streams it directly from your Plex server.
 *  - Anything else (an .mp4/.webm/.mkv URL, an HLS .m3u8 playlist) is used as is.
 *
 * Network calls block: call resolve() off the main thread.
 */
public final class StreamResolver {
    private StreamResolver() {}

    /** Above this bitrate we prefer archive.org's lighter copy (bits per second). */
    static final double MAX_ORIGINAL_BPS = 12e6;

    public static final class Result {
        public final String url;
        public final String title;
        Result(String url, String title) { this.url = url; this.title = title; }
    }

    public static boolean isRemote(String v) {
        String l = v.toLowerCase(Locale.US);
        return l.startsWith("http://") || l.startsWith("https://");
    }

    public static boolean needsResolving(String v) {
        String l = v.toLowerCase(Locale.US);
        return isArchiveDetails(l) || isPlexMetadata(l);
    }

    static boolean isArchiveDetails(String l) {
        return l.contains("archive.org/details/");
    }

    static boolean isPlexMetadata(String l) {
        return l.contains("/library/metadata/") && l.contains("x-plex-token=");
    }

    public static Result resolve(String input) throws Exception {
        String l = input.toLowerCase(Locale.US);
        if (isArchiveDetails(l)) return archive(input);
        if (isPlexMetadata(l)) return plex(input);
        return new Result(input, null);
    }

    // ------------------------------------------------------------ archive.org

    static Result archive(String input) throws Exception {
        Uri u = Uri.parse(input.trim());
        // path: /details/ITEM[/optional/file.mp4]
        java.util.List<String> seg = u.getPathSegments();
        int i = seg.indexOf("details");
        if (i < 0 || i + 1 >= seg.size()) throw new IllegalArgumentException("Not an archive.org item link");
        String item = seg.get(i + 1);
        StringBuilder wanted = new StringBuilder();
        for (int k = i + 2; k < seg.size(); k++) {
            if (wanted.length() > 0) wanted.append('/');
            wanted.append(seg.get(k));
        }
        JSONObject meta = new JSONObject(get("https://archive.org/metadata/" + Uri.encode(item), null));
        String title = meta.optJSONObject("metadata") == null ? item
                : meta.getJSONObject("metadata").optString("title", item);
        JSONArray files = meta.optJSONArray("files");
        if (files == null || files.length() == 0) throw new IllegalStateException("archive.org item has no files");
        String name = wanted.length() > 0 ? wanted.toString() : pickArchiveVideo(files);
        if (name == null) throw new IllegalStateException("No playable video in this archive.org item");
        return new Result(archiveDownloadUrl(item, name), title);
    }

    static String archiveDownloadUrl(String item, String name) {
        StringBuilder sb = new StringBuilder("https://archive.org/download/").append(Uri.encode(item));
        for (String part : name.split("/")) sb.append('/').append(Uri.encode(part));
        return sb.toString();
    }

    /** Picks the best file to stream from an archive.org metadata "files" array. */
    static String pickArchiveVideo(JSONArray files) {
        String original = null, derivative = null;
        double originalBps = 0;
        int derivRank = 99;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            String name = f.optString("name", "");
            String fmt = f.optString("format", "").toLowerCase(Locale.US);
            String n = name.toLowerCase(Locale.US);
            if (!(n.endsWith(".mp4") || n.endsWith(".m4v") || n.endsWith(".webm") || n.endsWith(".ogv")
                    || n.endsWith(".mkv") || n.endsWith(".mov"))) continue;
            String src = f.optString("source", "");
            boolean isOriginal = "original".equals(src) || (src.length() == 0 && fmt.equals("mpeg4"));
            if (isOriginal) {
                if (original == null) {
                    original = name;
                    double size = parseNum(f.optString("size", "0"));
                    double len = parseLength(f.optString("length", "0"));
                    originalBps = len > 0 ? size * 8 / len : 0;
                }
                continue;
            }
            int rank = fmt.equals("h.264 ia") ? 0 : fmt.equals("h.264") ? 1 : fmt.contains("512kb") ? 2
                    : fmt.contains("mpeg4") ? 3 : n.endsWith(".mp4") ? 4 : 5;
            if (rank < derivRank) { derivRank = rank; derivative = name; }
        }
        if (original != null && (derivative == null || (originalBps > 0 && originalBps <= MAX_ORIGINAL_BPS))) {
            return original;
        }
        return derivative != null ? derivative : original;
    }

    static double parseNum(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    /** archive.org lengths are either seconds ("331.29") or "mm:ss" / "hh:mm:ss". */
    static double parseLength(String s) {
        if (s == null || s.length() == 0) return 0;
        if (!s.contains(":")) return parseNum(s);
        double t = 0;
        for (String p : s.split(":")) t = t * 60 + parseNum(p);
        return t;
    }

    // ------------------------------------------------------------ Plex

    static Result plex(String input) throws Exception {
        Uri u = Uri.parse(input.trim());
        String token = u.getQueryParameter("X-Plex-Token");
        String base = u.getScheme() + "://" + u.getEncodedAuthority();
        String xml = get(input, "application/xml");
        XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
        p.setInput(new StringReader(xml));
        String partKey = null, title = null;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev != XmlPullParser.START_TAG) continue;
            String tag = p.getName();
            if (title == null && ("Video".equals(tag) || "Track".equals(tag))) {
                title = p.getAttributeValue(null, "title");
            }
            if ("Part".equals(tag) && partKey == null) {
                partKey = p.getAttributeValue(null, "key");
            }
        }
        if (partKey == null) throw new IllegalStateException("Plex didn't list a media file for that item");
        String url = base + partKey + (partKey.contains("?") ? "&" : "?") + "X-Plex-Token=" + Uri.encode(token);
        return new Result(url, title);
    }

    // ------------------------------------------------------------ http

    static String get(String url, String accept) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "WondersOfExercise/0.6 (Android)");
        if (accept != null) c.setRequestProperty("Accept", accept);
        try {
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new IllegalStateException("Server answered " + code + " for " + Uri.parse(url).getHost());
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
