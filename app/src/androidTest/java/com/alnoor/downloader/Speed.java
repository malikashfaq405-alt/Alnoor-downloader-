package com.alnoor.downloader;

import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** How long the main thread is busy with a long result list and a long download list. */
final class Speed {
    private static final int RESULTS = 150, DOWNLOADS = 100;

    /** 150 kept results, so that the screen opens with them, without a network. */
    static void prepare(Context c) throws Exception {
        JSONArray videos = new JSONArray();
        for (int i = 0; i < RESULTS; i++) {
            videos.put(new JSONObject().put("id", String.format("speed%06d", i)).put("title", "Speed result " + i)
                    .put("info", "Channel \u2022 1K views").put("image", "").put("length", "3:00").put("list", false));
        }
        JSONObject first = new JSONObject().put("videos", videos).put("limit", RESULTS);
        JSONObject second = new JSONObject().put("videos", new JSONArray());
        JSONObject o = new JSONObject().put("query", "speed").put("title", "speed").put("tab", 0)
                .put("pages", new JSONArray().put(first).put(second));
        FileOutputStream out = new FileOutputStream(new File(c.getFilesDir(), "search.json"));
        out.write(o.toString().getBytes("UTF-8"));
        out.close();
    }

    static void run(final Harness h) throws Exception {
        SystemClock.sleep(3000);
        List<Long> open = new ArrayList<Long>(), tick = new ArrayList<Long>(), refresh = new ArrayList<Long>(),
                move = new ArrayList<Long>();
        for (int i = 0; i < 5; i++) {
            timed(h, new Runnable() {
                public void run() {
                    h.activity.openDownloads();
                }
            });
            open.add(timed(h, new Runnable() {
                public void run() {
                    h.activity.goHome();
                }
            }));
        }
        final View[] row = new View[1];
        h.main(new Runnable() {
            public void run() {
                View more = find(h.activity.getWindow().getDecorView(), "More for Speed result 0");
                h.check(more != null, "results are not shown");
                row[0] = (View) more.getParent();
                row[0].performLongClick();
                settle(h);
            }
        });
        for (int i = 0; i < 12; i++) {
            SystemClock.sleep(150);
            tick.add(timed(h, new Runnable() {
                public void run() {
                    View more = find(h.activity.getWindow().getDecorView(), "More for Speed result 1");
                    ((View) more.getParent()).performClick();
                }
            }));
        }
        h.report("results_open_ms", median(open));
        h.report("tick_ms", median(tick));
        h.report("views_on_screen", count(h.activity.getWindow().getDecorView()));

        final List<Task> added = new ArrayList<Task>();
        h.main(new Runnable() {
            public void run() {
                for (int i = 0; i < DOWNLOADS; i++) {
                    Task t = new Task();
                    t.id = Task.newId();
                    t.url = "https://example.com/" + i + ".mp4";
                    t.title = "Waiting download " + i;
                    t.quality = "720p";
                    t.state = Task.PAUSED;
                    t.userPaused = true;
                    Task.add(h.activity, t);
                    added.add(t);
                }
                h.activity.openDownloads();
                settle(h);
            }
        });
        for (int i = 1; i <= 10; i++) {
            SystemClock.sleep(150);
            final int percent = i;
            refresh.add(timed(h, new Runnable() {
                public void run() {
                    added.get(0).percent = percent;
                    h.activity.refreshTasks();
                }
            }));
        }
        h.report("downloads_refresh_ms", median(refresh));
        h.report("downloads_views", count(h.activity.getWindow().getDecorView()));
        h.main(new Runnable() {
            public void run() {
                for (Task t : added) Task.remove(h.activity, t);
                Task.save(h.activity);
            }
        });
    }

    private static long median(List<Long> times) {
        long[] sorted = new long[times.size()];
        for (int i = 0; i < sorted.length; i++) sorted[i] = times.get(i);
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    /** The action and the layout it causes, as the main thread would do them before the next frame. */
    private static long timed(final Harness h, final Runnable action) {
        final long[] ms = new long[1];
        h.main(new Runnable() {
            public void run() {
                long from = System.nanoTime();
                action.run();
                settle(h);
                ms[0] = (System.nanoTime() - from) / 1000000;
            }
        });
        return ms[0];
    }

    private static void settle(Harness h) {
        View decor = h.activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(decor.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(decor.getHeight(), View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, decor.getWidth(), decor.getHeight());
    }

    private static View find(View v, String description) {
        if (description.contentEquals(String.valueOf(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = find(g.getChildAt(i), description);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static int count(View v) {
        int n = 1;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) n += count(g.getChildAt(i));
        }
        return n;
    }
}
