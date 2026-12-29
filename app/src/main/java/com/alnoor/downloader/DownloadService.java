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
import android.os.StatFs;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Locale;

/** Foreground service that queues the downloads and saves them to the phone. GPL-3.0. */
public class DownloadService extends Service {
    private static final String CHANNEL = "downloads";
    private static final ArrayList<Task.Control> line = new ArrayList<Task.Control>();
    private static int busy;
    private int active;
    private PowerManager.WakeLock lock;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    static void start(Context c, Task t) {
        if (t.control != null) {                // still running or still stopping
            if (t.control.stop) t.again = true;
            return;
        }
        t.again = false;
        t.userPaused = false;
        t.interrupted = false;
        t.control = new Task.Control();
        t.state = Task.QUEUED;
        t.error = "";
        t.speed = "";
        t.cancelled = false;
        synchronized (line) {
            line.add(t.control);                // on the main thread, so the order is kept
            line.notifyAll();
        }
        Task.save(c);
        c.startService(new Intent(c, DownloadService.class).putExtra("id", t.id));
    }

    static void pause(Task t) {
        t.again = false;
        Task.Control control = t.control;
        if (control == null) return;
        t.userPaused = true;
        if (t.live) control.finish = true;      // a live recording cannot resume, so keep it
        control.stop = true;
        synchronized (line) {
            line.notifyAll();
        }
    }

    static File work(Context c, Task t) {
        return new File(c.getExternalFilesDir(null), "work/" + t.id);
    }

    static void delete(File f) {
        File[] inside = f.listFiles();
        if (inside != null) for (File child : inside) delete(child);
        f.delete();
    }

    private boolean waitTurn(Task t, Task.Control control) throws InterruptedException {
        boolean looked = false;
        synchronized (line) {
            while (true) {
                boolean wifiHold = Task.prefs(this).getBoolean("wifi", false) && Ui.metered(this);
                int limit = Task.prefs(this).getInt("max", 2);
                if (control.stop || (!wifiHold && busy < limit && line.get(0) == control)) break;
                t.speed = wifiHold ? "Waiting for Wi-Fi" : "";
                if (!looked && !wifiHold && line.get(0) == control && !Direct.handles(t)) {
                    looked = true;              // next in line: find its video link meanwhile
                    YtDl.prefetch(getApplicationContext(), t);
                }
                line.wait(500);
            }
            line.remove(control);
            line.notifyAll();
            if (control.stop) return false;
            busy++;
        }
        t.speed = "";
        t.state = Task.RUNNING;
        return true;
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
        final Task.Control control = t.control;
        new Thread() {
            @Override
            public void run() {
                String message = work(t, control);
                if (t.cancelled) {
                    Engine.killHelpers(DownloadService.work(DownloadService.this, t));
                    delete(DownloadService.work(DownloadService.this, t));
                    message = null;
                }
                t.speed = "";
                if (t.control == control) t.control = null;
                Task.save(DownloadService.this);
                finished(t, message, (int) (t.id % 100000) + 10);
            }
        }.start();
        return START_NOT_STICKY;
    }

    private static final int ATTEMPTS = 3;

    /** Waits for a slot, downloads, and tries again by itself after passing trouble. */
    private String work(Task t, Task.Control control) {
        int failures = 0;
        boolean turn = false;
        try {
            while (true) {
                if (!turn) turn = waitTurn(t, control);
                if (!turn) break;
                watchWifi(t, control);
                try {
                    if (perform(t, control)) return "Saved: " + t.title;
                    if (!control.wifi || t.cancelled || t.userPaused) break;
                    // Wi-Fi went away: give the slot back and wait for it.
                    release();
                    turn = false;
                    control.wifi = control.stop = false;
                    if (t.userPaused) break;            // paused by hand in the same moment
                    t.state = Task.QUEUED;
                    synchronized (line) {
                        line.add(0, control);
                    }
                } catch (Exception e) {
                    if (control.stop) break;
                    String why = e.getMessage() == null ? "Download failed" : e.getMessage();
                    if (!passing(why) || (Ui.online(this) && ++failures >= ATTEMPTS)) {
                        t.state = Task.FAILED;
                        t.error = why;
                        return "Failed: " + t.title;
                    }
                    long until = System.currentTimeMillis() + 2000L * failures + 1000;
                    while (!control.stop && (System.currentTimeMillis() < until || !Ui.online(this))) {
                        t.speed = Ui.online(this) ? "Retrying (" + failures + " of " + (ATTEMPTS - 1) + ")..."
                                : "Waiting for network...";
                        Thread.sleep(300);
                    }
                    if (control.stop) break;
                }
            }
            t.state = Task.PAUSED;
        } catch (InterruptedException e) {
            t.state = Task.PAUSED;
        } finally {
            if (turn) release();
        }
        return null;
    }

    private void release() {
        synchronized (line) {
            busy--;
            line.notifyAll();
        }
    }

    /** Network trouble is worth another try; a refused or unsupported address is not. */
    static boolean passing(String why) {
        String w = why.toLowerCase(Locale.US);
        if (w.contains("storage") || w.contains("no space") || w.matches(".*http( error)? 4(0\\d|1\\d).*")
                || w.contains("unsupported url") || w.contains("drm") || w.contains("private")) return false;
        return w.contains("timed out") || w.contains("timeout") || w.contains("connection") || w.contains("network")
                || w.contains("incomplete") || w.contains("resolve") || w.contains("reset")
                || w.matches(".*http( error)? 5\\d\\d.*") || w.contains("unreachable") || w.contains("fragment")
                || w.contains("unable to download") || w.contains("eof");
    }

    /** "Wi-Fi Only" also has to hold while a download is already running. */
    private void watchWifi(final Task t, final Task.Control control) {
        new Thread() {
            @Override
            public void run() {
                try {
                    while (!control.stop && t.control == control) {
                        if (Task.prefs(DownloadService.this).getBoolean("wifi", false)
                                && Ui.online(DownloadService.this) && Ui.metered(DownloadService.this)) {
                            if (t.live) control.finish = true;      // keep what was recorded
                            else control.wifi = true;
                            control.stop = true;
                        }
                        Thread.sleep(1000);
                    }
                } catch (InterruptedException ignored) {
                }
            }
        }.start();
    }

    private void finished(final Task t, final String message, final int noteId) {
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
                if (t.again && !t.cancelled && t.state != Task.DONE) {
                    try {
                        start(DownloadService.this, t);
                    } catch (IllegalStateException e) {
                        t.control = null;       // app is in the background: stays paused
                        t.state = Task.PAUSED;
                    }
                }
            }
        });
    }

    private boolean perform(Task t, Task.Control control) throws Exception {
        File work = work(this, t);
        work.mkdirs();
        File output = null;
        boolean direct = Direct.handles(t);
        if (direct) {
            try {
                output = Direct.download(this, t, control, work);
            } catch (Direct.NotAFile e) {
                direct = false;                 // it is a web page or a stream: let yt-dlp read it
            }
        }
        if (!direct) output = YtDl.download(this, t, control, work);
        if (output == null || t.cancelled) return false;
        if (output.length() == 0) throw new IOException("The downloaded file is empty");
        t.state = Task.SAVING;
        t.speed = "";
        String name = output.getName();
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 ? name.substring(dot).toLowerCase(Locale.US) : ".mp4";
        if (dot > 0) t.title = name.substring(0, dot).replaceAll("\\.live$", "");
        String mime = mime(extension);
        t.size = output.length();
        Uri uri = publish(t, output, t.title + extension, mime);
        if (uri == null) return false;
        t.uri = uri.toString();
        t.mime = mime;
        t.percent = 100;
        t.state = Task.DONE;
        delete(work);
        return true;
    }

    static String mime(String extension) {
        if (extension.equals(".mp3")) return "audio/mpeg";
        if (extension.equals(".m4a")) return "audio/mp4";
        if (extension.equals(".opus") || extension.equals(".ogg")) return "audio/ogg";
        if (extension.equals(".aac")) return "audio/aac";
        if (extension.equals(".wav")) return "audio/x-wav";
        if (extension.equals(".webm")) return "video/webm";
        if (extension.equals(".mkv")) return "video/x-matroska";
        if (extension.equals(".mov")) return "video/quicktime";
        if (extension.equals(".ts")) return "video/mp2t";
        if (extension.equals(".flv")) return "video/x-flv";
        return "video/mp4";
    }

    /** Copies the file into the gallery; null when cancelled meanwhile. */
    private Uri publish(Task t, File file, String name, String mime) throws IOException {
        boolean audio = mime.startsWith("audio/");
        if (new StatFs(file.getParent()).getAvailableBytes() < file.length() + 5 * 1024 * 1024) {
            throw new IOException("Not enough storage space to save the file");
        }
        ContentValues v = new ContentValues();
        v.put("_display_name", name);
        v.put("mime_type", mime);
        v.put("relative_path", (audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES)
                + "/" + Task.folder(this));
        v.put("is_pending", 1);
        Uri base = audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        Uri uri = getContentResolver().insert(base, v);
        if (uri == null) throw new IOException("Cannot create the file on this phone");
        boolean ok = false;
        try {
            InputStream in = new FileInputStream(file);
            try {
                OutputStream out = getContentResolver().openOutputStream(uri);
                try {
                    byte[] b = new byte[65536];
                    int n;
                    while (!t.cancelled && (n = in.read(b)) > 0) out.write(b, 0, n);
                } finally {
                    out.close();
                }
            } finally {
                in.close();
            }
            if (t.cancelled) return null;
            ContentValues done = new ContentValues();
            done.put("is_pending", 0);
            getContentResolver().update(uri, done, null, null);
            ok = true;
        } finally {
            if (!ok) getContentResolver().delete(uri, null, null);
        }
        return uri;
    }

    /** Notification channels are API 26; reflection also lets this build against an older SDK jar. */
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
