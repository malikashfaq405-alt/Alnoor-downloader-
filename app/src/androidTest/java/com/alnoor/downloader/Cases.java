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
        } else {
            throw new AssertionError("unknown case " + name);
        }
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
}
