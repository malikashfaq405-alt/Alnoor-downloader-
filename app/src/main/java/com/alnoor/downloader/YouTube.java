package com.alnoor.downloader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/** Fast search and suggestions over plain HTTPS, without starting yt-dlp. GPL-3.0. */
final class YouTube {
    static final class Video {
        String id, title, info = "", image, length = "";
        boolean playlist;
    }

    static final class Results {
        final List<Video> videos = new ArrayList<Video>();
        String next;            // token for the following page, or null
    }

    private static String read(HttpURLConnection c) throws IOException {
        try {
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /** Pass the words for the first page, or the token of the previous page for more. */
    static Results search(String words, String token, boolean playlists) throws Exception {
        String country = Locale.getDefault().getCountry();
        JSONObject client = new JSONObject().put("clientName", "WEB").put("clientVersion", "2.20250101.00.00")
                .put("hl", "en").put("gl", country.length() == 2 ? country : "US");
        JSONObject body = new JSONObject().put("context", new JSONObject().put("client", client));
        if (token == null) {
            body.put("query", words);
            if (playlists) body.put("params", "EgIQAw==");       // YouTube's "Playlists" filter
        } else body.put("continuation", token);
        HttpURLConnection c = (HttpURLConnection)
                new URL("https://www.youtube.com/youtubei/v1/search?prettyPrint=false").openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        OutputStream o = c.getOutputStream();
        o.write(body.toString().getBytes("UTF-8"));
        o.close();
        Results r = new Results();
        collect(new JSONObject(read(c)), r);
        return r;
    }

    private static void collect(Object node, Results r) {
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collect(a.opt(i), r);
        } else if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject video = o.optJSONObject("videoRenderer");
            if (video != null) {
                add(video, r);
                return;
            }
            JSONObject list = o.optJSONObject("lockupViewModel");
            if (list != null && "LOCKUP_CONTENT_TYPE_PLAYLIST".equals(list.optString("contentType"))) {
                addPlaylist(list, r);
                return;
            }
            JSONObject old = o.optJSONObject("playlistRenderer");
            if (old != null) {
                Video v = new Video();
                v.playlist = true;
                v.id = old.optString("playlistId");
                v.title = text(old.optJSONObject("title"));
                v.info = old.optString("videoCount") + " videos";
                v.image = find(old, "url", "http");
                if (v.id.length() > 0 && v.title.length() > 0) r.videos.add(v);
                return;
            }
            JSONObject command = o.optJSONObject("continuationCommand");
            if (command != null && command.has("token")) r.next = command.optString("token");
            for (Iterator<String> keys = o.keys(); keys.hasNext(); ) collect(o.opt(keys.next()), r);
        }
    }

    private static void addPlaylist(JSONObject o, Results r) {
        Video v = new Video();
        v.playlist = true;
        v.id = o.optString("contentId");
        JSONObject meta = o.optJSONObject("metadata");
        meta = meta == null ? null : meta.optJSONObject("lockupMetadataViewModel");
        JSONObject title = meta == null ? null : meta.optJSONObject("title");
        v.title = title == null ? "" : title.optString("content");
        v.image = find(o.opt("contentImage"), "url", "http");
        String count = find(o.opt("contentImage"), "text", "");
        v.info = count.length() > 0 ? count : "Playlist";
        if (v.id.length() > 0 && v.title.length() > 0) r.videos.add(v);
    }

    /** The first text stored under this key, anywhere inside, that starts as expected. */
    private static String find(Object node, String key, String start) {
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String s = find(a.opt(i), key, start);
                if (s.length() > 0) return s;
            }
        } else if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Object value = o.opt(key);
            if (value instanceof String && ((String) value).startsWith(start)) return (String) value;
            for (Iterator<String> keys = o.keys(); keys.hasNext(); ) {
                String s = find(o.opt(keys.next()), key, start);
                if (s.length() > 0) return s;
            }
        }
        return "";
    }

    private static String text(JSONObject o) {
        if (o == null) return "";
        String simple = o.optString("simpleText");
        if (simple.length() > 0) return simple;
        StringBuilder s = new StringBuilder();
        JSONArray runs = o.optJSONArray("runs");
        if (runs != null) for (int i = 0; i < runs.length(); i++) s.append(runs.optJSONObject(i).optString("text"));
        return s.toString();
    }

    private static void add(JSONObject o, Results r) {
        Video v = new Video();
        v.id = o.optString("videoId");
        v.title = text(o.optJSONObject("title"));
        if (v.id.length() != 11 || v.title.length() == 0) return;
        v.image = "https://i.ytimg.com/vi/" + v.id + "/mqdefault.jpg";
        v.length = text(o.optJSONObject("lengthText"));
        String who = text(o.optJSONObject("ownerText"));
        String views = text(o.optJSONObject("shortViewCountText"));
        v.info = who + (who.length() > 0 && views.length() > 0 ? " \u2022 " : "") + views;
        r.videos.add(v);
    }

    /** The "did you mean to type" list that YouTube's own search box uses. */
    static List<String> suggest(String typed) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(
                "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&ie=utf-8&oe=utf-8&q="
                        + URLEncoder.encode(typed, "UTF-8")).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(5000);
        JSONArray words = new JSONArray(read(c)).getJSONArray(1);
        List<String> list = new ArrayList<String>();
        for (int i = 0; i < words.length() && list.size() < 8; i++) list.add(words.getString(i));
        return list;
    }
}
