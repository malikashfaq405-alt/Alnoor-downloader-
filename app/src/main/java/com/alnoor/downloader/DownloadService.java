package com.alnoor.downloader;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;

/** Foreground service that runs the downloads and saves them to the Gallery. GPL-3.0. */
public class DownloadService extends Service {
    static final String FOLDER = "AlnoorDownloader";
    private static final String CHANNEL = "downloads";
    private int active;
    private PowerManager.WakeLock lock;

    // Only two yt-dlp processes run at once; the rest wait in the order they were added.
    private static final java.util.ArrayList<Engine.Control> line = new java.util.ArrayList<Engine.Control>();
    private static int busy;

    private static boolean waitTurn(Task t, Engine.Control control) throws InterruptedException {
        synchronized (line) {
            while (!control.stop && (busy >= 2 || line.get(0) != control)) {
                t.state = Task.QUEUED;
                line.wait(300);
            }
            line.remove(control);
            line.notifyAll();
            if (control.stop) return false;
            busy++;
        }
        t.state = Task.RUNNING;
        return true;
    }

    private static void leave() {
        synchronized (line) {
            busy--;
            line.notifyAll();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    static void start(Context c, Task t) {
        t.state = Task.RUNNING;
        t.error = "";
        t.cancelled = false;
        t.control = new Engine.Control();
        t.started = System.currentTimeMillis();
        t.speedTime = 0;
        Task.save(c);
        c.startService(new Intent(c, DownloadService.class).putExtra("id", t.id));
    }

    static File work(Context c, Task t) {
        return new File(c.getExternalFilesDir(null), "work/" + t.id);
    }

    static File thumb(Context c, Task t) {
        return new File(c.getFilesDir(), "thumb-" + t.id + ".jpg");
    }

    static void delete(File f) {
        File[] inside = f.listFiles();
        if (inside != null) for (File child : inside) delete(child);
        f.delete();
    }

    static Engine.Net net(Context c, String cookie, String referer, String agent) {
        Engine.Net net = new Engine.Net();
        net.cookie = cookie;
        net.referer = referer;
        if (agent != null) net.userAgent = agent;
        String proxy = Task.prefs(c).getString("proxy", "");
        int colon = proxy.lastIndexOf(':');
        if (colon > 0) {
            try {
                net.proxy = new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(
                        proxy.substring(0, colon), Integer.parseInt(proxy.substring(colon + 1))));
            } catch (RuntimeException ignored) {
            }
        }
        return net;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, notification("Downloading...", true));
        final Task t = intent == null ? null : Task.find(this, intent.getLongExtra("id", 0));
        if (t == null || t.control == null) {
            if (active == 0) stopSelf();
            return START_NOT_STICKY;
        }
        if (active++ == 0) {
            lock = ((PowerManager) getSystemService(POWER_SERVICE))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alnoor:download");
            lock.acquire(6 * 60 * 60 * 1000L);
        }
        final Engine.Control control = t.control;
        if (t.ytdlp) {
            synchronized (line) {
                line.add(control);      // here, on the main thread, so the order is kept
            }
            t.state = Task.QUEUED;
        }
        new Thread() {
            @Override
            public void run() {
                String message = null;
                try {
                    boolean saved = false;
                    if (!t.ytdlp) saved = perform(t, control);
                    else if (waitTurn(t, control)) {
                        try {
                            saved = perform(t, control);
                        } finally {
                            leave();
                        }
                    }
                    if (saved) message = "Saved: " + t.title;
                    else t.state = Task.PAUSED;
                } catch (Exception e) {
                    t.state = Task.FAILED;
                    t.error = e.getMessage() == null ? "Download failed" : e.getMessage();
                    message = "Failed: " + t.title;
                }
                if (t.cancelled) {
                    delete(work(DownloadService.this, t));
                    message = null;
                }
                if (t.control == control) t.control = null;
                Task.save(DownloadService.this);
                finished(message, (int) (t.id % 100000) + 10);
            }
        }.start();
        return START_NOT_STICKY;
    }

    private synchronized void finished(final String message, final int noteId) {
        new android.os.Handler(getMainLooper()).post(new Runnable() {
            public void run() {
                NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (message != null) m.notify(noteId, notification(message, false));
                if (--active <= 0) {
                    active = 0;
                    if (lock != null && lock.isHeld()) lock.release();
                    stopForeground(true);
                    stopSelf();
                }
            }
        });
    }

    private boolean perform(Task t, Engine.Control control) throws Exception {
        File work = work(this, t);
        work.mkdirs();
        Engine.Net net = net(this, t.cookie, t.referer, Task.prefs(this).getString("agent", null));
        int threads = Task.prefs(this).getInt("threads", 8);
        File main = new File(work, "main.bin");
        File output = main;
        String mime = t.mime;
        String extension;

        if (t.ytdlp) {
            output = YtDl.download(this, t, control, work);
            if (output == null) return false;
            t.state = Task.SAVING;
            String name = output.getName();
            int dot = name.lastIndexOf('.');
            extension = dot > 0 ? name.substring(dot).toLowerCase(java.util.Locale.US) : ".mp4";
            if (dot > 0) t.title = name.substring(0, dot);
            mime = extension.equals(".mp3") ? "audio/mpeg" : extension.equals(".m4a") ? "audio/mp4"
                    : extension.equals(".webm") ? "video/webm" : extension.equals(".mkv") ? "video/x-matroska"
                    : "video/mp4";
        } else if (t.hls) {
            boolean liveNow = false;
            if (t.audioUrl != null) {
                Engine.Playlist p = Engine.parse(net.text(t.url), t.url);
                liveNow = !p.ended;
                if (liveNow) throw new IOException("Live streams with a separate audio track are not supported");
            }
            if (!main.exists() && !Engine.hls(net, t.url, main, new File(work, "v"), threads, control)) return false;
            t.live = control.live;
            if (t.cancelled) return false;
            File sound = null;
            if (t.audioUrl != null) {
                sound = new File(work, "audio.bin");
                Engine.Control second = control;
                if (!sound.exists() && !Engine.hls(net, t.audioUrl, sound, new File(work, "a"), threads, second)) {
                    return false;
                }
            }
            t.state = Task.SAVING;
            output = new File(work, "out.mp4");
            try {
                if (t.audioOnly) Media.toMp4(null, sound != null ? sound : main, output);
                else Media.toMp4(main, sound != null ? sound : main, output);
                mime = t.audioOnly ? "audio/mp4" : "video/mp4";
                extension = t.audioOnly ? ".m4a" : ".mp4";
            } catch (IOException e) {
                if (t.audioOnly || sound != null) throw e;
                output = main;                        // keep the recording as a .ts file
                mime = "video/mp2t";
                extension = ".ts";
            }
        } else {
            if (!Engine.direct(net, t.url, main, new File(work, "p"), threads, control)) return false;
            t.state = Task.SAVING;
            extension = extensionFor(mime, t.url);
            if (t.audioOnly && !extension.equals(".mp3") && !extension.equals(".m4a")) {
                output = new File(work, "out.m4a");
                Media.toMp4(null, main, output);
                mime = "audio/mp4";
                extension = ".m4a";
            }
        }
        if (t.cancelled) return false;
        if (!mime.startsWith("video/") && !mime.startsWith("audio/")) {
            mime = extension.equals(".mp3") ? "audio/mpeg" : extension.equals(".m4a") ? "audio/mp4"
                    : extension.equals(".webm") ? "video/webm" : extension.equals(".mkv") ? "video/x-matroska"
                    : "video/mp4";
        }
        if (mime.startsWith("video/")) Media.thumbnail(output, thumb(this, t));
        t.size = output.length();
        t.uri = publish(output, t.title + extension, mime).toString();
        t.mime = mime;
        t.percent = 100;
        t.state = Task.DONE;
        delete(work);
        return true;
    }

    private static String extensionFor(String mime, String url) {
        String path = String.valueOf(Uri.parse(url).getPath()).toLowerCase(java.util.Locale.US);
        for (String e : new String[]{".mp4", ".webm", ".mkv", ".mp3", ".m4a", ".ts"}) {
            if (path.endsWith(e)) return e;
        }
        if (mime.contains("webm")) return ".webm";
        if (mime.equals("audio/mpeg")) return ".mp3";
        if (mime.startsWith("audio/")) return ".m4a";
        return ".mp4";
    }

    private Uri publish(File file, String name, String mime) throws IOException {
        boolean audio = mime.startsWith("audio/");
        ContentValues v = new ContentValues();
        v.put("_display_name", name);
        v.put("mime_type", mime);
        v.put("relative_path", (audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES) + "/" + FOLDER);
        v.put("is_pending", 1);
        Uri base = audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        Uri uri = getContentResolver().insert(base, v);
        if (uri == null) throw new IOException("Cannot create the file in the Gallery");
        boolean ok = false;
        try {
            InputStream in = new FileInputStream(file);
            OutputStream out = getContentResolver().openOutputStream(uri);
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.close();
            in.close();
            ContentValues done = new ContentValues();
            done.put("is_pending", 0);
            getContentResolver().update(uri, done, null, null);
            ok = true;
        } finally {
            if (!ok) getContentResolver().delete(uri, null, null);
        }
        return uri;
    }

    /** Notification channels are API 26; reflection lets this build against an older SDK jar. */
    private Notification notification(String text, boolean ongoing) {
        Notification.Builder b = new Notification.Builder(this);
        try {
            Class<?> type = Class.forName("android.app.NotificationChannel");
            Object channel = type.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL, "Downloads", 2);
            NotificationManager.class.getMethod("createNotificationChannel", type)
                    .invoke(getSystemService(NOTIFICATION_SERVICE), channel);
            Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL);
        } catch (Exception ignored) {
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                0x04000000 /* FLAG_IMMUTABLE */);
        return b.setSmallIcon(R.drawable.i_download).setContentTitle("Alnoor Downloader").setContentText(text)
                .setContentIntent(open).setOngoing(ongoing).setAutoCancel(!ongoing).build();
    }
}
