package com.pedaltrails;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plays a YouTube video through YouTube's official embedded player (IFrame
 * Player API) inside a WebView. This is the allowed way to show YouTube in an
 * app: nothing is downloaded. Limits that come from YouTube itself:
 *  - speed can only be one of the player's rates (usually 0.25x to 2x),
 *  - there's no frame-by-frame stepping,
 *  - the owner can block embedding (errors 101 / 150).
 * The page is loaded with a youtube.com base URL so the player gets the
 * Referer it now requires (otherwise it shows error 153).
 */
public class YouTubePlayer {
    public interface Listener {
        void onReady(int durationMs, String title);
        void onEnded();
        void onError(int code);
    }

    private static final Pattern ID = Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|shorts/|embed/|live/)|youtu\\.be/|m\\.youtube\\.com/watch\\?(?:.*&)?v=)([A-Za-z0-9_-]{11})");

    /** The 11-character video id in a YouTube link, or null if it isn't one. */
    public static String videoId(String url) {
        if (url == null) return null;
        Matcher m = ID.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    public final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private volatile double timeSec;
    private volatile int state = -1;
    private float lastRate = -1;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public YouTubePlayer(Activity a, Listener l) {
        listener = l;
        web = new WebView(a);
        web.setBackgroundColor(Color.BLACK);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(new Bridge(), "PT");
    }

    public void load(String videoId, int startSec, int volume) {
        String html = "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p,iframe{position:absolute;inset:0;width:100%;height:100%;border:0}</style>"
                + "</head><body><div id='p'></div><script>"
                + "var p,rates=[1];"
                + "function onYouTubeIframeAPIReady(){p=new YT.Player('p',{videoId:'" + videoId + "',"
                + "playerVars:{controls:0,disablekb:1,playsinline:1,rel:0,iv_load_policy:3,fs:0,modestbranding:1,start:" + startSec + "},"
                + "events:{onReady:function(){rates=p.getAvailablePlaybackRates()||[1];p.setVolume(" + volume + ");"
                + "var d=p.getVideoData();PT.ready(p.getDuration(),(d&&d.title)||'');"
                + "setInterval(function(){PT.tick(p.getCurrentTime(),p.getPlayerState())},200)},"
                + "onStateChange:function(e){if(e.data===0)PT.ended()},onError:function(e){PT.error(e.data)}}})}"
                + "function rate(r){var b=rates[0];for(var i=0;i<rates.length;i++)if(Math.abs(rates[i]-r)<Math.abs(b-r))b=rates[i];"
                + "if(p.getPlaybackRate()!==b)p.setPlaybackRate(b);var s=p.getPlayerState();if(s!==1&&s!==3)p.playVideo()}"
                + "function pause(){if(p&&p.pauseVideo)p.pauseVideo()}"
                + "function seek(t){p.seekTo(t,true)}"
                + "function vol(v){p.setVolume(v);if(v>0)p.unMute();else p.mute()}"
                + "</script><script src='https://www.youtube.com/iframe_api'></script></body></html>";
        web.loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null);
    }

    private void js(String code) {
        web.evaluateJavascript("try{" + code + "}catch(e){}", null);
    }

    /** Plays at the nearest rate YouTube offers. */
    public void play(float rate) {
        if (Math.abs(rate - lastRate) < 0.04f && state == 1) return;
        lastRate = rate;
        js(String.format(Locale.US, "rate(%.2f)", rate));
    }

    public void pause() {
        lastRate = -1;
        js("pause()");
    }

    public void seekTo(double sec) { js(String.format(Locale.US, "seek(%.2f)", sec)); }

    public void setVolume(int percent) { js("vol(" + Math.max(0, Math.min(100, percent)) + ")"); }

    public int positionMs() { return (int) Math.round(timeSec * 1000); }

    public boolean isPlaying() { return state == 1 || state == 3; }

    public void release() {
        try {
            web.stopLoading();
            web.loadUrl("about:blank");
            web.destroy();
        } catch (Exception ignored) {}
    }

    public static String describeError(int code) {
        if (code == 101 || code == 150) return "The owner of this YouTube video doesn't allow it to play outside YouTube.";
        if (code == 153) return "YouTube refused the player setup (error 153). This tablet's web viewer may be too old.";
        if (code == 100) return "That YouTube video was removed or is private.";
        if (code == 5) return "This tablet can't play YouTube's video format (error 5).";
        return "YouTube error " + code + ".";
    }

    static String watchUrl(String id) { return "https://www.youtube.com/watch?v=" + Uri.encode(id); }

    public class Bridge {
        @JavascriptInterface public void ready(final double durationSec, final String title) {
            main.post(new Runnable() { @Override public void run() {
                listener.onReady((int) Math.round(durationSec * 1000), title);
            }});
        }
        @JavascriptInterface public void tick(double t, int s) { timeSec = t; state = s; }
        @JavascriptInterface public void ended() {
            state = 0;
            main.post(new Runnable() { @Override public void run() { listener.onEnded(); } });
        }
        @JavascriptInterface public void error(final int code) {
            main.post(new Runnable() { @Override public void run() { listener.onError(code); } });
        }
    }
}
