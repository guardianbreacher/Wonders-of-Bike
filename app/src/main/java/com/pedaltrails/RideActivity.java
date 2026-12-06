package com.pedaltrails;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

/** The ride: full-screen video whose speed follows your pedaling, plus the course HUD. */
public class RideActivity extends Activity implements SurfaceHolder.Callback, MetricSource.Listener {
    public static final String EXTRA_COURSE = "course";
    private static final String TAG = "PedalTrails.Ride";
    private static final long TICK_MS = 100;

    private Prefs prefs;
    private Course course;
    private int segIndex = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // player
    private FrameLayout videoFrame;
    private SurfaceView surface;
    private SurfaceHolder holder;
    private MediaPlayer mp;
    private YouTubePlayer yt;
    private View tapLayer;
    // frame-by-frame stepping for very slow pedaling
    private boolean stepping, seekPending;
    private double crawlMs;
    private int lastStepTarget = -1;
    private static final float MIN_PLAY = 0.25f;
    private String loadedVideo;
    private boolean prepared, playing, finished;
    private float appliedRate = 0;
    private int pendingSeekMs = -1;
    private int videoW, videoH, durationMs;
    private int lastPosMs = -1;
    private boolean buffering, resolving;
    /** Links (archive.org pages, Plex items) already turned into stream URLs. */
    private final java.util.Map<String, String> resolved = new java.util.HashMap<String, String>();

    // metrics
    private MetricSource source;
    private ManualSource manual;
    private volatile Metrics latest = Metrics.EMPTY;
    private volatile String status = "";
    private volatile boolean statusGood;
    private final SpeedController speed = new SpeedController();
    private float rate;
    private long lastTickAt;

    // stats
    private boolean started;
    private double rideSec, movingSec, distanceM, kcal;
    private TextView retroText;
    private double cadSum, cadSamples, powSum, powSamples, targetSec, inTargetSec;

    // views
    private TextView courseText, segText, cueText, statusText, nextText, centerText, bannerText;
    private ProgressBar segProgress;
    private Tile calTile, coachTile, cadTile, resTile, powTile, hrTile, speedTile, timeTile, distTile;
    private HeartRateMonitor hrMonitor;
    private double hrSum, hrSamples;
    private LinearLayout manualPanel;
    private TextView manualValue;
    private FrameLayout summary;
    private View topBar, tilesRow, bottomBar;
    private TextView miniText;
    private TextView nudgeText;
    private Button pauseBtn, pauseBtn2;
    private boolean userPaused;
    private long offZoneAt, nudgedAt;
    private SeekBar seekBar;
    private TextView seekLabel;
    private View seekRow;
    private long seekTouchedAt;
    private boolean fitted, classChosen;
    /** On-screen display: "full", "min" (one small line) or "off" (nothing). */
    private String hud;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        hud = prefs.hud();
        if ("min".equals(hud)) hud = "retro"; // Minimal was removed in 0.17
        course = (Course) getIntent().getSerializableExtra(EXTRA_COURSE);
        if (course == null || course.segments.isEmpty()) { finish(); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC); // tablet volume buttons = media volume
        buildUi();
        holder = surface.getHolder();
        holder.addCallback(this);
    }

    // ===================== lifecycle =====================

    @Override protected void onResume() {
        super.onResume();
        hideSystemUi();
        startSource(Sources.create(this, prefs));
        if (prefs.hrAddress().length() > 0) {
            hrMonitor = new HeartRateMonitor(this, prefs.hrAddress());
            hrMonitor.start();
        }
        lastTickAt = SystemClock.elapsedRealtime();
        handler.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
        if (source != null) source.stop();
        if (hrMonitor != null) { hrMonitor.stop(); hrMonitor = null; }
        pausePlayer();
        speed.reset();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
    }

    @Override public void onBackPressed() {
        if (summary.getVisibility() == View.VISIBLE) { finish(); return; }
        endRide(false);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    // ===================== metrics source =====================

    private void startSource(MetricSource s) {
        source = s;
        manual = s instanceof ManualSource ? (ManualSource) s : null;
        manualPanel.setVisibility(manual != null ? View.VISIBLE : View.GONE);
        applyHud();
        updateManualLabel();
        latest = Metrics.EMPTY;
        s.start(this);
    }

    @Override public void onMetrics(Metrics m) { latest = m; }

    @Override public void onStatus(final String s) {
        status = s;
        statusGood = s.endsWith("connected") || s.startsWith("On-screen");
    }

    @Override public void onFailed(final String reason) {
        handler.post(new Runnable() { @Override public void run() {
            if (isFinishing() || source instanceof ManualSource) return;
            source.stop();
            showBanner(reason + "\nUsing the on-screen speed control instead.", 9000);
            startSource(new ManualSource());
        }});
    }

    // ===================== main loop =====================

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            float dt = Math.min(0.5f, (now - lastTickAt) / 1000f);
            lastTickAt = now;
            step(dt);
            handler.postDelayed(this, TICK_MS);
        }
    };

    private void step(float dt) {
        Metrics m = latest;
        if (!m.isFresh(3000)) m = new Metrics(0, Float.NaN, Float.NaN, 0);
        float target = finished || buffering ? 0 : SpeedController.targetFor(m, prefs, segment());
        rate = speed.update(target, dt, prefs);
        if (!finished) {
            if (userPaused) { stepping = false; if (playing) pausePlayer(); }
            else applyRate(rate);
        }

        Course.Segment seg = segment();
        if (prepared && hasPlayer()) {
            int pos = safePosition();
            if (lastPosMs >= 0 && pos > lastPosMs && pos - lastPosMs < 3000) {
                distanceM += (pos - lastPosMs) / 1000.0 * filmedMps();
            }
            lastPosMs = pos;
            if (!finished && seg != null && seg.endSec >= 0 && pos >= seg.endSec * 1000) {
                advanceSegment();
            } else if (!finished && stepping && durationMs > 0 && crawlMs >= durationMs - 80) {
                advanceSegment(); // crept all the way to the end
            }
        }

        // stats
        float cad = Float.isNaN(m.cadence) ? 0 : m.cadence;
        if (!started && rate > 0) started = true;
        if (started && !finished) {
            rideSec += dt;
            // calories, estimated. With a heart rate: Keytel et al. 2005 (heart rate, age, weight, sex).
            // Without one: about 1 kcal per kJ of work (the usual bike-computer rule).
            float wNow = SpeedController.watts(m);
            float hrK = heartRate(m);
            if (cad > 0 && !Float.isNaN(hrK) && hrK > 60) {
                double kg = prefs.riderWeightLb() * 0.4536, age = prefs.riderAge();
                double perMin = "f".equals(prefs.riderSex())
                        ? (-20.4022 + 0.4472 * hrK - 0.1263 * kg + 0.074 * age) / 4.184
                        : (-55.0969 + 0.6309 * hrK + 0.1988 * kg + 0.2017 * age) / 4.184;
                if (perMin > 0) kcal += perMin * dt / 60.0;
            } else if (wNow > 0) kcal += wNow * dt / 1000.0;
            if (rate > 0) movingSec += dt;
            if (cad > 0) { cadSum += cad * dt; cadSamples += dt; }
            if (!Float.isNaN(m.power) && m.power > 0) { powSum += m.power * dt; powSamples += dt; }
            float hrNow = heartRate(m);
            if (!Float.isNaN(hrNow) && hrNow > 0) { hrSum += hrNow * dt; hrSamples += dt; }
            if (seg != null && seg.hasCadenceTarget() && rate > 0) {
                targetSec += dt;
                if (cad >= seg.cadMin && cad <= seg.cadMax) inTargetSec += dt;
            }
        }
        updateHud(m, seg);
    }

    /** Heart rate from a paired strap/watch, else from the bike if it reports one. */
    private float heartRate(Metrics m) {
        float h = hrMonitor != null ? hrMonitor.bpm() : Float.NaN;
        return Float.isNaN(h) ? m.heartRate : h;
    }

    private double filmedMps() { return prefs.filmedMph() * 0.44704; }

    private Course.Segment segment() {
        return segIndex < course.segments.size() ? course.segments.get(segIndex) : null;
    }

    // ===================== course flow =====================

    private void startSegment(int i) {
        segIndex = i;
        Course.Segment s = segment();
        if (s == null) return;
        int startMs = (int) Math.round(s.startSec * 1000);
        if (s.video.equals(loadedVideo) && hasPlayer()) {
            if (prepared) {
                int pos = safePosition();
                if (Math.abs(pos - startMs) > 1500 || !playing && pos >= durationMs - 500) {
                    if (yt != null) yt.seekTo(startMs / 1000.0); else mp.seekTo(startMs);
                    lastPosMs = -1;
                    stepping = false;
                }
            } else {
                pendingSeekMs = startMs;
            }
        } else {
            loadVideo(s.video, startMs);
        }
        if (course.segments.size() > 1 && s.hasCadenceTarget()) {
            nudge(s.label + "  ·  " + range(s.cadMin, s.cadMax) + " rpm", 0, 4000);
        }
    }

    private void advanceSegment() {
        if (segIndex + 1 >= course.segments.size()) {
            endRide(true);
        } else {
            startSegment(segIndex + 1);
        }
    }

    /** Fits the built-in free ride / interval class to the video once its length is known. */
    private void fitCourse() {
        if (!course.autoIntervals || fitted || durationMs <= 0) return;
        fitted = true;
        course.buildIntervals(durationMs / 1000.0);
        if (course.classCount > 1 && !classChosen) { pausePlayer(); showClassPicker(); return; }
        startSegment(0);
    }

    private void startClass(int i) {
        if (userPaused) setUserPaused(false);
        classChosen = true;
        course.classIndex = i;
        course.buildIntervals(durationMs / 1000.0);
        restart();
    }

    private void showClassPicker() {
        summary.removeAllViews();
        LinearLayout col = Ui.column(this);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(Ui.text(this, "Pick a class", 36, Color.WHITE, true));
        col.addView(Ui.text(this, course.baseName + "  ·  " + course.classMinutes + "-minute classes", 18, Ui.MUTED, false));
        double[][] rs = Course.classRanges(durationMs / 1000.0, course.classMinutes);
        LinearLayout row = null;
        for (int i = 0; i < rs.length; i++) {
            if (i % 4 == 0) { row = Ui.row(this); col.addView(row); }
            final int idx = i;
            row.addView(Ui.button(this, "Class " + (i + 1) + "\n" + Ui.clock((long) rs[i][0]) + "–" + Ui.clock((long) rs[i][1]),
                    i == course.classIndex ? Ui.ACCENT : 0xFF3A4A42, new View.OnClickListener() {
                @Override public void onClick(View v) { startClass(idx); }
            }), Ui.wrap(this, 6));
        }
        col.addView(Ui.button(this, "Back", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        }), Ui.wrap(this, 14));
        summary.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        summary.setVisibility(View.VISIBLE);
    }

    /** Skip ahead or rewind (the seek bar). */
    private void seekToMs(int ms) {
        if (!prepared || !hasPlayer() || durationMs <= 0) return;
        ms = Math.max(0, Math.min(durationMs - 200, ms));
        seekTouchedAt = SystemClock.elapsedRealtime();
        if (yt != null) yt.seekTo(ms / 1000.0); else mp.seekTo(ms);
        lastPosMs = -1;
        stepping = false;
        crawlMs = ms;
        double t = ms / 1000.0;
        int idx = 0;
        for (int i = 0; i < course.segments.size(); i++) {
            Course.Segment g = course.segments.get(i);
            if (t >= g.startSec) idx = i;
        }
        if (idx != segIndex) {
            segIndex = idx;
            Course.Segment g = segment();
            if (g != null && course.segments.size() > 1 && g.hasCadenceTarget()) nudge(g.label + "  ·  " + range(g.cadMin, g.cadMax) + " rpm", 0, 3000);
        }
    }

    private void endRide(boolean completed) {
        finished = true;
        pausePlayer();
        showSummary(completed);
    }

    private void restart() {
        summary.setVisibility(View.GONE);
        finished = false;
        started = false;
        kcal = 0;
        rideSec = movingSec = distanceM = cadSum = cadSamples = powSum = powSamples = targetSec = inTargetSec = 0;
        hrSum = hrSamples = 0;
        speed.reset();
        startSegment(0);
    }

    // ===================== video player =====================

    private boolean hasPlayer() { return mp != null || yt != null; }

    private void loadVideo(final String video, final int startMs) {
        releasePlayer();
        String ytId = YouTubePlayer.videoId(video);
        if (ytId != null) {
            loadYouTube(video, ytId, startMs);
            return;
        }
        if (StreamResolver.needsResolving(video) && !resolved.containsKey(video)) {
            resolving = true;
            loadedVideo = video;
            new Thread(new Runnable() { @Override public void run() {
                String url = null, err = null;
                try {
                    StreamResolver.Result r = StreamResolver.resolve(video);
                    url = r.url;
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final String fUrl = url, fErr = err;
                handler.post(new Runnable() { @Override public void run() {
                    resolving = false;
                    if (isFinishing() || !video.equals(loadedVideo)) return;
                    if (fUrl == null) {
                        showError("Couldn't find a playable video at that link.\n" + (fErr == null ? "" : fErr));
                        return;
                    }
                    resolved.put(video, fUrl);
                    loadedVideo = null;
                    loadVideo(video, startMs);
                }});
            }}, "ResolveLink").start();
            return;
        }
        String playUrl = resolved.containsKey(video) ? resolved.get(video) : video;
        loadedVideo = video;
        prepared = false;
        pendingSeekMs = startMs > 0 ? startMs : -1;
        lastPosMs = -1;
        mp = new MediaPlayer();
        try {
            if (holder != null && holder.getSurface() != null && holder.getSurface().isValid()) {
                mp.setDisplay(holder);
            }
            if (playUrl.startsWith("content://") || StreamResolver.isRemote(playUrl)) {
                mp.setDataSource(this, Uri.parse(playUrl));
            } else {
                mp.setDataSource(playUrl);
            }
        } catch (Exception e) {
            showError("Couldn't open the video:\n" + video);
            return;
        }
        mp.setScreenOnWhilePlaying(true);
        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer p) {
                if (p != mp) return;
                prepared = true;
                durationMs = p.getDuration();
                applyVolume();
                if (pendingSeekMs > 0) p.seekTo(pendingSeekMs);
                pendingSeekMs = -1;
                layoutVideo(p.getVideoWidth(), p.getVideoHeight());
                fitCourse();
            }
        });
        mp.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
            @Override public void onSeekComplete(MediaPlayer p) { seekPending = false; }
        });
        mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
            @Override public void onVideoSizeChanged(MediaPlayer p, int w, int h) { layoutVideo(w, h); }
        });
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(MediaPlayer p) {
                if (p != mp || finished) return;
                playing = false;
                appliedRate = 0;
                advanceSegment();
            }
        });
        mp.setOnInfoListener(new MediaPlayer.OnInfoListener() {
            @Override public boolean onInfo(MediaPlayer p, int what, int extra) {
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) buffering = true;
                else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) buffering = false;
                return false;
            }
        });
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override public boolean onError(MediaPlayer p, int what, int extra) {
                Log.w(TAG, "player error " + what + "/" + extra);
                showError((StreamResolver.isRemote(resolved.containsKey(loadedVideo) ? resolved.get(loadedVideo) : String.valueOf(loadedVideo))
                        ? "The stream stopped or can't be played (error " : "This video can't be played on this device (error ")
                        + what + "/" + extra + ").\nH.264 MP4 at 1080p or lower works best.");
                return true;
            }
        });
        mp.prepareAsync();
    }

    private void loadYouTube(String video, String id, int startMs) {
        loadedVideo = video;
        prepared = false;
        lastPosMs = -1;
        surface.setVisibility(View.INVISIBLE);
        yt = new YouTubePlayer(this, new YouTubePlayer.Listener() {
            @Override public void onReady(int dur, String title) {
                if (yt == null) return;
                prepared = true;
                durationMs = dur;
                yt.setVolume(prefs.videoAudio() ? prefs.volume() : 0);
                yt.pause();
                if (title != null && title.length() > 0 && course.baseName != null && course.baseName.startsWith("YouTube video")) {
                    course.baseName = title + course.baseName.substring("YouTube video".length());
                    course.name = course.baseName;
                }
                fitCourse();
            }
            @Override public void onEnded() {
                if (yt == null || finished) return;
                playing = false;
                advanceSegment();
            }
            @Override public void onError(int code) {
                showError(YouTubePlayer.describeError(code));
            }
        });
        videoFrame.addView(yt.web, 1, new FrameLayout.LayoutParams(-1, -1));
        yt.load(id, startMs / 1000, prefs.videoAudio() ? prefs.volume() : 0);
    }

    private void layoutVideo(int w, int h) {
        if (w <= 0 || h <= 0) return;
        videoW = w;
        videoH = h;
        int W = videoFrame.getWidth(), H = videoFrame.getHeight();
        if (W == 0 || H == 0) {
            videoFrame.post(new Runnable() { @Override public void run() { layoutVideo(videoW, videoH); } });
            return;
        }
        float sx = (float) W / w, sy = (float) H / h;
        float s = prefs.fillScreen() ? Math.max(sx, sy) : Math.min(sx, sy);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(w * s), Math.round(h * s), Gravity.CENTER);
        surface.setLayoutParams(lp);
    }

    private int safePosition() {
        if (yt != null) return yt.positionMs();
        if (stepping) return (int) crawlMs;
        try { return mp.getCurrentPosition(); } catch (Exception e) { return lastPosMs < 0 ? 0 : lastPosMs; }
    }

    private void applyRate(float r) {
        if (!prepared || !hasPlayer()) return;
        if (yt != null) {
            // YouTube: only its own speeds (usually 0.25x-2x) and no frame stepping.
            if (r < 0.18f) { if (playing) pausePlayer(); return; }
            yt.play(Math.max(MIN_PLAY, r));
            playing = true;
            appliedRate = r;
            return;
        }
        if (r <= 0) {
            stepping = false;
            if (playing) pausePlayer();
            return;
        }
        if (r < MIN_PLAY) {
            if (prefs.frameStep()) { stepFrames(r); return; }
            if (r < 0.18f) { if (playing) pausePlayer(); return; }
            r = MIN_PLAY;
        }
        stepping = false;
        if (playing && Math.abs(r - appliedRate) < 0.04f) return;
        if (!setSpeed(r)) return;
        if (!playing) {
            try { mp.start(); } catch (Exception e) { return; }
            playing = true;
        }
        appliedRate = r;
    }

    /** Very slow pedaling: hold the picture and nudge it forward a frame at a time. */
    private void stepFrames(float r) {
        if (playing) pausePlayer();
        if (!stepping) {
            stepping = true;
            try { crawlMs = mp.getCurrentPosition(); } catch (Exception e) { crawlMs = Math.max(0, lastPosMs); }
            lastStepTarget = (int) crawlMs;
            seekPending = false;
        }
        crawlMs = Math.min(durationMs > 0 ? durationMs - 40 : Double.MAX_VALUE, crawlMs + r * TICK_MS);
        int target = (int) crawlMs;
        if (!seekPending && target - lastStepTarget >= 33) { // about one frame at 30 fps
            seekPending = true;
            lastStepTarget = target;
            seekExact(target);
        }
    }

    /** Seeks to the exact frame on Android 8+; older versions can only jump to keyframes. */
    private void seekExact(int ms) {
        try {
            java.lang.reflect.Method m = MediaPlayer.class.getMethod("seekTo", long.class, int.class);
            m.invoke(mp, (long) ms, 3 /* MediaPlayer.SEEK_CLOSEST */);
        } catch (Exception e) {
            try { mp.seekTo(ms); } catch (Exception ignored) { seekPending = false; }
        }
    }

    private boolean setSpeed(float r) {
        try {
            mp.setPlaybackParams(new PlaybackParams().setSpeed(r).setPitch(1f)
                    .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT));
            return true;
        } catch (Exception e) {
            // Some audio paths can't time-stretch this far; keep the picture going silently.
            try {
                mp.setPlaybackParams(new PlaybackParams().setSpeed(r).setPitch(1f)
                        .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_MUTE));
                return true;
            } catch (Exception e2) {
                Log.w(TAG, "speed " + r + " rejected", e2);
                return false;
            }
        }
    }

    private void pausePlayer() {
        if (yt != null && playing) yt.pause();
        if (mp != null && playing) {
            try { mp.pause(); } catch (Exception ignored) {}
        }
        playing = false;
        appliedRate = 0;
    }

    private void releasePlayer() {
        if (mp != null) {
            try { mp.release(); } catch (Exception ignored) {}
        }
        mp = null;
        if (yt != null && videoFrame != null) {
            videoFrame.removeView(yt.web);
            yt.release();
            yt = null;
        }
        if (surface != null) surface.setVisibility(View.VISIBLE);
        stepping = false;
        seekPending = false;
        prepared = false;
        playing = false;
        appliedRate = 0;
        buffering = false;
        loadedVideo = null;
    }

    @Override public void surfaceCreated(SurfaceHolder h) {
        if (mp != null) {
            try { mp.setDisplay(h); } catch (Exception ignored) {}
        } else if (!finished && !resolving && yt == null) {
            startSegment(segIndex);
        }
    }

    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {}

    @Override public void surfaceDestroyed(SurfaceHolder h) {
        if (mp != null) {
            try { mp.setDisplay(null); } catch (Exception ignored) {}
        }
    }

    // ===================== HUD =====================

    private void updateHud(Metrics m, Course.Segment seg) {
        float cad = Float.isNaN(m.cadence) ? 0 : m.cadence;
        float[] zone = SpeedController.gated(prefs) || (seg != null && seg.hasCadenceTarget())
                ? SpeedController.zone(seg, prefs) : null;
        cadTile.set(Ui.fmt0(cad), zone != null ? "target " + range(zone[0], zone[1]) : "rpm",
                zone == null ? 0 : judge(cad, zone[0], zone[1]));
        resTile.set(Ui.fmt0(m.resistance),
                seg != null && seg.hasResistanceTarget() ? "target " + range(seg.resMin, seg.resMax) : "%",
                Float.isNaN(m.resistance) ? 0 : judge(m.resistance, seg == null ? Float.NaN : seg.resMin, seg == null ? Float.NaN : seg.resMax));
        powTile.set(Ui.fmt0(SpeedController.watts(m)), Float.isNaN(m.power) ? "watts (est.)" : "watts", 0);
        float hr = heartRate(m);
        hrTile.set(Ui.fmt0(hr), "bpm", 0);
        float mph = rate * prefs.filmedMph();
        speedTile.set(rate <= 0 ? "0×" : String.format(Locale.US, rate < 0.1f ? "%.2f×" : "%.1f×", rate),
                prefs.metric() ? Ui.fmt1(mph * 1.609344f) + " km/h trail" : Ui.fmt1(mph) + " mph trail", 0);
        timeTile.set(Ui.clock((long) rideSec), "ride time", 0);
        distTile.set(Ui.fmt1((float) distanceUnits(distanceM)), prefs.metric() ? "km" : "miles", 0);
        calTile.set(String.valueOf(Math.round(kcal)), "burned", 0);

        courseText.setText(course.name + (course.segments.size() > 1
                ? "  ·  " + (segIndex + 1) + " of " + course.segments.size() : ""));
        segText.setText(seg == null ? "" : seg.label);
        cueText.setText(seg == null ? "" : seg.cue);
        cueText.setVisibility(seg != null && seg.cue.length() > 0 ? View.VISIBLE : View.GONE);
        statusText.setText(status);
        statusText.setTextColor(statusGood ? 0xFF8FE3B0 : Ui.SUN);

        // progress and what's next
        if (seg != null && prepared && durationMs > 0) {
            double end = seg.endSec >= 0 ? seg.endSec : durationMs / 1000.0;
            double pos = Math.max(seg.startSec, (lastPosMs < 0 ? 0 : lastPosMs) / 1000.0);
            double len = Math.max(1, end - seg.startSec);
            segProgress.setProgress((int) (1000 * Math.min(1, (pos - seg.startSec) / len)));
            double leftM = Math.max(0, end - pos) * filmedMps();
            String left = String.format(Locale.US, "%.2f %s", distanceUnits(leftM), prefs.metric() ? "km" : "mi");
            if (segIndex + 1 < course.segments.size()) {
                nextText.setText("Next: " + course.segments.get(segIndex + 1).label + " in " + left);
            } else {
                nextText.setText(left + " to the finish");
            }
        }
        // seek bar follows the video unless the rider just moved it
        if (prepared && durationMs > 0 && seekBar != null) {
            int pos = lastPosMs < 0 ? safePosition() : lastPosMs;
            if (SystemClock.elapsedRealtime() - seekTouchedAt > 800) seekBar.setProgress((int) (1000L * pos / durationMs));
            seekLabel.setText(Ui.clock(pos / 1000) + " / " + Ui.clock(durationMs / 1000));
        }
        // coach: a tile in the metrics row, green on target and red off it.
        // Hidden gets short nudges only when you drift off target.
        boolean coachOn = prepared && !finished && zone != null;
        int cst = 1;
        if (coachOn) {
            boolean gatedNow = SpeedController.gated(prefs);
            Course.Segment nx = segIndex + 1 < course.segments.size() ? course.segments.get(segIndex + 1) : null;
            double r = Math.max(gatedNow ? 1 : rate, 0.1);
            double left = seg != null && seg.endSec >= 0 ? (seg.endSec - (lastPosMs < 0 ? 0 : lastPosMs) / 1000.0) / r : -1;
            cst = judge(cad, zone[0], zone[1]);
            String arrow = cst == -1 ? "▲ " : cst == 2 ? "▼ " : "✓ ";
            coachTile.label.setText(seg != null && course.segments.size() > 1 ? seg.label.toUpperCase(Locale.US) : "ZONE");
            coachTile.set(arrow + range(zone[0], zone[1]),
                    nx != null && left > 0 ? nx.label + " in " + (left <= 10 ? (int) Math.ceil(left) + "s" : Ui.clock((long) left)) : "rpm", cst == 1 ? 1 : 3);
            long now = SystemClock.elapsedRealtime();
            if (cst != 1) {
                if (offZoneAt == 0) offZoneAt = now;
                if (now - offZoneAt > 2000 && (nudgedAt == 0 || now - nudgedAt > 20000) && !userPaused) {
                    nudgedAt = now;
                    nudge((cst == -1 ? "▲ Faster: " : "▼ Ease off: ") + range(zone[0], zone[1]) + " rpm", 3, 3500);
                }
            } else {
                if (nudgedAt != 0 && offZoneAt != 0) nudge("✓ On target", 1, 1800);
                offZoneAt = 0; nudgedAt = 0;
            }
        } else {
            offZoneAt = 0;
        }
        coachTile.view.setVisibility(coachOn && prefs.showMetric("coach") ? View.VISIBLE : View.GONE);
        miniText.setBackground(Ui.rounded(!coachOn ? 0x55000000 : cst == 1 ? 0xB02F9E5B : 0xB8C0392B, dp(20)));
        String mini = (coachOn ? (cst == -1 ? "▲ " : cst == 2 ? "▼ " : "✓ ") : "") + Math.round(cad) + " rpm  ·  " + (rate <= 0 ? "0" : String.format(Locale.US, rate < 0.1f ? "%.2f" : "%.1f", rate)) + "×";
        if (!Float.isNaN(m.resistance)) mini += "  ·  R " + Math.round(m.resistance);
        if (!Float.isNaN(hr)) mini += "  ·  HR " + Math.round(hr);
        if (zone != null) mini += "  ·  zone " + range(zone[0], zone[1]);
        if (stepping) mini += "  ·  frame by frame";
        if (seg != null && course.segments.size() > 1) mini += "  ·  " + seg.label;
        miniText.setText(mini);
        if (retroText != null && "retro".equals(hud)) {
            float w = SpeedController.watts(m);
            double roadMph = Float.isNaN(m.cadence) || m.cadence < 3 || !(w > 0) ? 0 : SpeedController.roadSpeed(w) * 2.237;
            String t = String.format(Locale.US, "%.1f  miles per hour      %d  calories burned", roadMph, Math.round(kcal));
            if (coachOn) t += "      " + (cst == -1 ? "▲ " : cst == 2 ? "▼ " : "✓ ") + range(zone[0], zone[1]) + "  target rpm";
            retroText.setText(t);
        }
        if (finished || "off".equals(hud)) {
            centerText.setVisibility(View.GONE);
        } else if (resolving) {
            centerText.setText("Finding the video...");
            centerText.setVisibility(View.VISIBLE);
        } else if (!prepared) {
            centerText.setText("Loading video...");
            centerText.setVisibility(View.VISIBLE);
        } else if (buffering) {
            centerText.setText("Buffering...");
            centerText.setVisibility(View.VISIBLE);
        } else if (userPaused) {
            centerText.setText("Paused");
            centerText.setVisibility(View.VISIBLE);
        } else if (rate <= 0) {
            if (SpeedController.gated(prefs)) {
                float[] z = SpeedController.zone(seg, prefs);
                float c = Float.isNaN(m.cadence) ? 0 : m.cadence;
                centerText.setText((c > z[1] ? "Ease off: " : "Pedal at ") + range(z[0], z[1]) + " rpm to play");
            } else {
                centerText.setText(started ? "Keep pedaling to move" : "Start pedaling to begin");
            }
            centerText.setVisibility(View.VISIBLE);
        } else {
            centerText.setVisibility(View.GONE);
        }
    }

    private double distanceUnits(double meters) {
        return prefs.metric() ? meters / 1000.0 : meters / 1609.344;
    }

    /** -1 below target, 0 no target, 1 in target, 2 above. */
    private static int judge(float v, float lo, float hi) {
        if (Float.isNaN(lo) || Float.isNaN(v)) return 0;
        if (v < lo) return -1;
        if (v > hi) return 2;
        return 1;
    }

    private static String range(float a, float b) {
        return Math.round(a) + "–" + Math.round(b);
    }

    private final Runnable hideBanner = new Runnable() {
        @Override public void run() { bannerText.setVisibility(View.GONE); }
    };

    private void showBanner(String text, long ms) {
        if ("off".equals(hud)) return;
        bannerText.setTextSize("full".equals(hud) ? 24 : 16);
        bannerText.setText(text);
        bannerText.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideBanner);
        handler.postDelayed(hideBanner, ms);
    }

    private final Runnable hideNudge = new Runnable() {
        @Override public void run() { nudgeText.setVisibility(View.GONE); }
    };

    /** Hidden display only: a small note at the bottom. state 1 = green, 3 = red, 0 = plain. */
    private void nudge(String text, int state, long ms) {
        if (!"off".equals(hud) || nudgeText == null) return;
        nudgeText.setText(text);
        nudgeText.setBackground(Ui.rounded(state == 1 ? 0xC02F9E5B : state == 3 ? 0xC8C0392B : 0xA0000000, dp(20)));
        nudgeText.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideNudge);
        handler.postDelayed(hideNudge, ms);
    }

    /** Pause the video (a phone call, or while scrubbing) and keep pedaling. */
    private void setUserPaused(boolean p) {
        userPaused = p;
        if (p && playing) pausePlayer();
        stepping = false;
        String t = p ? "▶" : "❚❚";
        if (pauseBtn != null) pauseBtn.setText(t);
        if (pauseBtn2 != null) pauseBtn2.setText(t);
    }

    private void showError(String msg) {
        finished = true;
        centerText.setText(msg);
        centerText.setVisibility(View.VISIBLE);
    }

    private void updateManualLabel() {
        if (manualValue != null && manual != null) manualValue.setText(Math.round(manual.getCadence()) + " rpm");
    }

    // ===================== layout =====================

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        videoFrame = new FrameLayout(this);
        surface = new SurfaceView(this);
        videoFrame.addView(surface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        root.addView(videoFrame, new FrameLayout.LayoutParams(-1, -1));

        // ---- top bar
        LinearLayout top = Ui.row(this);
        topBar = top;
        top.setGravity(Gravity.TOP);
        top.setPadding(dp(24), dp(16), dp(24), dp(28));
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x88000000, 0x00000000}));
        LinearLayout left = Ui.column(this);
        courseText = Ui.text(this, "", 16, Ui.MUTED, false);
        segText = Ui.text(this, "", 30, Color.WHITE, true);
        cueText = Ui.text(this, "", 18, Ui.SUN, false);
        nextText = Ui.text(this, "", 16, Ui.MUTED, false);
        left.addView(courseText);
        left.addView(segText);
        left.addView(cueText);
        left.addView(nextText);
        top.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout right = Ui.column(this);
        right.setGravity(Gravity.END);
        statusText = Ui.text(this, "", 15, Ui.MUTED, false);
        right.addView(statusText);
        // Small volume slider (video volume, on top of the tablet's own volume)
        LinearLayout volRow = Ui.row(this);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.addView(Ui.text(this, "\uD83D\uDD0A", 18, Color.WHITE, false));
        SeekBar volBar = new SeekBar(this);
        volBar.setMax(100);
        volBar.setProgress(Math.round(prefs.volume()));
        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean fromUser) {
                if (!fromUser) return;
                prefs.put("volume", (float) v);
                applyVolume();
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        volRow.addView(volBar, new LinearLayout.LayoutParams(dp(130), -2));
        right.addView(Ui.button(this, "End ride", 0xAA8B2E2E, new View.OnClickListener() {
            @Override public void onClick(View v) { endRide(false); }
        }), Ui.wrap(this, 6));
        top.addView(right);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // ---- banner (segment cues, notices)
        bannerText = Ui.text(this, "", 26, Color.WHITE, true);
        bannerText.setGravity(Gravity.CENTER);
        bannerText.setBackground(Ui.rounded(0xCC1B5E3E, dp(16)));
        bannerText.setPadding(dp(32), dp(18), dp(32), dp(18));
        bannerText.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        blp.topMargin = dp(150);
        root.addView(bannerText, blp);

        // ---- center message
        centerText = Ui.text(this, "Loading trail...", 26, Color.WHITE, true);
        centerText.setGravity(Gravity.CENTER);
        centerText.setShadowLayer(8, 0, 0, Color.BLACK);
        root.addView(centerText, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // ---- bottom HUD
        LinearLayout bottom = Ui.column(this);
        bottomBar = bottom;
        bottom.setPadding(dp(20), dp(30), dp(20), dp(16));
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xDD000000, 0x00000000}));

        manualPanel = Ui.row(this);
        manualPanel.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        manualPanel.addView(Ui.text(this, "On-screen pedaling: ", 16, Ui.MUTED, false));
        manualValue = Ui.text(this, "0 rpm", 22, Color.WHITE, true);
        manualValue.setPadding(dp(8), 0, dp(8), 0);
        addManualButton("Stop", -1);
        addManualButton("−10", -10);
        manualPanel.addView(manualValue);
        addManualButton("+10", 10);
        addManualButton("Easy 60", 1060);
        addManualButton("Cruise 75", 1075);
        addManualButton("Fast 95", 1095);
        bottom.addView(manualPanel, new LinearLayout.LayoutParams(-1, -2));

        segProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        segProgress.setMax(1000);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(8));
        plp.setMargins(dp(6), dp(8), dp(6), dp(8));
        bottom.addView(segProgress, plp);

        // video position: skip boring bits or rewind
        LinearLayout sr = Ui.row(this);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        seekLabel = Ui.text(this, "0:00", 14, 0xD0FFFFFF, false);
        View.OnClickListener togglePause = new View.OnClickListener() {
            @Override public void onClick(View v) { setUserPaused(!userPaused); }
        };
        pauseBtn = Ui.button(this, "❚❚", 0x88000000, togglePause);
        pauseBtn.setTextSize(16);
        pauseBtn.setPadding(dp(14), dp(4), dp(14), dp(4));
        sr.addView(pauseBtn, Ui.wrap(this, 4));
        sr.addView(volRow, Ui.wrap(this, 4)); // volume sits just right of pause (Full display)
        sr.addView(seekLabel, new LinearLayout.LayoutParams(dp(130), -2));
        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean fromUser) {
                if (fromUser && durationMs > 0) seekToMs((int) ((long) durationMs * v / 1000));
            }
            @Override public void onStartTrackingTouch(SeekBar b) { seekTouchedAt = SystemClock.elapsedRealtime(); }
            @Override public void onStopTrackingTouch(SeekBar b) { seekTouchedAt = SystemClock.elapsedRealtime(); }
        });
        sr.addView(seekBar, new LinearLayout.LayoutParams(0, -2, 1));
        seekRow = sr;
        bottom.addView(sr, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout tiles = Ui.row(this);
        coachTile = addTile(tiles, "ZONE");
        ((LinearLayout.LayoutParams) coachTile.view.getLayoutParams()).weight = 2;
        coachTile.view.setVisibility(View.GONE);
        cadTile = addTile(tiles, "CADENCE");
        resTile = addTile(tiles, "RESISTANCE");
        powTile = addTile(tiles, "OUTPUT");
        hrTile = addTile(tiles, "HEART RATE");
        speedTile = addTile(tiles, "SPEED");
        timeTile = addTile(tiles, "TIME");
        distTile = addTile(tiles, "DISTANCE");
        calTile = addTile(tiles, "CALORIES");
        // riders choose which numbers to see (Settings → Full display shows)
        String[] keys = {"cad", "res", "pow", "hr", "spd", "time", "dist", "cal"};
        Tile[] all = {cadTile, resTile, powTile, hrTile, speedTile, timeTile, distTile, calTile};
        for (int k = 0; k < keys.length; k++) if (!prefs.showMetric(keys[k])) all[k].view.setVisibility(View.GONE);
        GradientDrawable tbg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF39A2B, 0xFFE07B00, 0xFFC86A00});
        tbg.setStroke(dp(2), 0xFFFFD9A8);
        tiles.setBackground(tbg);
        tiles.setPadding(dp(4), dp(4), dp(4), dp(4));
        bottom.addView(tiles, new LinearLayout.LayoutParams(-1, -2));
        tilesRow = tiles;
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // ---- minimal display: one quiet line in the corner
        // ---- Retro: a 90s exercise-video banner along the bottom, in the logo's orange
        retroText = Ui.text(this, "", 30, Color.WHITE, true);
        retroText.setAllCaps(true);
        retroText.setGravity(Gravity.CENTER);
        retroText.setSingleLine(true);
        retroText.setShadowLayer(2, 3, 3, 0xFF7A3D00);
        retroText.setLetterSpacing(0.04f);
        retroText.setPadding(dp(24), dp(6), dp(24), dp(6));
        GradientDrawable rbg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF39A2B, 0xFFE07B00, 0xFFC86A00});
        rbg.setStroke(dp(2), 0xFFFFD9A8);
        retroText.setBackground(rbg);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        rlp.setMargins(dp(70), 0, dp(70), dp(36));
        root.addView(retroText, rlp);
        miniText = Ui.text(this, "", 15, 0xD0FFFFFF, true);
        miniText.setBackground(Ui.rounded(0x55000000, dp(20)));
        miniText.setPadding(dp(12), dp(4), dp(12), dp(4));
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        mlp.setMargins(dp(14), 0, 0, dp(12));
        root.addView(miniText, mlp);

        // ---- Hidden display: small, short nudges at the bottom
        nudgeText = Ui.text(this, "", 15, Color.WHITE, true);
        nudgeText.setPadding(dp(14), dp(4), dp(14), dp(4));
        nudgeText.setVisibility(View.GONE);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        nlp.bottomMargin = dp(14);
        root.addView(nudgeText, nlp);
        // ---- corner pause button (unused since 0.17.1: Retro has none)
        pauseBtn2 = Ui.button(this, "❚❚", 0x77000000, togglePause);
        pauseBtn2.setTextSize(15);
        pauseBtn2.setPadding(dp(14), dp(2), dp(14), dp(2));
        FrameLayout.LayoutParams pblp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        pblp.setMargins(0, 0, dp(14), dp(10));
        root.addView(pauseBtn2, pblp);

        // Tap the video to cycle Retro -> Full -> Hidden. A clear layer on top
        // catches taps even when the YouTube player is showing.
        tapLayer = new View(this);
        videoFrame.addView(tapLayer, new FrameLayout.LayoutParams(-1, -1));
        tapLayer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hud = "retro".equals(hud) ? "full" : "full".equals(hud) ? "off" : "retro";
                prefs.put("hud", hud);
                applyHud();
            }
        });

        // ---- summary
        summary = new FrameLayout(this);
        summary.setBackgroundColor(0xEE0B120E);
        summary.setVisibility(View.GONE);
        summary.setClickable(true);
        root.addView(summary, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        applyHud();
    }

    private void changeVolume(int delta) {
        int v = Math.max(0, Math.min(100, prefs.volume() + delta));
        prefs.put("volume", (float) v);
        applyVolume();
        showBanner("Video volume " + v + "%", 1500);
    }

    private void applyVolume() {
        float v = prefs.videoAudio() ? prefs.volume() / 100f : 0f;
        if (mp != null) { try { mp.setVolume(v, v); } catch (Exception ignored) {} }
        if (yt != null) yt.setVolume(Math.round(v * 100));
    }

    private void applyHud() {
        boolean full = "full".equals(hud), off = "off".equals(hud);
        topBar.setVisibility(full ? View.VISIBLE : View.GONE);
        tilesRow.setVisibility(full ? View.VISIBLE : View.GONE);
        segProgress.setVisibility(full ? View.VISIBLE : View.GONE);
        if (seekRow != null) seekRow.setVisibility(full ? View.VISIBLE : View.GONE);
        bottomBar.setBackground(full ? new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0x99000000, 0x00000000}) : null);
        miniText.setVisibility("min".equals(hud) ? View.VISIBLE : View.GONE);
        if (retroText != null) retroText.setVisibility("retro".equals(hud) ? View.VISIBLE : View.GONE);
        if (pauseBtn2 != null) pauseBtn2.setVisibility(View.GONE) /* no pause button in Retro (0.17.1) */;
        if (!off && nudgeText != null) nudgeText.setVisibility(View.GONE);
        // On-screen pedaling buttons stay unless the display is fully hidden.
        bottomBar.setVisibility(off ? View.GONE : View.VISIBLE);
        if (off) bannerText.setVisibility(View.GONE);
        centerText.setTextSize(full ? 26 : 18);
        FrameLayout.LayoutParams clp = (FrameLayout.LayoutParams) centerText.getLayoutParams();
        if (clp != null) {
            clp.gravity = full ? Gravity.CENTER : Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            clp.bottomMargin = full ? 0 : dp(manual != null ? 90 : 46);
            centerText.setLayoutParams(clp);
        }
    }

    private void addManualButton(String label, final int delta) {
        manualPanel.addView(Ui.button(this, label, 0xCC2E5E46, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (manual == null) return;
                if (delta == -1) manual.setCadence(0);
                else if (delta > 1000) manual.setCadence(delta - 1000);
                else manual.setCadence(manual.getCadence() + delta);
                updateManualLabel();
            }
        }), Ui.wrap(this, 4));
    }

    private Tile addTile(LinearLayout row, String label) {
        Tile t = new Tile(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMargins(dp(6), 0, dp(6), 0);
        row.addView(t.view, lp);
        return t;
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private class Tile {
        final LinearLayout view;
        final TextView label, value, sub;
        final GradientDrawable bg;

        Tile(String label) {
            view = Ui.column(RideActivity.this);
            view.setGravity(Gravity.CENTER_HORIZONTAL);
            view.setPadding(dp(8), dp(8), dp(8), dp(10));
            bg = Ui.rounded(0x00000000, dp(6));
            view.setBackground(bg);
            this.label = Ui.text(RideActivity.this, label, 13, Ui.MUTED, true);
            this.label.setTextColor(Color.WHITE);
            this.label.setAllCaps(true);
            this.label.setShadowLayer(1, 2, 2, 0xFF7A3D00);
            view.addView(this.label);
            value = Ui.text(RideActivity.this, "--", 30, Color.WHITE, true);
            sub = Ui.text(RideActivity.this, "", 14, Ui.MUTED, false);
            value.setShadowLayer(1, 2, 2, 0xFF7A3D00);
            sub.setTextColor(Color.WHITE);
            sub.setAllCaps(true);
            sub.setShadowLayer(1, 2, 2, 0xFF7A3D00);
            view.addView(value);
            view.addView(sub);
        }

        void set(String v, String s, int state) {
            value.setText(v);
            sub.setText(state == -1 ? s + "  ↑" : state == 2 ? s + "  ↓" : s);
            // green on target, red off it (above or below)
            int c = state == 1 ? 0xD02F9E5B : state == -1 || state == 2 || state == 3 ? 0xD8C0392B : 0x00000000;
            bg.setColor(c);
        }
    }

    private void showSummary(boolean completed) {
        summary.removeAllViews();
        LinearLayout col = Ui.column(this);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(Ui.text(this, completed ? (course.classCount > 1 ? "Class " + (course.classIndex + 1) + " complete!" : "Ride complete!") : "Ride ended", 40, Color.WHITE, true));
        col.addView(Ui.text(this, course.name, 20, Ui.MUTED, false));
        String units = prefs.metric() ? "km" : "miles";
        StringBuilder sb = new StringBuilder();
        sb.append("Ride time   ").append(Ui.clock((long) rideSec)).append('\n');
        sb.append("Moving time   ").append(Ui.clock((long) movingSec)).append('\n');
        sb.append("Trail distance   ").append(String.format(Locale.US, "%.2f %s", distanceUnits(distanceM), units)).append('\n');
        if (cadSamples > 0) sb.append("Average cadence   ").append(Math.round(cadSum / cadSamples)).append(" rpm\n");
        if (powSamples > 0) {
            sb.append("Average output   ").append(Math.round(powSum / powSamples)).append(" W\n");
            sb.append("Energy   ").append(Math.round(powSum / 1000.0)).append(" kJ\n");
        }
        if (hrSamples > 0) sb.append("Average heart rate   ").append(Math.round(hrSum / hrSamples)).append(" bpm\n");
        if (targetSec > 5) sb.append("Time on target cadence   ").append(Math.round(100 * inTargetSec / targetSec)).append("%\n");
        TextView stats = Ui.text(this, sb.toString().trim(), 24, Color.WHITE, false);
        stats.setGravity(Gravity.CENTER);
        stats.setLineSpacing(0, 1.35f);
        col.addView(stats, Ui.wrap(this, 24));
        LinearLayout buttons = Ui.row(this);
        buttons.addView(Ui.button(this, "Ride again", Ui.ACCENT, new View.OnClickListener() {
            @Override public void onClick(View v) { restart(); }
        }), Ui.wrap(this, 10));
        buttons.addView(Ui.button(this, "Done", 0xFF3A4A42, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        }), Ui.wrap(this, 10));
        if (completed && course.autoIntervals && course.classIndex + 1 < course.classCount) {
            final int next = course.classIndex + 1;
            buttons.addView(Ui.button(this, "Next: Class " + (next + 1), Ui.ACCENT, new View.OnClickListener() {
                @Override public void onClick(View v) { startClass(next); }
            }), Ui.wrap(this, 10));
        }
        if (course.autoIntervals && course.classCount > 1) {
            buttons.addView(Ui.button(this, "All classes", 0xFF3A4A42, new View.OnClickListener() {
                @Override public void onClick(View v) { showClassPicker(); }
            }), Ui.wrap(this, 10));
        }
        if (!completed) {
            buttons.addView(Ui.button(this, "Keep riding", 0xFF3A4A42, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    summary.setVisibility(View.GONE);
                    finished = false;
                }
            }), Ui.wrap(this, 10));
        }
        col.addView(buttons);
        summary.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        summary.setVisibility(View.VISIBLE);
    }
}
