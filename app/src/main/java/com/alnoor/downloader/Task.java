package com.alnoor.downloader;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One download and the persisted download list. GPL-3.0. */
final class Task {
    static final int RUNNING = 0, PAUSED = 1, DONE = 2, FAILED = 3, SAVING = 4, QUEUED = 5;

    static final class Control {
        volatile boolean stop;
    }

    long id, size;
    String url, title, image = "", quality = "", uri = "", mime = "", error = "";
    String referer = "", agent = "", cookie = "";
    boolean audioOnly, fixedName;
    int height, bitrate;            // wanted video height (0 = best) or MP3 kbit/s
    volatile int state, percent;
    volatile String speed = "", amount = "";
    volatile Control control;       // only while queued or running
    volatile boolean cancelled, again;   // again: resume once the old run has stopped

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
                t.cookie = o.optString("cookie");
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
                if (t.state == RUNNING || t.state == SAVING || t.state == QUEUED) t.state = PAUSED;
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

    static synchronized void save(Context c) {
        JSONArray a = new JSONArray();
        try {
            for (Task t : all(c)) {
                a.put(new JSONObject().put("id", t.id).put("url", t.url).put("title", t.title)
                        .put("image", t.image).put("quality", t.quality).put("uri", t.uri).put("mime", t.mime)
                        .put("error", t.error).put("audioOnly", t.audioOnly).put("height", t.height)
                        .put("bitrate", t.bitrate).put("size", t.size).put("percent", t.percent)
                        .put("amount", t.amount).put("state", t.state).put("referer", t.referer)
                        .put("agent", t.agent).put("cookie", t.cookie).put("fixedName", t.fixedName));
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

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("alnoor", Context.MODE_PRIVATE);
    }

    static String folder(Context c) {
        return prefs(c).getString("folder", "AlnoorDownloader");
    }
}
