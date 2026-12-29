package com.alnoor.downloader;

import android.os.Bundle;
import android.os.SystemClock;

/** Test cases that only use what the old and the new version both have. */
final class Cases {
    static void run(Harness h, String name, Bundle args) throws Exception {
        String s = Harness.SERVER;
        String run = args.getString("run", "a");
        if (name.equals("warm")) {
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
        } else {
            throw new AssertionError("unknown case " + name);
        }
    }
}
