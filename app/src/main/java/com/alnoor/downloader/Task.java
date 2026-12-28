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
    private static long lastId;

    long id;
    String url, audioUrl, title, quality = "", cookie, referer, mime = "", uri = "", error = "";
    boolean hls, audioOnly, live, ytdlp;
    int height;
    volatile String note = "";
    int state;
    long size;
    int percent;

    volatile Engine.Control control;   // only while running
    volatile boolean cancelled;
    long speedBytes, speedTime, speed, started;

    private static List<Task> all;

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
                t.audioUrl = o.optString("audioUrl", null);
                t.title = o.getString("title");
                t.quality = o.optString("quality");
                t.cookie = o.optString("cookie", null);
                t.referer = o.optString("referer", null);
                t.mime = o.optString("mime");
                t.uri = o.optString("uri");
                t.error = o.optString("error");
                t.hls = o.optBoolean("hls");
                t.ytdlp = o.optBoolean("ytdlp");
                t.height = o.optInt("height");
                t.audioOnly = o.optBoolean("audioOnly");
                t.live = o.optBoolean("live");
                t.size = o.optLong("size");
                t.percent = o.optInt("percent");
                t.state = o.optInt("state");
                // The process was killed while this was running.
                if (t.state == RUNNING || t.state == SAVING || t.state == QUEUED) t.state = PAUSED;
                all.add(t);
            }
        } catch (Exception ignored) {
        }
        return all;
    }

    static synchronized void save(Context c) {
        JSONArray a = new JSONArray();
        try {
            for (Task t : all(c)) {
                JSONObject o = new JSONObject();
                o.put("id", t.id).put("url", t.url).put("audioUrl", t.audioUrl).put("title", t.title)
                        .put("quality", t.quality).put("cookie", t.cookie).put("referer", t.referer)
                        .put("mime", t.mime).put("uri", t.uri).put("error", t.error).put("hls", t.hls).put("ytdlp", t.ytdlp).put("height", t.height)
                        .put("audioOnly", t.audioOnly).put("live", t.live).put("size", t.size)
                        .put("percent", t.percent).put("state", t.state);
                a.put(o);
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
}
