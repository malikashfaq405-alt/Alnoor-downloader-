package com.alnoor.downloader;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * A playlist while YouTube is refusing this address: the waiting videos must stay paused instead of
 * failing one after another. The build servers are refused; elsewhere there is nothing to check.
 */
final class BotStop {
    private static final String[] IDS = {"jNQXAC9IVRw", "dQw4w9WgXcQ", "9bZkp7q19f0", "kJQP7kiw5Fk",
            "OPf0YbXqDm0", "JGwWNGJdvx8", "RgKAFK5djSk", "fJ9rUzIMcZQ"};

    static void run(final Harness h) throws Exception {
        Task.prefs(h.getTargetContext()).edit().putInt("max", 2).commit();
        final List<Task> added = new ArrayList<Task>();
        h.main(new Runnable() {
            public void run() {
                for (String id : IDS) {
                    Task t = new Task();
                    t.id = Task.newId();
                    t.url = "https://www.youtube.com/watch?v=" + id;
                    t.title = id;
                    t.quality = "360p";
                    t.height = 360;
                    added.add(t);
                    Task.add(h.activity, t);
                }
                for (Task t : added) DownloadService.start(h.activity, t);
            }
        });
        long end = SystemClock.uptimeMillis() + 180000;
        while (count(added, Task.FAILED) == 0 && count(added, Task.DONE) == 0) {
            h.check(SystemClock.uptimeMillis() < end, "nothing failed or finished");
            SystemClock.sleep(500);
        }
        boolean refused = false;
        for (Task t : added) refused |= t.state == Task.FAILED && t.error.contains("not a bot");
        if (refused) {
            SystemClock.sleep(30000);
            h.report("failed", count(added, Task.FAILED));
            h.report("paused", count(added, Task.PAUSED));
            h.check(count(added, Task.FAILED) <= 2, "the rest of the list was still sent to YouTube");
            h.check(count(added, Task.PAUSED) >= IDS.length - 2, "the waiting ones are not paused");
        } else {
            h.report("not_refused", 1);
        }
        h.main(new Runnable() {
            public void run() {
                for (Task t : added) DownloadService.cancel(h.activity, t);
            }
        });
        SystemClock.sleep(3000);
    }

    private static int count(List<Task> tasks, int state) {
        int n = 0;
        for (Task t : tasks) if (t.state == state) n++;
        return n;
    }
}
