package com.alnoor.downloader;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Four hundred downloads at once: does the screen still answer while they are added, wait and are deleted? */
final class Bulk {
    private static final int COUNT = 400;
    private static volatile long last, worst;

    static void run(final Harness h) throws Exception {
        final Handler handler = new Handler(Looper.getMainLooper());
        final Runnable beat = new Runnable() {
            public void run() {
                long now = SystemClock.uptimeMillis();
                worst = Math.max(worst, now - last);
                last = now;
                handler.postDelayed(this, 20);
            }
        };
        Task.prefs(h.getTargetContext()).edit().putInt("max", 2).commit();
        final List<Task> added = new ArrayList<Task>();
        h.main(new Runnable() {
            public void run() {
                last = SystemClock.uptimeMillis();
                beat.run();
                for (int i = 0; i < COUNT; i++) {
                    Task t = new Task();
                    t.id = Task.newId();
                    t.url = Harness.SERVER + "/slow/big.mp4?c=bulk" + i;
                    t.title = "Bulk " + i;
                    t.quality = "720p";
                    added.add(t);
                }
                h.activity.openDownloads();
            }
        });
        SystemClock.sleep(1000);

        worst = 0;
        h.main(new Runnable() {
            public void run() {
                for (Task t : added) Task.add(h.activity, t);
                for (Task t : added) DownloadService.start(h.activity, t);
            }
        });
        SystemClock.sleep(20000);
        h.report("add_worst_stall_ms", worst);
        h.report("threads_while_waiting", new File("/proc/self/task").list().length);
        h.report("running", count(added, Task.RUNNING));
        h.report("waiting", count(added, Task.QUEUED));

        worst = 0;
        SystemClock.sleep(10000);
        h.report("idle_worst_stall_ms", worst);

        worst = 0;
        h.main(new Runnable() {
            public void run() {
                for (Task t : added) DownloadService.pause(t);
            }
        });
        SystemClock.sleep(8000);
        h.report("pause_all_worst_stall_ms", worst);
        worst = 0;
        h.main(new Runnable() {
            public void run() {
                for (Task t : added) DownloadService.start(h.activity, t);
            }
        });
        SystemClock.sleep(10000);
        h.report("resume_all_worst_stall_ms", worst);

        worst = 0;
        final java.lang.reflect.Method drop = MainActivity.class.getDeclaredMethod("drop", Task.class);
        drop.setAccessible(true);
        h.main(new Runnable() {
            public void run() {
                try {
                    for (Task t : added) drop.invoke(h.activity, t);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
                h.activity.refreshTasks();
            }
        });
        SystemClock.sleep(20000);
        h.report("delete_all_worst_stall_ms", worst);
        h.report("left_after_delete", Task.snapshot(h.activity).size());
        h.report("threads_after_delete", new File("/proc/self/task").list().length);
        handler.removeCallbacks(beat);
    }

    private static int count(List<Task> tasks, int state) {
        int n = 0;
        for (Task t : tasks) if (t.state == state) n++;
        return n;
    }
}
