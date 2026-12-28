package com.alnoor.downloader;

import android.content.Context;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/** The yt-dlp engine. GPL-3.0. */
final class YtDl {
    private static final Pattern PROGRESS =
            Pattern.compile("([\\d.]+)%\\s+of\\s+~?\\s*([\\d.]+\\w+)(?:\\s+at\\s+([\\d.]+\\w+/s))?");
    private static boolean ready;

    static synchronized void init(Context c) throws Exception {
        if (ready) return;
        YoutubeDL.getInstance().init(c.getApplicationContext());
        FFmpeg.getInstance().init(c.getApplicationContext());
        ready = true;
    }

    private static final Object UPDATING = new Object();

    /** Sites change often, so the engine has to be refreshed now and then. */
    static void update(Context c) throws Exception {
        synchronized (UPDATING) {       // its own lock: downloads and checks do not wait for this
            init(c);
            YoutubeDL.getInstance().updateYoutubeDL(c.getApplicationContext(), YoutubeDL.UpdateChannel._STABLE);
            Task.prefs(c).edit().putLong("updated", System.currentTimeMillis()).apply();
        }
    }

    /** Loads the engine early so the first request is quicker, and updates it every three days. */
    static void refreshInBackground(final Context c) {
        new Thread() {
            @Override
            public void run() {
                try {
                    init(c);
                    if (System.currentTimeMillis() - Task.prefs(c).getLong("updated", 0) > 3 * 86400000L) update(c);
                } catch (Exception ignored) {
                    // Offline or rate limited: the installed version is used.
                }
            }
        }.start();
    }

    /**
     * The library switches yt-dlp's cache off unless a folder is named. With it, the site's player
     * code is downloaded and worked out once instead of before every single download.
     */
    private static void cache(Context c, YoutubeDLRequest r) {
        r.addOption("--cache-dir", new File(c.getCacheDir(), "yt-dlp").getPath());
    }

    private static File kept(Context c, String url) {
        return new File(new File(c.getCacheDir(), "info"), Integer.toHexString(url.hashCode()) + ".json");
    }

    /** What the quality menu has already looked up does not need looking up again. */
    private static void keep(Context c, String url, String json) {
        File file = kept(c, url);
        file.getParentFile().mkdirs();
        try {
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(json.getBytes("UTF-8"));
            } finally {
                out.close();
            }
        } catch (IOException ignored) {
            file.delete();
        }
    }

    private static String run(Context c, YoutubeDLRequest r) throws Exception {
        init(c);
        cache(c, r);
        try {
            return YoutubeDL.getInstance().execute(r, "info" + Task.newId(), null).getOut();
        } catch (Exception e) {
            throw new IOException(reason(e));
        }
    }

    /** JSON with the videos of a search ("ytsearch30:words") or a playlist address. */
    static String list(Context c, String target, int limit) throws Exception {
        YoutubeDLRequest r = new YoutubeDLRequest(target);
        r.addOption("--flat-playlist");
        r.addOption("-J");
        r.addOption("--playlist-end", String.valueOf(limit));
        return run(c, r);
    }

    /** JSON with the title and available formats of one video. */
    static String info(Context c, String url, Browser.Page from) throws Exception {
        YoutubeDLRequest r = new YoutubeDLRequest(url);
        if (from != null) headers(r, from.referer, from.agent, from.cookie);
        r.addOption("-J");
        r.addOption("--no-playlist");
        String json = run(c, r);
        if (from == null) keep(c, url, json);
        return json;
    }

    /** Some sites only serve their video to the browser that is showing the page. */
    private static void headers(YoutubeDLRequest r, String referer, String agent, String cookie) {
        if (referer.length() > 0) r.addOption("--referer", referer);
        if (agent.length() > 0) r.addOption("--user-agent", agent);
        if (cookie.length() > 0) r.addOption("--add-header", "Cookie:" + cookie);
    }

    static String reason(Exception e) {
        String message = String.valueOf(e.getMessage());
        int at = message.lastIndexOf("ERROR:");
        if (at >= 0) message = message.substring(at + 6).trim();
        return message.length() > 160 ? message.substring(0, 160) : message;
    }

    private static YoutubeDLRequest request(Context c, Task t, File out, File saved) {
        YoutubeDLRequest r = saved == null ? new YoutubeDLRequest(t.url)
                : new YoutubeDLRequest(Collections.<String>emptyList());
        if (saved != null) r.addOption("--load-info-json", saved.getPath());
        cache(c, r);
        r.addOption("--no-playlist");
        r.addOption("--no-mtime");
        r.addOption("--newline");
        String name = "%(title).60B";
        if (t.fixedName) {
            name = t.title.replaceAll("[\\\\/:*?\"<>|%\\p{Cntrl}]", "_");
            if (name.length() > 60) name = name.substring(0, 60);
        }
        r.addOption("-o", out.getPath() + "/" + name + ".%(ext)s");
        headers(r, t.referer, t.agent, t.cookie);
        r.addOption("-N", "4");
        if (t.audioOnly) {
            r.addOption("-f", "ba/b");
            r.addOption("-x");
            r.addOption("--audio-format", "mp3");
            r.addOption("--audio-quality", t.bitrate + "K");
        } else {
            // "res" is the smaller side, so this also works for upright videos.
            r.addOption("-S", (t.height > 0 ? "res:" + t.height : "res") + ",vcodec:h264,acodec:m4a");
            r.addOption("-f", "bv*+ba/b");
            r.addOption("--merge-output-format", "mp4");
        }
        return r;
    }

    /** Returns the finished file, or null when paused or cancelled. Partial files allow resume. */
    static File download(Context c, final Task t, final Task.Control control, File work) throws Exception {
        init(c);
        if (control.stop) return null;
        File out = new File(work, "yt");
        out.mkdirs();
        // Video links expire, so saved details are only used while they are fresh.
        File saved = kept(c, t.url);
        boolean reuse = t.referer.length() == 0 && t.cookie.length() == 0
                && System.currentTimeMillis() - saved.lastModified() < 60 * 60 * 1000L;
        YoutubeDLRequest r = request(c, t, out, reuse ? saved : null);
        final String id = "task" + t.id;
        final boolean[] finished = {false};
        // Pause and cancel work by ending the yt-dlp process.
        Thread watcher = new Thread() {
            @Override
            public void run() {
                while (!finished[0]) {
                    if (control.stop) YoutubeDL.getInstance().destroyProcessById(id);
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        };
        watcher.start();
        try {
            Function3<Float, Long, String, Unit> progress = new Function3<Float, Long, String, Unit>() {
                public Unit invoke(Float percent, Long eta, String line) {
                    Matcher m = PROGRESS.matcher(line);
                    if (m.find()) {
                        t.percent = (int) Float.parseFloat(m.group(1));
                        t.amount = m.group(2).replace("iB", "B");
                        t.speed = m.group(3) != null ? m.group(3).replace("iB", "B") : "";
                    } else if (line.startsWith("[download] Destination")) {
                        t.speed = "Downloading...";
                    } else if (line.startsWith("[")) {
                        t.speed = "Getting video link...";
                    }
                    return Unit.INSTANCE;
                }
            };
            try {
                YoutubeDL.getInstance().execute(r, id, progress);
            } catch (Exception e) {
                if (!reuse || control.stop) throw e;
                saved.delete();                 // the saved link no longer works: look it up again
                YoutubeDL.getInstance().execute(request(c, t, out, null), id, progress);
            }
        } catch (Exception e) {
            if (control.stop) return null;
            throw new IOException(reason(e));
        } finally {
            finished[0] = true;
        }
        if (control.stop) return null;
        File best = null;
        File[] files = out.listFiles();
        if (files != null) for (File f : files) {
            if (!f.getName().endsWith(".part") && (best == null || f.length() > best.length())) best = f;
        }
        if (best == null) throw new IOException("No file was downloaded");
        return best;
    }
}
