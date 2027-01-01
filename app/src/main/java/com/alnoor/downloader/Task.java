package com.alnoor.downloader;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One download and the persisted download list. GPL-3.0. */
final class Task {
    static final int RUNNING = 0, PAUSED = 1, DONE = 2, FAILED = 3, SAVING = 4, QUEUED = 5;

    static final class Control {
        volatile boolean stop;
        volatile boolean finish;    // a live recording: stop and keep what has arrived
        volatile boolean wifi;      // stopped only because Wi-Fi went away: queue again
    }

    long id, size;
    String url, title, image = "", quality = "", uri = "", mime = "", error = "";
    String referer = "", agent = "", cookie = "";
    boolean audioOnly, fixedName;
    int height, bitrate;            // wanted video height (0 = best) or MP3 kbit/s
    volatile int state, percent;
    volatile String speed = "", amount = "";
    volatile Control control;       // only while queued or running
    volatile long got, total;       // bytes received and expected (0 when unknown)
    volatile long eta = -1;         // seconds left, -1 when unknown
    volatile boolean cancelled, again;   // again: resume once the old run has stopped
    volatile boolean live;          // a live stream being recorded
    volatile boolean userPaused;    // paused by hand: not restarted on its own
    boolean interrupted;            // was running when the app was closed
    volatile int direct;            // 1: fetched without yt-dlp, -1: needs yt-dlp
    long pressed;                   // when Download was pressed, 0 once measured
    volatile int startMs;           // press to first data
    private volatile boolean answered;

    void firstResponse() {
        if (answered || pressed == 0) return;
        answered = true;
        android.util.Log.i("AlnoorTiming", "task " + id + " response " + (SystemClock.elapsedRealtime() - pressed));
    }

    void firstByte() {
        if (startMs != 0 || pressed == 0) return;
        startMs = (int) Math.max(1, SystemClock.elapsedRealtime() - pressed);
        android.util.Log.i("AlnoorTiming", "task " + id + " first byte " + startMs);
    }

    private static List<Task> all;
    private static long lastId;

    static synchronized List<Task> all(Context c) {
        if (all != null) return all;
        all = new ArrayList<Task>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("tasks", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Task t = new Task();
                t.id = o.getLong("id");
                t.url = o.getString("url");
                t.title = o.getString("title");
                t.image = o.optString("image");
                t.quality = o.optString("quality");
                t.uri = o.optString("uri");
                t.mime = o.optString("mime");
                t.referer = o.optString("referer");
                t.agent = o.optString("agent");
                t.cookie = Safety.open(o.optString("cookie"));
                t.fixedName = o.optBoolean("fixedName");
                t.error = o.optString("error");
                t.audioOnly = o.optBoolean("audioOnly");
                t.height = o.optInt("height");
                t.bitrate = o.optInt("bitrate", 192);
                t.size = o.optLong("size");
                t.percent = o.optInt("percent");
                t.amount = o.optString("amount");
                t.state = o.optInt("state");
                // The process was killed while this was running.
                t.userPaused = o.optBoolean("userPaused");
                t.startMs = o.optInt("startMs");
                t.got = o.optLong("got");
                t.total = o.optLong("total");
                t.live = o.optBoolean("live");
                if (t.state == RUNNING || t.state == SAVING || t.state == QUEUED) {
                    t.state = PAUSED;
                    t.interrupted = !t.userPaused;
                }
                all.add(t);
            }
        } catch (Exception ignored) {
        }
        return all;
    }

    /** A copy that is safe to loop over while the list changes. */
    static synchronized List<Task> snapshot(Context c) {
        return new ArrayList<Task>(all(c));
    }

    private static boolean saving;
    private static android.os.Handler writer;

    /**
     * Writes the list shortly, in the background, once however many times this is asked in a row:
     * with hundreds of downloads a write per change would hold up the screen.
     */
    static synchronized void save(Context c) {
        if (saving) return;
        saving = true;
        if (writer == null) {
            android.os.HandlerThread thread = new android.os.HandlerThread("alnoor-save");
            thread.start();
            writer = new android.os.Handler(thread.getLooper());
        }
        final Context app = c.getApplicationContext();
        writer.postDelayed(new Runnable() {
            public void run() {
                write(app);
            }
        }, 300);
    }

    private static void write(Context c) {
        List<Task> now;
        synchronized (Task.class) {
            saving = false;
            now = snapshot(c);
        }
        JSONArray a = new JSONArray();
        try {
            for (Task t : now) {
                if (t.state == DONE) t.cookie = "";
                a.put(new JSONObject().put("id", t.id).put("url", t.url).put("title", t.title)
                        .put("image", t.image).put("quality", t.quality).put("uri", t.uri).put("mime", t.mime)
                        .put("error", t.error).put("audioOnly", t.audioOnly).put("height", t.height)
                        .put("bitrate", t.bitrate).put("size", t.size).put("percent", t.percent)
                        .put("amount", t.amount).put("state", t.state).put("referer", t.referer)
                        .put("agent", t.agent).put("cookie", t.state == DONE ? "" : Safety.seal(t.cookie)).put("fixedName", t.fixedName)
                        .put("userPaused", t.userPaused).put("startMs", t.startMs).put("got", t.got).put("total", t.total).put("live", t.live));
            }
        } catch (Exception ignored) {
        }
        prefs(c).edit().putString("tasks", a.toString()).apply();
    }

    /** Unique even when many downloads are added in the same millisecond. */
    static synchronized long newId() {
        lastId = Math.max(System.currentTimeMillis(), lastId + 1);
        return lastId;
    }

    static synchronized void add(Context c, Task t) {
        all(c).add(0, t);
    }

    static synchronized void remove(Context c, Task t) {
        all(c).remove(t);
    }

    static synchronized Task find(Context c, long id) {
        for (Task t : all(c)) if (t.id == id) return t;
        return null;
    }

    /** An unfinished download of the same thing, so that it is not added twice. */
    static synchronized Task unfinished(Context c, String url, boolean audio, int height, int bitrate) {
        for (Task t : all(c)) {
            if (t.state != DONE && t.url.equals(url) && t.audioOnly == audio
                    // Height 0 is "Original quality": the link has one video only, so a
                    // choice made before that was known (720p, say) is the same file.
                    && (audio ? t.bitrate == bitrate
                    : t.height == height || t.height == 0 || height == 0)) return t;
        }
        return null;
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("alnoor", Context.MODE_PRIVATE);
    }

    static String folder(Context c) {
        return prefs(c).getString("folder", "AlnoorDownloader");
    }
}
