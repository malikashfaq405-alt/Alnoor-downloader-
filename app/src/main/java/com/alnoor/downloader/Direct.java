package com.alnoor.downloader;

import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Downloads a plain video file over HTTP without starting yt-dlp: the first request already carries
 * data. Uses several connections when the server supports ranges, resumes, and retries. GPL-3.0.
 */
final class Direct {
    /** Thrown when the address turns out not to be a plain file; yt-dlp then handles it. */
    static final class NotAFile extends Exception {
    }

    /** A problem that trying again cannot fix. */
    private static final class Fatal extends IOException {
        Fatal(String message) {
            super(message);
        }
    }

    private static final int PARTS = 4;
    private static final long SPLIT_FROM = 4 * 1024 * 1024;

    private static final class Segment {
        long start, end, done;          // end is inclusive, -1 when the size is unknown
        volatile HttpURLConnection connection;
    }

    private final Task t;
    private final Task.Control control;
    private final android.content.Context context;
    private final File data, stateFile;
    private final List<Segment> segments = new ArrayList<Segment>();
    private long total = -1;
    private String tag = "";            // strong ETag or date: the file must still be the same on resume
    private volatile IOException failure;
    private volatile boolean restart, ended;
    private int restarts;

    static boolean handles(Task t) {
        if (t.audioOnly || t.direct < 0 || !t.url.regionMatches(true, 0, "http", 0, 4)) return false;
        String path = android.net.Uri.parse(t.url).getPath();
        return path != null && path.toLowerCase(Locale.US).matches(".*\\.(mp4|m4v|webm|mkv|mov)$");
    }

    private Direct(android.content.Context c, Task task, Task.Control k, File work) {
        context = c;
        t = task;
        control = k;
        data = new File(work, "direct.part");
        stateFile = new File(work, "direct.json");
    }

    /** Returns the finished file, or null when paused or cancelled. */
    static File download(android.content.Context c, Task t, Task.Control control, File work) throws Exception {
        return new Direct(c, t, control, work).run(work);
    }

    private HttpURLConnection open(long from, long to) throws IOException {
        String address = t.url;
        String firstHost = new URL(address).getHost();
        for (int redirect = 0; redirect < 8; redirect++) {
            URL url = new URL(address);
            HttpURLConnection h = (HttpURLConnection) url.openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(15000);
            h.setReadTimeout(20000);
            h.setRequestProperty("Accept-Encoding", "identity");
            h.setRequestProperty("Range", "bytes=" + from + "-" + (to >= 0 ? String.valueOf(to) : ""));
            if (from > 0 && tag.length() > 0) h.setRequestProperty("If-Range", tag);
            if (t.agent.length() > 0) h.setRequestProperty("User-Agent", t.agent);
            // Neither is sent over plain HTTP when the link itself was HTTPS.
            boolean safe = !t.url.regionMatches(true, 0, "https:", 0, 6) || "https".equals(url.getProtocol());
            if (t.referer.length() > 0 && safe) h.setRequestProperty("Referer", t.referer);
            // Cookies belong to the site they came from and are not sent on to another one.
            if (t.cookie.length() > 0 && safe && url.getHost().equalsIgnoreCase(firstHost)) {
                h.setRequestProperty("Cookie", t.cookie);
            }
            int code = h.getResponseCode();
            if (code >= 300 && code < 400 && h.getHeaderField("Location") != null) {
                address = new URL(url, h.getHeaderField("Location")).toString();
                h.disconnect();
                if (!Safety.redirectAllowed(url.toString(), address)) throw new Fatal("Unsafe redirect blocked");
                continue;
            }
            return h;
        }
        throw new Fatal("Too many redirects");
    }

    private File run(File work) throws Exception {
        work.mkdirs();
        HttpURLConnection first = null;
        if (!load()) {
            // The first request both tells us about the file and delivers its first bytes.
            first = connect();
            if (first == null) return null;
        }
        checkSpace();
        t.direct = 1;
        t.speed = "Downloading...";
        List<Thread> threads = new ArrayList<Thread>();
        for (int i = 0; i < segments.size(); i++) {
            final Segment s = segments.get(i);
            final HttpURLConnection ready = i == 0 ? first : null;
            Thread worker = new Thread() {
                @Override
                public void run() {
                    fetch(s, ready);
                }
            };
            threads.add(worker);
            worker.start();
        }
        long previous = sum(), then = System.currentTimeMillis(), stored = then;
        while (true) {
            boolean alive = false;
            for (Thread w : threads) alive |= w.isAlive();
            if (!alive) break;
            Thread.sleep(100);
            if (control.stop || failure != null || restart) {
                ended = true;
                for (Segment s : segments) {
                    HttpURLConnection h = s.connection;
                    if (h != null) h.disconnect();      // ends a read that is waiting
                }
            }
            long now = System.currentTimeMillis(), have = sum();
            if (now - then >= 700) {
                if (have >= previous) {
                    long rate = (have - previous) * 1000 / (now - then);
                    t.speed = Ui.size(rate) + "/s";
                    t.eta = total > 0 && rate > 0 ? (total - have) / rate : -1;
                }
                previous = have;
                then = now;
            }
            t.got = have;
            t.total = Math.max(total, 0);
            if (total > 0) {
                t.percent = (int) (have * 100 / total);
                t.amount = Ui.size(total);
            } else t.amount = Ui.size(have);
            if (now - stored >= 1000) {
                store();
                stored = now;
            }
        }
        store();
        if (control.stop) return null;
        if (restart) {
            if (++restarts > 2) throw new IOException("The file on the server keeps changing");
            // The file on the server changed or it forgot how to resume: begin again.
            data.delete();
            stateFile.delete();
            segments.clear();
            total = -1;
            tag = "";
            restart = ended = false;
            t.percent = 0;
            return run(work);
        }
        if (failure != null) throw failure;
        if (total >= 0 && (sum() != total || data.length() != total)) {
            throw new IOException("The file arrived incomplete");
        }
        File done = new File(work, name());
        if (!data.renameTo(done)) throw new IOException("The file could not be saved");
        stateFile.delete();
        return done;
    }

    private HttpURLConnection connect() throws Exception {
        HttpURLConnection h;
        try {
            h = open(0, -1);
        } catch (IOException e) {
            if (control.stop) return null;
            throw e;
        }
        int code = h.getResponseCode();
        t.firstResponse();
        String type = String.valueOf(h.getContentType()).toLowerCase(Locale.US);
        if (code == 404 || code == 410) throw new Fatal("The file is no longer on the server (HTTP " + code + ")");
        if (code >= 500) throw new IOException("The server has a problem (HTTP " + code + ")");
        if ((code != 200 && code != 206) || type.startsWith("text/") || type.contains("mpegurl")
                || type.contains("dash+xml")) {
            h.disconnect();
            t.direct = -1;
            throw new NotAFile();
        }
        String etag = h.getHeaderField("ETag");
        tag = etag != null && !etag.startsWith("W/") ? etag : String.valueOf(h.getHeaderField("Last-Modified"));
        if (tag.equals("null")) tag = "";
        boolean ranges = false;
        if (code == 206) {
            String range = String.valueOf(h.getHeaderField("Content-Range"));
            int slash = range.lastIndexOf('/');
            try {
                total = Long.parseLong(range.substring(slash + 1).trim());
                ranges = true;
            } catch (NumberFormatException ignored) {
                total = -1;
            }
        }
        if (total < 0) total = h.getContentLengthLong();
        data.delete();
        segments.clear();
        int count = ranges && total >= SPLIT_FROM ? PARTS : 1;
        for (int i = 0; i < count; i++) {
            Segment s = new Segment();
            s.start = total > 0 ? total * i / count : 0;
            s.end = total > 0 ? total * (i + 1) / count - 1 : -1;
            segments.add(s);
        }
        return h;
    }

    private void fetch(Segment s, HttpURLConnection ready) {
        int failures = 0;
        while (!control.stop && !ended && (s.end < 0 || s.start + s.done <= s.end)) {
            long before = s.done;
            HttpURLConnection h = ready;
            ready = null;
            try {
                long from = s.start + s.done;
                if (h == null) {
                    h = open(from, s.end);
                    int code = h.getResponseCode();
                    if (code == 200 && from > 0) {
                        if (segments.size() == 1 && (total < 0 || h.getContentLengthLong() == total)) {
                            s.done = 0;                 // no resume on this server: from the start again
                            before = 0;
                        } else {
                            restart = true;
                            return;
                        }
                    } else if (code == 416) {
                        restart = true;
                        return;
                    } else if (code >= 400 && code < 500) {
                        throw new Fatal("The server refused the request (HTTP " + code + ")");
                    } else if (code != 200 && code != 206) {
                        throw new IOException("The server has a problem (HTTP " + code + ")");
                    }
                }
                s.connection = h;
                InputStream in = h.getInputStream();
                RandomAccessFile file = new RandomAccessFile(data, "rw");
                try {
                    if (s.end < 0 && s.done == 0) file.setLength(0);
                    file.seek(s.start + s.done);
                    byte[] b = new byte[65536];
                    int n;
                    while (!control.stop && !ended && (s.end < 0 || s.start + s.done <= s.end)
                            && (n = in.read(b)) > 0) {
                        if (s.end >= 0) n = (int) Math.min(n, s.end - s.start - s.done + 1);
                        t.firstByte();
                        try {
                            file.write(b, 0, n);
                        } catch (IOException e) {
                            throw new Fatal("Not enough storage space");
                        }
                        s.done += n;
                    }
                } finally {
                    file.close();
                }
                if (control.stop || ended) return;
                if (s.end < 0) return;                  // size unknown: the server ended the file
                if (s.start + s.done <= s.end) throw new IOException("Connection closed early");
                if (segments.size() > 1) h.disconnect();    // the server was still sending the rest
            } catch (Fatal e) {
                failure = e;
                return;
            } catch (Exception e) {
                if (control.stop || ended) return;
                if (s.done > before) failures = 0;
                if (!Ui.online(context)) {
                    t.speed = "Waiting for network...";
                } else if (++failures > 6) {
                    failure = new IOException("Connection lost: " + e.getMessage());
                    return;
                } else t.speed = "Connection lost, retrying (" + failures + ")...";
                long until = System.currentTimeMillis() + Math.min(8000, 500L << failures);
                while (!control.stop && !ended && System.currentTimeMillis() < until) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException stop) {
                        return;
                    }
                }
                if (s.end < 0) s.done = 0;
            }
        }
    }

    private long sum() {
        long n = 0;
        for (Segment s : segments) n += s.done;
        return n;
    }

    private void checkSpace() throws IOException {
        if (total <= 0) return;
        // The file is copied into the gallery afterwards, so room for that copy is needed too.
        long needed = total - sum() + total + 10 * 1024 * 1024;
        if (new StatFs(data.getParent()).getAvailableBytes() < needed) {
            throw new Fatal("Not enough storage space (" + Ui.size(needed) + " needed)");
        }
    }

    private boolean load() {
        if (!data.exists() || !stateFile.exists()) return false;
        try {
            byte[] b = new byte[(int) stateFile.length()];
            FileInputStream in = new FileInputStream(stateFile);
            int n = in.read(b);
            in.close();
            JSONObject o = new JSONObject(new String(b, 0, n, "UTF-8"));
            if (!o.getString("url").equals(t.url)) return false;
            total = o.getLong("total");
            tag = o.getString("tag");
            JSONArray parts = o.getJSONArray("parts");
            for (int i = 0; i < parts.length(); i++) {
                JSONArray p = parts.getJSONArray(i);
                Segment s = new Segment();
                s.start = p.getLong(0);
                s.end = p.getLong(1);
                s.done = p.getLong(2);
                segments.add(s);
            }
            if (total < 0 || segments.isEmpty()) {
                segments.clear();
                total = -1;
                return false;
            }
            return true;
        } catch (Exception e) {
            segments.clear();
            total = -1;
            return false;
        }
    }

    private void store() {
        try {
            JSONArray parts = new JSONArray();
            for (Segment s : segments) parts.put(new JSONArray().put(s.start).put(s.end).put(s.done));
            FileOutputStream out = new FileOutputStream(stateFile);
            out.write(new JSONObject().put("url", t.url).put("total", total).put("tag", tag).put("parts", parts)
                    .toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {
        }
    }

    private String name() {
        String path = android.net.Uri.parse(t.url).getPath();
        String last = path.substring(path.lastIndexOf('/') + 1);
        int dot = last.lastIndexOf('.');
        String extension = last.substring(dot).toLowerCase(Locale.US);
        String name = t.fixedName ? t.title : last.substring(0, dot);
        try {
            if (!t.fixedName) name = URLDecoder.decode(name.replace("+", "%2B"), "UTF-8");
        } catch (Exception ignored) {
        }
        name = Safety.fileName(name.replace('%', '_'));
        if (name.length() > 60) name = name.substring(0, 60);
        return name + extension;
    }
}
