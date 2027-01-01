package com.alnoor.downloader;

import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import java.io.InputStream;
import java.net.URL;
import java.security.MessageDigest;

/** Timing cases (also run on the old version) and reliability cases. */
final class Cases {
    static void run(final Harness h, String name, Bundle args) throws Exception {
        String s = Harness.SERVER;
        String run = args.getString("run", "a");
        if (name.startsWith("theme")) {
            UiCases.theme(h, name, run);
        } else if (name.equals("keeps")) {
            UiCases.keeps(h, run);
        } else if (name.equals("botstop")) {
            BotStop.run(h);
        } else if (name.equals("bulk")) {
            Bulk.run(h);
        } else if (name.equals("speed")) {
            Speed.run(h);
        } else if (name.equals("ui")) {
            UiCases.run(h);
        } else if (name.equals("warm")) {
            // First start: unpack the engine, let it update itself, then one download to fill its caches.
            SystemClock.sleep(90000);
            String link = s + "/file/hls/master.m3u8?warm=" + run;
            h.press(link, true, null, null);
            h.check(h.await(link, 240).state == Task.DONE, "warm-up download failed");
        } else if (name.startsWith("time_")) {
            boolean late = name.endsWith("late");
            // "time_v..." presses a video quality; without it the menu's default (MP3) is downloaded.
            String choose = !name.startsWith("time_v") ? null
                    : late && name.contains("direct") ? "Original quality" : "720p";
            String link = s + (name.contains("hls") ? "/file/hls/master.m3u8" : "/file/big.mp4") + "?c=" + name + run;
            h.press(link, late, name + run, choose);
            h.saved(h.await(link, 240), name + ".bin");
        } else if (name.equals("range") || name.equals("norange") || name.equals("drop")) {
            String link = s + (name.equals("norange") ? "/norange/" : name.equals("drop") ? "/drop/" : "/file/")
                    + "big.mp4?c=" + name + run;
            h.press(link, false, null, "720p");
            same(h, h.await(link, 240), name);
        } else if (name.equals("pause")) {
            String link = s + "/slow/big.mp4?c=pause" + run;
            h.press(link, false, null, "720p");
            final Task t = part(h, link, 15);
            h.main(new Runnable() {
                public void run() {
                    DownloadService.pause(t);
                }
            });
            SystemClock.sleep(4000);
            h.check(t.state == Task.PAUSED, "not paused, state " + t.state);
            int at = t.percent;
            SystemClock.sleep(3000);
            h.check(t.percent == at, "still downloading while paused");
            h.report("pausedAt", at);
            resume(h, t);
            same(h, h.await(link, 240), name);
        } else if (name.equals("cancel")) {
            String link = s + "/slow/big.mp4?c=cancel" + run;
            h.press(link, false, null, "720p");
            final Task t = part(h, link, 10);
            h.main(new Runnable() {
                public void run() {                 // what the Cancel button does
                    t.cancelled = true;
                    if (t.control != null) t.control.stop = true;
                    Task.remove(h.getTargetContext(), t);
                }
            });
            SystemClock.sleep(5000);
            h.check(h.task(link) == null, "task still listed");
            h.check(!DownloadService.work(h.getTargetContext(), t).exists(), "partial files were left behind");
            h.check(t.uri.length() == 0, "a file was saved although cancelled");
        } else if (name.equals("duplicate")) {
            String link = s + "/slow/big.mp4?c=duplicate" + run;
            h.press(link, false, null, "720p");
            part(h, link, 5);
            h.press(link, false, null, "720p");
            SystemClock.sleep(2000);
            int count = 0;
            for (Task t : Task.snapshot(h.getTargetContext())) if (t.url.equals(link)) count++;
            h.check(count == 1, count + " copies in the list");
            same(h, h.await(link, 240), name);
        } else if (name.startsWith("quality")) {
            String height = name.substring(7);
            String link = s + "/file/hls/master.m3u8?c=" + name + run;
            h.press(link, true, null, height + "p");
            Task t = h.await(link, 240);
            h.saved(t, name + ".bin");
            int got = video(h, t, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            h.check(String.valueOf(got).equals(height), "asked for " + height + ", got " + got);
            h.check(video(h, t, MediaMetadataRetriever.METADATA_KEY_DURATION) > 28000, "video is too short");
        } else if (name.equals("hlspause") || name.equals("hlsdrop")) {
            boolean pause = name.equals("hlspause");
            String link = s + (pause ? "/slow/" : "/drop/") + "hls/master.m3u8?c=" + name + run;
            h.press(link, false, null, "720p");
            if (pause) {
                final Task t = part(h, link, 20);
                h.main(new Runnable() {
                    public void run() {
                        DownloadService.pause(t);
                    }
                });
                SystemClock.sleep(4000);
                h.check(t.state == Task.PAUSED, "not paused, state " + t.state);
                h.report("pausedAt", t.percent);
                resume(h, t);
            }
            Task t = h.await(link, 240);
            h.saved(t, name + ".bin");
            int length = video(h, t, MediaMetadataRetriever.METADATA_KEY_DURATION);
            h.report("lengthMs", length);
            h.check(length > 29000 && length < 31500, "wrong length");
            h.check(t.size > 8500000, "pieces are missing: " + t.size);
        } else if (name.startsWith("mp3") || name.equals("merge")) {
            // "mp3": the menu's first choice. "merge": video and audio come separately, as on YouTube.
            boolean audio = name.startsWith("mp3");
            String link = s + (name.equals("merge") ? "/file/dash/index.mpd"
                    : name.equals("mp3hls") ? "/file/hls/master.m3u8" : "/file/big.mp4") + "?c=" + name + run;
            h.press(link, name.equals("merge"), null, audio ? "320kbps" : "720p");
            Task t = h.await(link, 240);
            h.saved(t, name + ".bin");
            h.check(t.mime.equals(audio ? "audio/mpeg" : "video/mp4"), "wrong type " + t.mime);
            h.check(video(h, t, MediaMetadataRetriever.METADATA_KEY_DURATION) > 28000, "too short");
            if (!audio) {
                MediaMetadataRetriever m = new MediaMetadataRetriever();
                m.setDataSource(h.getTargetContext(), Uri.parse(t.uri));
                h.check("yes".equals(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                        && "yes".equals(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)),
                        "sound or picture is missing");
                m.release();
            }
        } else if (name.equals("live")) {
            String link = s + "/live/index" + run + ".m3u8";
            h.press(link, false, null, "720p");
            long end = SystemClock.uptimeMillis() + 90000;
            Task t = null;
            while (t == null || !t.live || t.amount.length() == 0) {
                h.check(SystemClock.uptimeMillis() < end, "live recording did not start: "
                        + (t == null ? "no task" : t.state + " " + t.speed + " " + t.error));
                SystemClock.sleep(200);
                t = h.task(link);
            }
            SystemClock.sleep(14000);
            h.report("status", t.speed + " / " + t.amount);
            final Task live = t;
            h.main(new Runnable() {
                public void run() {                 // "Stop & Save"
                    DownloadService.pause(live);
                }
            });
            t = h.await(link, 120);
            h.saved(t, name + ".bin");
            int length = video(h, t, MediaMetadataRetriever.METADATA_KEY_DURATION);
            h.report("recordedMs", length);
            h.check(length > 6000, "recording too short");
            h.check(!t.title.matches(".*( \\d{4}-\\d\\d-\\d\\d \\d\\d_\\d\\d){2}"), "date twice in title");
        } else if (name.equals("missing")) {
            String link = s + "/file/nothing.mp4?c=" + run;
            h.press(link, false, null, "720p");
            Task t = h.await(link, 90);
            h.report("error", t.error);
            h.check(t.state == Task.FAILED, "did not fail");
        } else if (name.equals("offline")) {
            String link = s + "/slow/big.mp4?c=offline" + run;
            h.press(link, false, null, "720p");
            Task t = part(h, link, 10);
            shell(h, "svc wifi disable");
            shell(h, "svc data disable");
            SystemClock.sleep(12000);
            h.report("whileOffline", t.state + " " + t.percent + "% " + t.speed + " " + t.error);
            shell(h, "svc wifi enable");
            shell(h, "svc data enable");
            same(h, h.await(link, 240), name);
        } else if (name.equals("restart1")) {
            // The process is killed when this case ends, in the middle of the download.
            String link = s + "/slow/big.mp4?c=restart";
            h.press(link, false, null, "720p");
            h.report("closedAt", part(h, link, 20).percent);
            SystemClock.sleep(1500);
        } else if (name.equals("restart2")) {
            String link = s + "/slow/big.mp4?c=restart";
            same(h, h.await(link, 240), name);      // nothing is pressed: it has to resume by itself
        } else if (name.startsWith("public")) {
            String link = name.equals("public_mp4") ? "https://download.samplelib.com/mp4/sample-10s.mp4"
                    : name.equals("public_hls") ? "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
                    : "https://www.youtube.com/watch?v=jNQXAC9IVRw";
            h.press(link, false, null, "360p");
            Task t = h.await(link, 420);
            h.saved(t, name + ".bin");
            h.report("startedMs", t.startMs);
        } else if (name.equals("multi")) {
            // Six downloads at once with a limit of three: never more than three at work, all arrive whole.
            Task.prefs(h.getTargetContext()).edit().putInt("max", 3).commit();
            String[] links = new String[6];
            for (int i = 0; i < 6; i++) {
                links[i] = s + "/crawl/big.mp4?c=multi" + i + run;
                h.press(links[i], false, null, "720p");
            }
            int most = 0, done = 0;
            long began = SystemClock.uptimeMillis();
            while (done < 6) {
                h.check(SystemClock.uptimeMillis() - began < 420000, "not all finished: " + done);
                int busy = 0;
                done = 0;
                for (String link : links) {
                    Task t = h.task(link);
                    if (t == null) continue;
                    h.check(t.state != Task.FAILED, "failed: " + t.error);
                    if (t.state == Task.RUNNING) busy++;
                    if (t.state == Task.DONE) done++;
                }
                most = Math.max(most, busy);
                SystemClock.sleep(200);
            }
            Task.prefs(h.getTargetContext()).edit().putInt("max", 2).commit();
            h.report("most_at_once", most);
            h.check(most == 3, "limit 3, saw " + most);
            String want = serverSum("big.mp4");
            java.util.Set<String> places = new java.util.HashSet<String>();
            for (String link : links) places.add(h.task(link).uri);
            h.report("separate_files", places.size());
            h.check(places.size() == 6, "two downloads share a file: " + places.size());
            for (String link : links) h.check(digest(h, h.task(link).uri).equals(want), "damaged " + link);
        } else if (name.equals("samename")) {
            // Small files with one name that finish together: each must stay a file of its own.
            Task.prefs(h.getTargetContext()).edit().putInt("max", 5).commit();
            for (int round = 0; round < 4; round++) {
                String[] links = new String[5];
                for (int i = 0; i < 5; i++) links[i] = s + "/file/big.mp4?c=same" + round + "_" + i + run;
                final String[] all = links;
                for (String link : all) h.press(link, false, null, "720p");
                java.util.Set<String> places = new java.util.HashSet<String>();
                for (String link : all) {
                    Task t = h.await(link, 300);
                    h.check(t.state == Task.DONE, "failed: " + t.error);
                    places.add(t.uri);
                }
                h.check(places.size() == 5, "round " + round + ": only " + places.size() + " separate files");
                String want = serverSum("big.mp4");
                for (String link : all) h.check(digest(h, h.task(link).uri).equals(want), "damaged " + link);
            }
            Task.prefs(h.getTargetContext()).edit().putInt("max", 2).commit();
        } else if (name.equals("retry")) {
            // The server answers "busy" twice; nothing is pressed again.
            String link = s + "/flaky/big.mp4?c=retry" + run;
            h.press(link, false, null, "720p");
            Task t = h.await(link, 240);
            h.check(t.state == Task.DONE, "did not recover by itself: " + t.error);
            h.check(digest(h, t.uri).equals(serverSum("big.mp4")), "damaged");
        } else if (name.equals("large")) {
            String link = s + "/file/large.mp4?c=" + run;
            h.press(link, false, null, "720p");
            long began = SystemClock.uptimeMillis();
            Task t = h.await(link, 900);
            long took = SystemClock.uptimeMillis() - began;
            h.check(t.state == Task.DONE, "download failed: " + t.error);
            h.report("bytes", t.size);
            h.report("seconds", took / 1000.0);
            h.report("MBperSecondIncludingSave", t.size / 1000.0 / took);
            h.check(t.size > 400000000L, "too small: " + t.size);
            h.check(digest(h, t.uri).equals(serverSum("large.mp4")), "damaged");
            h.getTargetContext().getContentResolver().delete(Uri.parse(t.uri), null, null);
        } else if (name.equals("files")) {
            UiCases.files(h);
        } else if (name.equals("safety")) {
            h.check(Safety.webAddress("https://example.com/a.mp4"), "https refused");
            for (String bad : new String[]{"file:///sdcard/a.mp4", "content://x/y", "javascript:alert(1)",
                    "intent://x", "http://", "https://a b.com/x", "ftp://example.com/a"}) {
                h.check(!Safety.webAddress(bad), "accepted " + bad);
            }
            h.check(!Safety.redirectAllowed("https://93.184.216.34/a", "http://192.168.1.1/admin"), "into the network");
            h.check(!Safety.redirectAllowed("https://93.184.216.34/a", "http://127.0.0.1/"), "to the phone");
            h.check(!Safety.redirectAllowed("https://93.184.216.34/a", "file:///etc/hosts"), "to a file");
            h.check(Safety.redirectAllowed("https://93.184.216.34/a", "https://8.8.8.8/b"), "normal redirect");
            h.check(Safety.redirectAllowed("http://10.0.2.2/a", "http://10.0.2.2/b"), "same host");
            h.check(!Safety.fileName("../../etc/passwd").contains("/"), "folders in a name");
            h.check(!Safety.fileName("..hidden").startsWith("."), "leading dot");
            h.check(!Safety.mediaExtension(".apk") && !Safety.mediaExtension(".html")
                    && Safety.mediaExtension(".mp4"), "extensions");
            String sealed = Safety.seal("token=s3cret");
            h.check(sealed.startsWith("enc1:") && !sealed.contains("s3cret"), "not encrypted: " + sealed);
            h.check(Safety.open(sealed).equals("token=s3cret"), "cannot be read back");
            h.check(Safety.open("old=plain").equals("old=plain"), "older saved cookie lost");
        } else if (name.equals("cookie") || name.equals("cookiehls")) {
            final String link = s + "/cookie/" + (name.equals("cookie") ? "big.mp4" : "hls/master.m3u8") + "?c=" + run;
            final Browser.Page page = new Browser.Page();
            page.cookie = "token=s3cret; theme=1";
            h.opener = new Runnable() {
                public void run() {                 // as the built-in browser does it
                    h.activity.download(link, "video", "", page);
                }
            };
            h.press(link, false, null, "720p");
            SystemClock.sleep(1000);           // the list is written shortly after a change
            String stored = Task.prefs(h.getTargetContext()).getString("tasks", "");
            h.check(!stored.contains("s3cret"), "cookie saved in the clear");
            h.saved(h.await(link, 240), name + ".bin");
            SystemClock.sleep(1000);
            stored = Task.prefs(h.getTargetContext()).getString("tasks", "");
            h.check(!stored.contains("s3cret"), "cookie saved in the clear after finishing");
            h.check(!new java.io.File(DownloadService.work(h.getTargetContext(), h.task(link)), "cookies.txt")
                    .exists(), "cookie file left behind");
        } else if (name.equals("badtype")) {
            String link = s + "/file/fake.mp4?c=" + run;
            h.press(link, false, null, "720p");
            Task t = h.await(link, 120);
            h.check(t.state == Task.FAILED, "a web page was saved as a video");
            h.check(t.uri.length() == 0, "it reached the gallery");
            h.report("why", t.error);
        } else if (name.equals("notify")) {
            final String link = s + "/crawl/big.mp4?c=notify" + run;
            h.press(link, false, null, "720p");
            final Task t = part(h, link, 5);
            SystemClock.sleep(2500);
            android.app.Notification n = note(h, t);
            h.check(n != null, "no notification while downloading");
            h.report("progress_text", n.extras.getCharSequence("android.text"));
            h.check(n.extras.getInt("android.progressMax") == 100 && n.extras.getInt("android.progress") > 0,
                    "no progress bar");
            press(n, "Pause");
            waitFor(h, t, Task.PAUSED, 15);
            SystemClock.sleep(1500);
            n = note(h, t);
            h.check(n != null, "no notification while paused");
            h.report("paused_text", n.extras.getCharSequence("android.text"));
            press(n, "Resume");
            waitFor(h, t, Task.RUNNING, 30);
            h.check(h.await(link, 240).state == Task.DONE, "did not finish after resuming");
            SystemClock.sleep(1500);
            n = note(h, t);
            h.check(n != null && String.valueOf(n.extras.getCharSequence("android.text")).startsWith("Download complete"),
                    "no completion notification");
            String broken = s + "/file/nothing.mp4?c=notify" + run;
            h.press(broken, false, null, "720p");
            Task f = h.await(broken, 120);
            SystemClock.sleep(1500);
            n = note(h, f);
            h.check(n != null && String.valueOf(n.extras.getCharSequence("android.text")).startsWith("Download failed"),
                    "no error notification");
            String dropped = s + "/crawl/big.mp4?c=notifycancel" + run;
            h.press(dropped, false, null, "720p");
            Task g = part(h, dropped, 3);
            SystemClock.sleep(1500);
            press(note(h, g), "Cancel");
            SystemClock.sleep(3000);
            h.check(h.task(dropped) == null, "Cancel did not remove it");
            h.check(note(h, g) == null, "cancelled notification stayed");
        } else {
            throw new AssertionError("unknown case " + name);
        }
    }

    private static String serverSum(String file) throws Exception {
        InputStream in = new URL(Harness.SERVER + "/__sha?f=" + file).openStream();
        byte[] b = new byte[64];
        int at = 0, n;
        while (at < 64 && (n = in.read(b, at, 64 - at)) > 0) at += n;
        in.close();
        return new String(b, 0, at, "US-ASCII");
    }

    /** SHA-256 of a saved file, without keeping a second copy. */
    private static String digest(Harness h, String uri) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        InputStream in = h.getTargetContext().getContentResolver().openInputStream(Uri.parse(uri));
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) > 0) d.update(b, 0, n);
        in.close();
        StringBuilder hex = new StringBuilder();
        for (byte x : d.digest()) hex.append(String.format("%02x", x));
        return hex.toString();
    }

    /** Waits until at least this much has arrived. */
    private static Task part(Harness h, String link, int percent) {
        long end = SystemClock.uptimeMillis() + 90000;
        while (true) {
            Task t = h.task(link);
            if (t != null && t.percent >= percent) {
                h.check(t.percent < 90, "too fast to interrupt: " + t.percent + "%");
                return t;
            }
            h.check(SystemClock.uptimeMillis() < end, "no progress: "
                    + (t == null ? "no task" : t.state + " " + t.speed + " " + t.error));
            SystemClock.sleep(100);
        }
    }

    private static void resume(final Harness h, final Task t) {
        h.main(new Runnable() {
            public void run() {
                DownloadService.start(h.activity, t);
            }
        });
    }

    /** The saved file must be byte for byte what the server has. */
    private static void same(Harness h, Task t, String name) throws Exception {
        String got = h.saved(t, name + ".bin");
        InputStream in = new URL(Harness.SERVER + "/file/big.mp4").openStream();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) > 0) digest.update(b, 0, n);
        in.close();
        StringBuilder hex = new StringBuilder();
        for (byte x : digest.digest()) hex.append(String.format("%02x", x));
        h.check(got.contentEquals(hex), "saved file differs from the original");
    }

    private static int video(Harness h, Task t, int key) throws Exception {
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        m.setDataSource(h.getTargetContext(), Uri.parse(t.uri));
        String value = m.extractMetadata(key);
        m.release();
        return Integer.parseInt(value);
    }

    private static void shell(Harness h, String command) throws Exception {
        InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(
                h.getUiAutomation().executeShellCommand(command));
        while (in.read() >= 0) {
            // Wait for the command to finish.
        }
        in.close();
    }

    private static android.app.Notification note(Harness h, Task t) {
        android.app.NotificationManager m = (android.app.NotificationManager) h.getTargetContext()
                .getSystemService(android.content.Context.NOTIFICATION_SERVICE);
        for (android.service.notification.StatusBarNotification n : m.getActiveNotifications()) {
            if (n.getId() == DownloadService.noteId(t)) return n.getNotification();
        }
        return null;
    }

    private static void press(android.app.Notification n, String label) throws Exception {
        if (n == null || n.actions == null) throw new AssertionError("no buttons for " + label);
        for (android.app.Notification.Action a : n.actions) {
            if (a.title.toString().equals(label)) {
                a.actionIntent.send();
                return;
            }
        }
        throw new AssertionError("no button " + label);
    }

    private static void waitFor(Harness h, Task t, int state, int seconds) {
        long end = SystemClock.uptimeMillis() + seconds * 1000L;
        while (t.state != state) {
            h.check(SystemClock.uptimeMillis() < end, "state stayed " + t.state + ", wanted " + state);
            SystemClock.sleep(200);
        }
    }
}
