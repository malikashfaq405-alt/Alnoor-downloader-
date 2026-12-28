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
        t.control = new Task.Control();
        t.state = Task.QUEUED;
        t.error = "";
        t.speed = "";
        t.cancelled = false;
        synchronized (line) {
            line.add(t.control);                // on the main thread, so the order is kept
        }
        Task.save(c);
        c.startService(new Intent(c, DownloadService.class).putExtra("id", t.id));
    }

    static void pause(Task t) {
        t.again = false;
        Task.Control control = t.control;
        if (control != null) control.stop = true;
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
        synchronized (line) {
            while (true) {
                boolean wifiHold = Task.prefs(this).getBoolean("wifi", false) && Ui.metered(this);
                int limit = Task.prefs(this).getInt("max", 2);
                if (control.stop || (!wifiHold && busy < limit && line.get(0) == control)) break;
                t.speed = wifiHold ? "Waiting for Wi-Fi" : "";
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
                String message = null;
                boolean turn = false;
                try {
                    turn = waitTurn(t, control);
                    if (turn && perform(t, control)) message = "Saved: " + t.title;
                    else t.state = Task.PAUSED;
                } catch (Exception e) {
                    t.state = Task.FAILED;
                    t.error = e.getMessage() == null ? "Download failed" : e.getMessage();
                    message = "Failed: " + t.title;
                } finally {
                    if (turn) {
                        synchronized (line) {
                            busy--;
                            line.notifyAll();
                        }
                    }
                }
                if (t.cancelled) {
                    delete(work(DownloadService.this, t));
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
        File output = YtDl.download(this, t, control, work);
        if (output == null || t.cancelled) return false;
        t.state = Task.SAVING;
        String name = output.getName();
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 ? name.substring(dot).toLowerCase(Locale.US) : ".mp4";
        if (dot > 0) t.title = name.substring(0, dot);
        String mime = extension.equals(".mp3") ? "audio/mpeg" : extension.equals(".m4a") ? "audio/mp4"
                : extension.equals(".webm") ? "video/webm" : extension.equals(".mkv") ? "video/x-matroska"
                : "video/mp4";
        t.size = output.length();
        t.uri = publish(output, t.title + extension, mime).toString();
        t.mime = mime;
        t.percent = 100;
        t.state = Task.DONE;
        delete(work);
        return true;
    }

    private Uri publish(File file, String name, String mime) throws IOException {
        boolean audio = mime.startsWith("audio/");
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
