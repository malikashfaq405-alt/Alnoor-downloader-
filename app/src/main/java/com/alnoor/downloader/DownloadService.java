package com.alnoor.downloader;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service that queues the downloads and saves them to the phone. A waiting download is
 * only a line in a list: threads and notifications exist for the ones that are running. GPL-3.0.
 */
public class DownloadService extends Service {
    private static final String CHANNEL = "downloads";
    private static final LinkedList<Task> queue = new LinkedList<Task>();       // waiting, oldest first
    private static final ExecutorService NOTES = Executors.newSingleThreadExecutor();
    private static DownloadService live;        // the service that is up; main thread only
    private static boolean waking;              // asked Android to start it, not there yet
    private static boolean pumping;             // a look at the queue is already on its way
    private final ArrayList<Task> running = new ArrayList<Task>();              // main thread only
    private Task looked;                        // next in line, its video link already asked for
    private PowerManager.WakeLock lock;
    private WifiManager.WifiLock wifiLock;
    private int ticks;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** While anything runs or waits: progress in the notifications, and the list saved now and then. */
    private final Runnable tick = new Runnable() {
        public void run() {
            if (lock == null) return;
            for (Task t : running) {
                if (t.control != null && !t.control.stop) note(t);
            }
            if (++ticks % 5 == 0) Task.save(DownloadService.this);
            pump();             // a setting or the connection may have changed
            if (lock == null) return;
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, summary());
            main.postDelayed(this, 1000);
        }
    };

    static int noteId(Task t) {
        return (int) (t.id % 1000000) + 10;
    }

    /** Takes a download's notification away, when it is cancelled or removed from the list. */
    static void forget(Context c, Task t) {
        final NotificationManager manager = (NotificationManager) c.getApplicationContext()
                .getSystemService(Context.NOTIFICATION_SERVICE);
        final int id = noteId(t);
        NOTES.execute(new Runnable() {          // hundreds may go at once: not on the main thread
            public void run() {
                manager.cancel(id);
            }
        });
    }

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
        synchronized (queue) {
            queue.add(t);
        }
        Task.save(c);
        if (live != null) {
            live.pumpSoon();
        } else if (!waking) {
            try {
                c.startService(new Intent(c, DownloadService.class));
                waking = true;
            } catch (IllegalStateException e) {         // the app is in the background
                unqueue(t);
                throw e;
            }
        }
    }

    /** Takes a waiting download out of the queue; false when it is not waiting. */
    private static boolean unqueue(Task t) {
        synchronized (queue) {
            if (!queue.remove(t)) return false;
        }
        t.control = null;
        t.state = Task.PAUSED;
        t.speed = "";
        return true;
    }

    static void pause(Task t) {
        t.again = false;
        Task.Control control = t.control;
        if (control == null) return;
        t.userPaused = true;
        if (t.live) control.finish = true;      // a live recording cannot resume, so keep it
        control.stop = true;
        if (unqueue(t) && live != null) live.pumpSoon();
    }

    /** Stops a download for good and takes it off the list. */
    static void cancel(Context c, Task t) {
        t.cancelled = true;
        t.again = false;
        Task.Control control = t.control;
        if (control != null) control.stop = true;
        // A running one cleans up after itself; a waiting or idle one has nobody else to do it.
        if (unqueue(t) || control == null) delete(work(c, t));
        Task.remove(c, t);
        Task.save(c);
        forget(c, t);
        if (live != null) live.pumpSoon();
    }

    static File work(Context c, Task t) {
        return new File(c.getExternalFilesDir(null), "work/" + t.id);
    }

    static void delete(File f) {
        File[] inside = f.listFiles();
        if (inside != null) for (File child : inside) delete(child);
        f.delete();
    }

    private final Runnable look = new Runnable() {
        public void run() {
            pumping = false;
            if (live == DownloadService.this) pump();
        }
    };

    /** Looks at the queue shortly, once, however many changes ask for it. */
    private void pumpSoon() {
        if (pumping) return;
        pumping = true;
        main.post(look);
    }

    /** Starts as many waiting downloads as there is room for, and leaves when there is nothing left. */
    private void pump() {
        boolean wifiHold = Task.prefs(this).getBoolean("wifi", false) && Ui.metered(this);
        int limit = Task.prefs(this).getInt("max", 2);
        ArrayList<Task> start = new ArrayList<Task>();
        Task next = null;
        int waiting;
        synchronized (queue) {
            for (Iterator<Task> i = queue.iterator(); i.hasNext(); ) {
                Task t = i.next();
                Task.Control control = t.control;
                if (control == null || control.stop || t.cancelled) {
                    i.remove();                         // given up while it waited
                    if (t.cancelled) delete(work(this, t));
                    t.control = null;
                    t.state = Task.PAUSED;
                    t.speed = "";
                } else {
                    t.speed = wifiHold ? "Waiting for Wi-Fi" : "";
                }
            }
            while (!wifiHold && running.size() + start.size() < limit && !queue.isEmpty()) {
                start.add(queue.removeFirst());
            }
            if (!wifiHold) next = queue.peekFirst();
            waiting = queue.size();
        }
        for (Task t : start) launch(t);
        if (next != null && next != looked && !Direct.handles(next)) {
            looked = next;                              // find its video link meanwhile
            YtDl.prefetch(getApplicationContext(), next);
        }
        if (running.isEmpty() && waiting == 0) leave();
        else stayAwake();
    }

    private void stayAwake() {
        if (lock != null) return;
        lock = ((PowerManager) getSystemService(POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alnoor:download");
        lock.acquire(6 * 60 * 60 * 1000L);
        // Keeps Wi-Fi from dozing off while the screen is dark.
        wifiLock = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE))
                .createWifiLock(3 /* full, high performance */, "alnoor:download");
        wifiLock.acquire();
        main.postDelayed(tick, 1000);
    }

    private void leave() {
        main.removeCallbacks(tick);
        release(lock, wifiLock);
        lock = null;
        wifiLock = null;
        live = null;
        Task.save(this);
        stopForeground(true);
        stopSelf();
    }

    private void launch(final Task t) {
        final Task.Control control = t.control;
        if (control == null) return;
        running.add(t);
        t.state = Task.RUNNING;
        t.speed = "";
        note(t);
        new Thread() {
            @Override
            public void run() {
                Ui.stepBack();
                String message = work(t, control);
                if (t.cancelled) {
                    Engine.killHelpers(DownloadService.work(DownloadService.this, t));
                    delete(DownloadService.work(DownloadService.this, t));
                    message = null;
                } else if (message == AGAIN_LATER) {    // Wi-Fi went away: back to the front of the queue
                    main.post(new Runnable() {
                        public void run() {
                            running.remove(t);
                            synchronized (queue) {
                                queue.addFirst(t);
                            }
                            pump();
                        }
                    });
                    return;
                }
                t.speed = "";
                if (t.control == control) t.control = null;
                Task.save(DownloadService.this);
                finished(t, message);
            }
        }.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(1, summary());
        } catch (RuntimeException refused) {
            // Android does not allow it just now: the downloads stay paused until the app is opened.
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        live = this;
        waking = false;
        if (intent == null) {                       // Android started the process again after ending it
            for (Task t : Task.snapshot(this)) if (t.interrupted) start(this, t);
        } else if (intent.getAction() != null) {    // a button in a notification
            String action = intent.getAction();
            Task t = Task.find(this, intent.getLongExtra("id", 0));
            if (t == null) {
                ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                        .cancel((int) (intent.getLongExtra("id", 0) % 1000000) + 10);
            } else if (action.equals("pause")) {
                pause(t);
                if (t.control == null) note(t);
            } else if (action.equals("resume")) {
                if (t.state != Task.DONE) start(this, t);
            } else if (action.equals("cancel")) {
                cancel(this, t);
            }
        }
        pump();
        return live == this ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (live == this) live = null;
        main.removeCallbacks(tick);
        release(lock, wifiLock);
        super.onDestroy();
    }

    private static void release(PowerManager.WakeLock cpu, WifiManager.WifiLock wifi) {
        if (cpu != null && cpu.isHeld()) cpu.release();
        if (wifi != null && wifi.isHeld()) wifi.release();
    }

    private static final int ATTEMPTS = 3;

    private static final String AGAIN_LATER = new String("again later");

    /** Downloads, and tries again by itself after passing trouble. */
    private String work(Task t, Task.Control control) {
        int failures = 0;
        try {
            while (!control.stop) {
                watchWifi(t, control);
                try {
                    if (perform(t, control)) return "Saved: " + t.title;
                    if (!control.wifi || t.cancelled || t.userPaused) break;
                    control.wifi = control.stop = false;
                    if (t.userPaused) break;            // paused by hand in the same moment
                    t.state = Task.QUEUED;
                    return AGAIN_LATER;
                } catch (Exception e) {
                    if (control.stop) break;
                    String why = e.getMessage() == null ? "Download failed" : e.getMessage();
                    if (!passing(why) || (Ui.online(this) && ++failures >= ATTEMPTS)) {
                        t.state = Task.FAILED;
                        t.error = why;
                        if (why.contains("not a bot")) holdYouTube();
                        return "Failed: " + t.title;
                    }
                    long until = System.currentTimeMillis() + 2000L * failures + 1000;
                    while (!control.stop && (System.currentTimeMillis() < until || !Ui.online(this))) {
                        t.speed = Ui.online(this) ? "Retrying (" + failures + " of " + (ATTEMPTS - 1) + ")..."
                                : "Waiting for network...";
                        Thread.sleep(300);
                    }
                }
            }
            t.state = Task.PAUSED;
        } catch (InterruptedException e) {
            t.state = Task.PAUSED;
        }
        return null;
    }

    /**
     * YouTube is refusing requests for now: asking for the rest of a playlist one after another would
     * only fail them all and keep the block up, so they wait, paused, until the user resumes them.
     */
    private static void holdYouTube() {
        synchronized (queue) {
            for (Task t : queue) {
                Task.Control control = t.control;
                if (control != null && (t.url.contains("youtube.com/") || t.url.contains("youtu.be/"))) {
                    t.userPaused = true;
                    control.stop = true;            // the next look at the queue takes it out
                }
            }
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

    private void finished(final Task t, final String message) {
        main.post(new Runnable() {
            public void run() {
                running.remove(t);
                if (t.cancelled || Task.find(DownloadService.this, t.id) == null) forget(DownloadService.this, t);
                else if (t.control == null) note(t);        // completed, failed or paused
                if (t.again && !t.cancelled && t.state != Task.DONE) {
                    try {
                        start(DownloadService.this, t);
                    } catch (IllegalStateException e) {
                        note(t);                // app is in the background: stays paused
                    }
                }
                if (live == DownloadService.this) pump();
            }
        });
    }

    private boolean perform(Task t, Task.Control control) throws Exception {
        if (!Safety.webAddress(t.url)) throw new IOException("Unsupported URL");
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
        if (!Safety.mediaExtension(extension) || !Safety.looksLikeMedia(output)) {
            delete(work);
            throw new IOException("Unsupported file: not a video or audio file");
        }
        if (dot > 0) t.title = Safety.fileName(YtDl.titleOf(name));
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
        if (extension.equals(".3gp")) return "video/3gpp";
        return "video/mp4";
    }

    private static final Object GALLERY = new Object();

    /**
     * Copies the file into the gallery; null when cancelled meanwhile. One at a time: two unfinished
     * entries with the same name can end up as one in Android's media index, and a download is lost.
     */
    private Uri publish(Task t, File file, String name, String mime) throws IOException {
        synchronized (GALLERY) {
            return t.cancelled ? null : copy(t, file, name, mime);
        }
    }

    private Uri copy(Task t, File file, String name, String mime) throws IOException {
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
        Uri uri = create(base, v, name);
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

    /**
     * Android 10 refuses a name its media index still lists, even after the file itself is gone,
     * so try numbered names and finally one that cannot have been used.
     */
    private Uri create(Uri base, ContentValues v, String name) throws IOException {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        RuntimeException refused = null;
        for (int i = 0; i <= 6; i++) {
            if (i > 0) v.put("_display_name", stem + " (" + (i < 6 ? i : System.currentTimeMillis()) + ")" + extension);
            try {
                Uri uri = getContentResolver().insert(base, v);
                if (uri != null) return uri;
            } catch (RuntimeException e) {
                refused = e;
            }
        }
        throw new IOException("Cannot create the file on this phone", refused);
    }

    /** Notification channels are API 26; reflection also lets this build against an older SDK jar. */
    private Notification.Builder builder(boolean result) {
        Notification.Builder b = new Notification.Builder(this);
        String id = result ? "results" : "downloads";
        try {
            Class<?> type = Class.forName("android.app.NotificationChannel");
            Object channel = type.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(id, result ? "Finished and failed downloads" : "Downloads in progress",
                            result ? 3 : 2);
            NotificationManager.class.getMethod("createNotificationChannel", type)
                    .invoke(getSystemService(NOTIFICATION_SERVICE), channel);
            Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, id);
        } catch (Exception ignored) {
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return b.setSmallIcon(R.drawable.i_download).setContentIntent(open);
    }

    private Notification summary() {
        int waiting;
        synchronized (queue) {
            waiting = queue.size();
        }
        String text = waiting == 0 ? "Downloading..."
                : running.size() + " downloading \u2022 " + waiting + " waiting";
        return builder(false).setContentTitle("Alnoor Downloader").setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private void button(Notification.Builder b, Task t, String label, String action, int slot) {
        Intent intent = new Intent(this, DownloadService.class).setAction(action).putExtra("id", t.id);
        PendingIntent press = PendingIntent.getService(this, noteId(t) * 4 + slot, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        b.addAction(new Notification.Action.Builder(0, label, press).build());
    }

    /** One notification per download, showing where it stands. */
    private void note(Task t) {
        boolean going = t.control != null && !t.control.stop;
        boolean over = !going && (t.state == Task.DONE || t.state == Task.FAILED);
        Notification.Builder b = builder(over).setContentTitle(t.title).setOnlyAlertOnce(true)
                .setOngoing(going).setAutoCancel(over);
        if (!going && t.state == Task.DONE) {
            b.setContentText("Download complete \u2022 " + Ui.size(t.size));
        } else if (!going && t.state == Task.FAILED) {
            b.setContentText("Download failed. " + Cards.friendly(t.error));
            button(b, t, "Retry", "resume", 0);
        } else if (!going) {
            b.setContentText("Paused \u2022 " + t.percent + "%").setProgress(100, t.percent, false);
            button(b, t, "Resume", "resume", 0);
            button(b, t, "Cancel", "cancel", 1);
        } else {
            boolean saving = t.state == Task.SAVING;
            String text = saving ? "Saving..." : t.state == Task.QUEUED
                    ? (t.speed.length() > 0 ? t.speed : "Waiting in queue")
                    : (t.live ? "Live" : t.percent + "%") + (t.speed.length() > 0 ? " \u2022 " + t.speed : "");
            b.setContentText(text).setProgress(100, t.percent, saving || t.live);
            if (!saving) {
                button(b, t, t.live ? "Stop & Save" : "Pause", "pause", 0);
                button(b, t, "Cancel", "cancel", 1);
            }
        }
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(noteId(t), b.build());
    }
}
