package com.alnoor.downloader;

import android.content.Context;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
            // Replacing the engine while it runs would break that run.
            boolean alone = Engine.LOCK.writeLock().tryLock(60, java.util.concurrent.TimeUnit.SECONDS);
            if (!alone) throw new IOException("Downloads are running. Try again when they finish.");
            try {
                YoutubeDL.getInstance().updateYoutubeDL(c.getApplicationContext(), YoutubeDL.UpdateChannel._STABLE);
            } finally {
                Engine.LOCK.writeLock().unlock();
            }
            Task.prefs(c).edit().putLong("updated", System.currentTimeMillis()).apply();
        }
        Engine.compile(c.getApplicationContext());
    }

    /** Loads the engine early so the first request is quicker, and updates it every three days. */
    static void refreshInBackground(final Context c) {
        new Thread() {
            @Override
            public void run() {
                Ui.stepBack();
                try {
                    init(c);
                    try {
                        if (System.currentTimeMillis() - Task.prefs(c).getLong("updated", 0) > 3 * 86400000L) {
                            update(c);
                        }
                    } finally {
                        init(c);
                        Engine.compile(c);
                    }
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
        String name = Integer.toHexString(url.hashCode());
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-1").digest(url.getBytes("UTF-8"))) {
                hex.append(String.format("%02x", b));
            }
            name = hex.toString();
        } catch (Exception ignored) {
        }
        return new File(new File(c.getCacheDir(), "info"), name + ".json");
    }

    /** What has been looked up once does not need looking up again. */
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

    private static String run(Context c, YoutubeDLRequest r, String id) throws Exception {
        init(c);
        cache(c, r);
        boolean entered = Engine.enter();
        try {
            return YoutubeDL.getInstance().execute(r, id, null).getOut();
        } catch (Exception e) {
            throw new IOException(reason(e));
        } finally {
            Engine.leave(entered);
        }
    }

    /** One look-up of a video's details, shared by everyone who asks while it is running. */
    private static final class Lookup {
        final String id = "info" + Task.newId();
        final CountDownLatch done = new CountDownLatch(1);
        String json;
        Exception error;
        int downloads;          // downloads waiting for it: then it must not be cancelled
    }

    private static final Map<String, Lookup> LOOKUPS = new HashMap<String, Lookup>();

    /** JSON with the videos of a search ("ytsearch30:words") or a playlist address. */
    static String list(Context c, String target, int limit) throws Exception {
        YoutubeDLRequest r = new YoutubeDLRequest(target);
        r.addOption("--flat-playlist");
        r.addOption("-J");
        r.addOption("--playlist-end", String.valueOf(limit));
        return run(c, r, "list" + Task.newId());
    }

    /** JSON with the title and available formats of one video. */
    static String info(Context c, String url, Browser.Page from) throws Exception {
        Lookup lookup;
        boolean mine = false;
        synchronized (LOOKUPS) {
            lookup = LOOKUPS.get(url);
            if (lookup == null) {
                lookup = new Lookup();
                LOOKUPS.put(url, lookup);
                mine = true;
            }
        }
        if (mine) {
            File jar = new File(c.getCacheDir(), lookup.id + ".cookies");
            try {
                YoutubeDLRequest r = new YoutubeDLRequest(url);
                if (from != null) headers(r, url, from.referer, from.agent, from.cookie, jar);
                r.addOption("-J");
                r.addOption("--no-playlist");
                lookup.json = run(c, r, lookup.id);
                if (from == null || from.cookie.length() == 0) keep(c, url, lookup.json);
            } catch (Exception e) {
                lookup.error = e;
            } finally {
                jar.delete();
                synchronized (LOOKUPS) {
                    LOOKUPS.remove(url);
                }
                lookup.done.countDown();
            }
        }
        lookup.done.await();
        if (lookup.error != null) throw lookup.error;
        return lookup.json;
    }

    /** The menu was closed without downloading: stop looking, unless a download wants the answer. */
    static void cancelInfo(String url) {
        final Lookup lookup;
        synchronized (LOOKUPS) {
            lookup = LOOKUPS.get(url);
            if (lookup == null || lookup.downloads > 0) return;
        }
        new Thread() {
            @Override
            public void run() {
                YoutubeDL.getInstance().destroyProcessById(lookup.id);
            }
        }.start();
    }

    /** Looks up the next download in the queue while the slots are still busy. */
    static void prefetch(final Context c, final Task t) {
        if (System.currentTimeMillis() - kept(c, t.url).lastModified() < FRESH) return;
        final Browser.Page from = new Browser.Page();
        from.referer = t.referer;
        from.agent = t.agent;
        from.cookie = t.cookie;
        new Thread() {
            @Override
            public void run() {
                try {
                    info(c, t.url, from);
                } catch (Exception ignored) {
                    // The download itself will report the problem.
                }
            }
        }.start();
    }

    /** If the details are being looked up right now, waiting for them beats starting a second look-up. */
    private static void join(Task t, Task.Control control) throws InterruptedException {
        Lookup lookup;
        synchronized (LOOKUPS) {
            lookup = LOOKUPS.get(t.url);
            if (lookup == null) return;
            lookup.downloads++;
        }
        t.speed = "Reading video details...";
        while (!control.stop && !lookup.done.await(100, TimeUnit.MILLISECONDS)) {
            // Keep checking so that Pause works while waiting.
        }
    }

    /** Some sites only serve their video to the browser that is showing the page. */
    private static void headers(YoutubeDLRequest r, String url, String referer, String agent, String cookie,
                                File jar) throws IOException {
        if (referer.length() > 0) r.addOption("--referer", referer);
        if (agent.length() > 0) r.addOption("--user-agent", agent);
        if (cookie.length() > 0 && Safety.cookieFile(jar, url, cookie) != null) {
            r.addOption("--cookies", jar.getPath());
        }
    }

    /** "12.34MiB" as a number of bytes. */
    static long bytes(String size) {
        Matcher m = Pattern.compile("([\\d.]+)([KMG]?)i?B").matcher(size);
        if (!m.matches()) return 0;
        double n = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        return (long) (n * (unit.equals("G") ? 1L << 30 : unit.equals("M") ? 1L << 20
                : unit.equals("K") ? 1L << 10 : 1));
    }

    static String reason(Exception e) {
        String message = String.valueOf(e.getMessage());
        int at = message.lastIndexOf("ERROR:");
        if (at >= 0) message = message.substring(at + 6).trim();
        return message.length() > 160 ? message.substring(0, 160) : message;
    }

    private static YoutubeDLRequest request(Context c, Task t, File out, File saved) throws IOException {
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
        headers(r, t.url, t.referer, t.agent, t.cookie, new File(out.getParentFile(), "cookies.txt"));
        r.addOption("-N", "4");
        r.addOption("--socket-timeout", "20");
        r.addOption("--retries", "10");
        r.addOption("--fragment-retries", "10");
        r.addOption("--retry-sleep", "2");
        r.addOption("--abort-on-unavailable-fragments");    // never call a file with holes complete
        r.addOption("--print", "before_dl:ALNOOR_LIVE=%(is_live)s");
        r.addOption("--no-quiet");                          // --print would otherwise hide progress
        r.addOption("--progress");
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

    private static final long FRESH = 60 * 60 * 1000L;

    /** Returns the finished file, or null when paused or cancelled. Partial files allow resume. */
    static File download(final Context c, final Task t, final Task.Control control, final File work)
            throws Exception {
        init(c);
        if (control.stop) return null;
        final File out = new File(work, "yt");
        out.mkdirs();
        if (t.live) {
            // Recording again would write over what was already captured before the app closed.
            File earlier = recording(c, out);
            if (earlier != null) return earlier;
        }
        join(t, control);
        if (control.stop) return null;
        // Video links expire, so saved details are only used while they are fresh.
        File saved = kept(c, t.url);
        boolean reuse = System.currentTimeMillis() - saved.lastModified() < FRESH;
        YoutubeDLRequest r = request(c, t, out, reuse ? saved : null);
        t.speed = "Starting engine...";
        final String id = "task" + t.id;
        final boolean[] finished = {false};
        // Pause and cancel work by ending the yt-dlp process. The same loop notes the first data.
        Thread watcher = new Thread() {
            @Override
            public void run() {
                long last = size(out), lastTime = System.currentTimeMillis();
                final long start = last;
                while (!finished[0]) {
                    if (control.stop) {
                        YoutubeDL.getInstance().destroyProcessById(id);
                        Engine.killHelpers(work);
                    }
                    long now = size(out);
                    if (now > start) t.firstByte();
                    if (t.live && System.currentTimeMillis() - lastTime >= 1000) {
                        t.amount = Ui.size(now);
                        t.got = now;
                        t.total = 0;
                        t.speed = "Recording live  " + Ui.size((now - last) * 1000
                                / (System.currentTimeMillis() - lastTime)) + "/s";
                        last = now;
                        lastTime = System.currentTimeMillis();
                    }
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        };
        watcher.start();
        boolean entered = Engine.enter();
        try {
            final int[] streams = {0};
            Function3<Float, Long, String, Unit> progress = new Function3<Float, Long, String, Unit>() {
                public Unit invoke(Float percent, Long eta, String line) {
                    Matcher m = PROGRESS.matcher(line);
                    if (line.startsWith("ALNOOR_LIVE=")) {
                        t.live = line.contains("True");
                        t.firstResponse();
                    } else if (m.find()) {
                        t.percent = (int) Float.parseFloat(m.group(1));
                        t.amount = m.group(2).replace("iB", "B");
                        t.total = bytes(m.group(2));            // yt-dlp's estimate for this stream
                        t.got = (long) (t.total * Float.parseFloat(m.group(1)) / 100);
                        t.eta = eta == null || eta < 0 ? -1 : eta;
                        String speed = m.group(3) != null ? m.group(3).replace("iB", "B") : "";
                        t.speed = streams[0] > 1 ? "Audio  " + speed : speed;
                    } else if (line.startsWith("[download] Destination:")) {
                        streams[0]++;
                        if (!t.fixedName) t.title = titleOf(line.substring(23).trim());
                        t.speed = "Downloading...";
                    } else if (line.startsWith("[info]")) {
                        t.firstResponse();
                    } else if (line.startsWith("[Merger]")) {
                        t.speed = "Merging video and audio...";
                    } else if (line.startsWith("[ExtractAudio]")) {
                        t.speed = "Converting to MP3...";
                    } else if (line.startsWith("[Fixup")) {
                        t.speed = "Finishing file...";
                    } else if (streams[0] == 0 && line.startsWith("[")) {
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
            if (!control.stop) {
                Engine.killHelpers(work);
                throw new IOException(reason(e));
            }
        } finally {
            Engine.leave(entered);
            finished[0] = true;
            new File(work, "cookies.txt").delete();
        }
        if (control.stop) return t.live && control.finish ? recording(c, out) : null;
        File best = largest(out, false);
        if (best == null || best.length() == 0) throw new IOException("No file was downloaded");
        return best;
    }

    /** "Stop & Save" on a live stream: what has arrived is turned into a normal video file. */
    private static File recording(Context c, File out) throws Exception {
        File part = largest(out, true);
        if (part == null || part.length() == 0) return null;
        String name = titleOf(part.getName().replaceAll("\\.part$", ""));
        File mp4 = new File(out, name + ".live.mp4");
        List<String> command = new ArrayList<String>();
        Collections.addAll(command, Engine.library(c, "libffmpeg.so").getPath(), "-y", "-i", part.getPath(),
                "-c", "copy", "-bsf:a", "aac_adtstoasc", "-movflags", "+faststart", mp4.getPath());
        if (Engine.run(c, command) == 0 && mp4.length() > 0) return mp4;
        mp4.delete();
        File ts = new File(out, name + ".ts");
        if (!part.renameTo(ts)) throw new IOException("The recording could not be saved");
        return ts;
    }

    static String titleOf(String path) {
        String name = new File(path).getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        name = name.replaceAll("\\.(f[\\w-]+|live)$", "");
        // A live stream's title can end up with its start time twice.
        return name.replaceAll("( \\d{4}-\\d\\d-\\d\\d \\d\\d_\\d\\d)\\1$", "$1");
    }

    private static long size(File folder) {
        long total = 0;
        File[] files = folder.listFiles();
        if (files != null) for (File f : files) {
            if (!f.getName().endsWith(".ytdl")) total += f.length();    // bookkeeping is not video data
        }
        return total;
    }

    private static File largest(File folder, boolean partial) {
        File best = null;
        File[] files = folder.listFiles();
        if (files != null) for (File f : files) {
            if (f.getName().endsWith(".ytdl") || (!partial && f.getName().endsWith(".part"))) continue;
            if (best == null || f.length() > best.length()) best = f;
        }
        return best;
    }
}
