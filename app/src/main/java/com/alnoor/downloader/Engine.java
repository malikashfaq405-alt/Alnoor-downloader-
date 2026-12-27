package com.alnoor.downloader;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/** Pure Java download engine (no Android classes, so it can be tested on a PC). GPL-3.0. */
public final class Engine {

    public static final class Control {
        public volatile boolean stop;          // pause, cancel, or "finish live capture"
        public final AtomicLong done = new AtomicLong();
        public volatile long total = -1;       // bytes, -1 when unknown
        public volatile int parts, partsDone;  // HLS segments
        public volatile boolean live;
    }

    public static final class Net {
        public String userAgent = "Mozilla/5.0 (Linux; Android) AlnoorDownloader";
        public String cookie;
        public String referer;
        public Proxy proxy = Proxy.NO_PROXY;

        public HttpURLConnection open(String link, String range) throws IOException {
            String url = link;
            for (int hop = 0; hop < 8; hop++) {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(proxy);
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", userAgent);
                c.setRequestProperty("Accept-Encoding", "identity");
                if (referer != null) c.setRequestProperty("Referer", referer);
                if (cookie != null && new URL(url).getHost().equals(new URL(link).getHost())) {
                    c.setRequestProperty("Cookie", cookie);
                }
                if (range != null) c.setRequestProperty("Range", range);
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    url = new URL(new URL(url), c.getHeaderField("Location")).toString();
                    c.disconnect();
                    continue;
                }
                if (code >= 400) {
                    c.disconnect();
                    throw new IOException("Server error " + code);
                }
                return c;
            }
            throw new IOException("Too many redirects");
        }

        public String text(String link) throws IOException {
            HttpURLConnection c = open(link, null);
            try {
                InputStream in = c.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0) {
                    out.write(b, 0, n);
                    if (out.size() > 8000000) throw new IOException("Playlist too large");
                }
                return out.toString("UTF-8");
            } finally {
                c.disconnect();
            }
        }
    }

    // ---------------------------------------------------------------- HLS parsing

    public static final class Variant {
        public String url, audioUrl, label;
        public long bandwidth;
        public int height;
    }

    public static final class Segment {
        public String url, range;
        public long sequence;
    }

    public static final class Playlist {
        public final List<Variant> variants = new ArrayList<Variant>();
        public final List<Segment> segments = new ArrayList<Segment>();
        public Segment init;
        public boolean ended, encrypted;
        public double target = 4;
    }

    private static final Pattern ATTR = Pattern.compile("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)");

    private static Map<String, String> attrs(String line) {
        Map<String, String> map = new HashMap<String, String>();
        Matcher m = ATTR.matcher(line.substring(line.indexOf(':') + 1));
        while (m.find()) map.put(m.group(1), m.group(2).replace("\"", ""));
        return map;
    }

    private static String resolve(String base, String ref) throws IOException {
        return new URL(new URL(base), ref).toString();
    }

    private static String byteRange(String value, long[] next) {
        String[] p = value.split("@");
        long length = Long.parseLong(p[0].trim());
        long offset = p.length > 1 ? Long.parseLong(p[1].trim()) : next[0];
        next[0] = offset + length;
        return "bytes=" + offset + "-" + (offset + length - 1);
    }

    public static Playlist parse(String text, String base) throws IOException {
        if (!text.trim().startsWith("#EXTM3U")) throw new IOException("Not an M3U8 playlist");
        Playlist p = new Playlist();
        Map<String, String> audio = new HashMap<String, String>();
        List<String> groups = new ArrayList<String>();
        Variant pending = null;
        String group = null, range = null;
        long sequence = 0;
        long[] next = {0};
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.length() == 0) continue;
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                Map<String, String> a = attrs(line);
                pending = new Variant();
                if (a.containsKey("BANDWIDTH")) pending.bandwidth = Long.parseLong(a.get("BANDWIDTH"));
                String res = a.get("RESOLUTION");
                if (res != null && res.contains("x")) pending.height = Integer.parseInt(res.split("x")[1]);
                group = a.get("AUDIO");
            } else if (line.startsWith("#EXT-X-MEDIA:")) {
                Map<String, String> a = attrs(line);
                if ("AUDIO".equals(a.get("TYPE")) && a.containsKey("URI")) {
                    String id = a.get("GROUP-ID");
                    if (!audio.containsKey(id) || "YES".equals(a.get("DEFAULT"))) {
                        audio.put(id, resolve(base, a.get("URI")));
                    }
                }
            } else if (line.startsWith("#EXT-X-KEY") || line.startsWith("#EXT-X-SESSION-KEY")) {
                if (!"NONE".equals(attrs(line).get("METHOD"))) p.encrypted = true;
            } else if (line.startsWith("#EXT-X-MAP")) {
                Map<String, String> a = attrs(line);
                p.init = new Segment();
                p.init.url = resolve(base, a.get("URI"));
                if (a.containsKey("BYTERANGE")) p.init.range = byteRange(a.get("BYTERANGE"), new long[]{0});
            } else if (line.startsWith("#EXT-X-BYTERANGE")) {
                range = byteRange(line.substring(line.indexOf(':') + 1), next);
            } else if (line.startsWith("#EXT-X-MEDIA-SEQUENCE")) {
                sequence = Long.parseLong(line.substring(line.indexOf(':') + 1).trim());
            } else if (line.startsWith("#EXT-X-TARGETDURATION")) {
                p.target = Double.parseDouble(line.substring(line.indexOf(':') + 1).trim());
            } else if (line.startsWith("#EXT-X-ENDLIST")) {
                p.ended = true;
            } else if (!line.startsWith("#")) {
                if (pending != null) {
                    pending.url = resolve(base, line);
                    pending.label = pending.height > 0 ? pending.height + "p" : (pending.bandwidth / 1000) + " kbps";
                    p.variants.add(pending);
                    groups.add(group);
                    pending = null;
                } else {
                    Segment s = new Segment();
                    s.url = resolve(base, line);
                    s.range = range;
                    s.sequence = sequence++;
                    p.segments.add(s);
                    range = null;
                }
            }
        }
        for (int i = 0; i < p.variants.size(); i++) p.variants.get(i).audioUrl = audio.get(groups.get(i));
        Collections.sort(p.variants, new Comparator<Variant>() {
            public int compare(Variant a, Variant b) {
                return Long.valueOf(b.bandwidth).compareTo(a.bandwidth);
            }
        });
        return p;
    }

    // ---------------------------------------------------------------- downloading

    private static void copy(HttpURLConnection c, OutputStream out, Control control, long limit) throws IOException {
        InputStream in = c.getInputStream();
        byte[] b = new byte[32768];
        long got = 0;
        int n;
        while (!control.stop && got < limit && (n = in.read(b, 0, (int) Math.min(b.length, limit - got))) > 0) {
            out.write(b, 0, n);
            got += n;
            control.done.addAndGet(n);
        }
    }

    private static void runAll(int threads, List<Callable<Void>> jobs, final Control control) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads));
        try {
            CompletionService<Void> results = new ExecutorCompletionService<Void>(pool);
            for (Callable<Void> job : jobs) results.submit(job);
            for (int i = 0; i < jobs.size(); i++) results.take().get();
        } catch (ExecutionException e) {
            boolean wasStopped = control.stop;
            control.stop = true;           // make the other workers quit
            pool.shutdown();
            pool.awaitTermination(40, TimeUnit.SECONDS);
            control.stop = wasStopped;
            Throwable cause = e.getCause();
            throw cause instanceof Exception ? (Exception) cause : new IOException(String.valueOf(cause));
        } finally {
            pool.shutdown();
            pool.awaitTermination(40, TimeUnit.SECONDS);
        }
    }

    /** Downloads one file, in several ranged parts when the server allows it. Returns false if stopped. */
    public static boolean direct(final Net net, final String url, File out, File work, int threads,
                                 final Control control) throws Exception {
        work.mkdirs();
        long size = -1;
        HttpURLConnection probe = net.open(url, "bytes=0-0");
        boolean ranges = probe.getResponseCode() == 206;
        String cr = probe.getHeaderField("Content-Range");
        if (ranges && cr != null && !cr.endsWith("*")) size = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
        else ranges = false;
        probe.disconnect();
        control.done.set(0);
        control.total = size;
        if (!ranges) {
            HttpURLConnection c = net.open(url, null);
            long expected = c.getContentLength();
            control.total = expected;
            OutputStream o = new FileOutputStream(out);
            try {
                copy(c, o, control, Long.MAX_VALUE);
            } finally {
                o.close();
                c.disconnect();
            }
            if (control.stop) return false;
            if (expected >= 0 && control.done.get() < expected) throw new IOException("Connection lost");
            return true;
        }
        // The part count is fixed on the first run so that resume stays consistent.
        int count = size < 2000000 ? 1 : threads;
        File countFile = new File(work, "count-" + size);
        String[] old = work.list();
        if (old != null) for (String name : old) {
            if (name.startsWith("n")) count = Integer.parseInt(name.substring(1));
        }
        if (!countFile.exists()) countFile.createNewFile();
        new File(work, "n" + count).createNewFile();
        List<Callable<Void>> jobs = new ArrayList<Callable<Void>>();
        final File[] files = new File[count];
        for (int i = 0; i < count; i++) {
            final long from = size * i / count;
            final long to = size * (i + 1) / count;
            final File part = new File(work, "part" + i);
            files[i] = part;
            control.done.addAndGet(part.length());
            jobs.add(new Callable<Void>() {
                public Void call() throws Exception {
                    long have = part.length();
                    if (have >= to - from || control.stop) return null;
                    HttpURLConnection c = net.open(url, "bytes=" + (from + have) + "-" + (to - 1));
                    if (c.getResponseCode() != 206) throw new IOException("Server stopped supporting resume");
                    OutputStream o = new FileOutputStream(part, true);
                    try {
                        copy(c, o, control, to - from - have);
                    } finally {
                        o.close();
                        c.disconnect();
                    }
                    if (!control.stop && part.length() < to - from) throw new IOException("Connection lost");
                    return null;
                }
            });
        }
        runAll(count, jobs, control);
        if (control.stop) return false;
        join(files, out);
        return true;
    }

    private static void join(File[] files, File out) throws IOException {
        OutputStream o = new FileOutputStream(out);
        try {
            byte[] b = new byte[65536];
            for (File f : files) {
                InputStream in = new FileInputStream(f);
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
                in.close();
                f.delete();            // free space as we go
            }
        } finally {
            o.close();
        }
    }

    private static void segment(Net net, Segment s, File out, Control control) throws Exception {
        IOException last = null;
        for (int attempt = 0; attempt < 3 && !control.stop; attempt++) {
            File temp = new File(out.getPath() + ".tmp");
            long before = 0;
            try {
                HttpURLConnection c = net.open(s.url, s.range);
                if (s.range != null && c.getResponseCode() != 206) throw new IOException("Byte range not supported");
                long expected = c.getContentLength();
                OutputStream o = new FileOutputStream(temp);
                try {
                    copy(c, o, control, Long.MAX_VALUE);
                } finally {
                    o.close();
                    c.disconnect();
                    before = temp.length();
                }
                if (control.stop) return;
                if (expected >= 0 && temp.length() < expected) throw new IOException("Connection lost");
                if (!temp.renameTo(out)) throw new IOException("Cannot save segment");
                return;
            } catch (IOException e) {
                control.done.addAndGet(-before);
                last = e;
                Thread.sleep(1000);
            }
        }
        if (last != null && !control.stop) throw last;
    }

    /**
     * Downloads an HLS media playlist into one file. A finished (VOD) playlist returns false when
     * stopped so it can resume later. A live playlist is recorded until stopped, then returns true.
     */
    public static boolean hls(final Net net, String url, File out, final File work, int threads,
                              final Control control) throws Exception {
        work.mkdirs();
        Playlist p = parse(net.text(url), url);
        if (p.encrypted) throw new IOException("This stream is encrypted/protected and is not supported");
        if (!p.variants.isEmpty()) return hls(net, p.variants.get(0).url, out, work, threads, control);
        if (p.segments.isEmpty()) throw new IOException("The stream has no video segments");
        control.live = !p.ended;
        control.done.set(0);
        if (p.ended) {
            control.parts = p.segments.size();
            control.partsDone = 0;
            final File[] files = new File[p.segments.size() + (p.init == null ? 0 : 1)];
            List<Callable<Void>> jobs = new ArrayList<Callable<Void>>();
            int index = 0;
            List<Segment> all = new ArrayList<Segment>();
            if (p.init != null) all.add(p.init);
            all.addAll(p.segments);
            for (final Segment s : all) {
                final File f = new File(work, "s" + index);
                files[index++] = f;
                jobs.add(new Callable<Void>() {
                    public Void call() throws Exception {
                        if (f.exists()) control.done.addAndGet(f.length());
                        else segment(net, s, f, control);
                        synchronized (control) {
                            if (f.exists()) control.partsDone = Math.min(control.parts, control.partsDone + 1);
                        }
                        return null;
                    }
                });
            }
            runAll(threads, jobs, control);
            if (control.stop) return false;
            File joined = new File(out.getPath() + ".join");
            join(files, joined);
            if (!joined.renameTo(out)) throw new IOException("Cannot save the video");
            return true;
        }
        // Live: append new segments as the playlist moves forward.
        OutputStream o = new FileOutputStream(out);
        try {
            long last = -1;
            int failures = 0;
            File temp = new File(work, "live");
            boolean initDone = false;
            long lastNew = System.currentTimeMillis();
            while (!control.stop && !p.encrypted) {
                if (p.init != null && !initDone) {
                    append(net, p.init, temp, o, control);
                    initDone = true;
                }
                for (Segment s : p.segments) {
                    if (s.sequence <= last || control.stop) continue;
                    append(net, s, temp, o, control);
                    last = s.sequence;
                    control.partsDone++;
                    lastNew = System.currentTimeMillis();
                }
                if (p.ended || System.currentTimeMillis() - lastNew > 90000) break;
                for (int i = 0; i < p.target * 5 && !control.stop; i++) Thread.sleep(100);
                try {
                    p = parse(net.text(url), url);
                    failures = 0;
                } catch (IOException e) {
                    if (++failures > 5) break;
                }
            }
        } finally {
            o.close();
        }
        if (out.length() == 0) throw new IOException("Nothing was captured");
        return true;
    }

    private static void append(Net net, Segment s, File temp, OutputStream out, Control control) throws Exception {
        temp.delete();
        try {
            segment(net, s, temp, control);
        } catch (IOException e) {
            return;                       // a lost live segment is skipped
        }
        if (!temp.exists()) return;
        InputStream in = new FileInputStream(temp);
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        temp.delete();
    }
}
