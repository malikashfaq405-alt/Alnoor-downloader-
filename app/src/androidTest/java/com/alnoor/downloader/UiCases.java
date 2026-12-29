package com.alnoor.downloader;

import android.app.UiAutomation;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Walks through every screen, presses the real buttons and takes a picture of each screen. */
final class UiCases {
    private final Harness h;
    private String failures = "";

    private UiCases(Harness harness) {
        h = harness;
    }

    static void run(Harness h) throws Exception {
        UiCases u = new UiCases(h);
        u.all();
        h.check(u.failures.length() == 0, "failed steps:" + u.failures);
    }

    private interface Step {
        void run() throws Exception;
    }

    private void step(String name, Step s) {
        try {
            s.run();
            h.report("ui_" + name, "ok");
        } catch (Throwable t) {
            failures += " " + name;
            h.report("ui_" + name, "FAIL " + t);
            try {
                shot("fail_" + name);
                // Close a menu or dialog that was left open, but never leave the app.
                if (see("Download Now") != null || see("=OK") != null || see("=CANCEL") != null
                        || see("=Copy link") != null) {
                    h.getUiAutomation().performGlobalAction(1 /* back */);
                    SystemClock.sleep(600);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static String text(AccessibilityNodeInfo n) {
        return n.getText() != null ? n.getText().toString() : String.valueOf(n.getContentDescription());
    }

    /** "=abc" must match exactly, anything else only has to be contained. */
    private static AccessibilityNodeInfo search(AccessibilityNodeInfo n, String want) {
        if (n == null) return null;
        if (n.isVisibleToUser()) {
            for (CharSequence c : new CharSequence[]{n.getText(), n.getContentDescription()}) {
                if (c == null) continue;
                if (want.startsWith("=") ? c.toString().equals(want.substring(1)) : c.toString().contains(want)) {
                    return n;
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo found = search(n.getChild(i), want);
            if (found != null) return found;
        }
        return null;
    }

    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isScrollable() && !String.valueOf(n.getClassName()).contains("Horizontal")) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo found = scrollable(n.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo see(String want) {
        return search(h.getUiAutomation().getRootInActiveWindow(), want);
    }

    /** Waits for it, scrolling down the page when it is further below. */
    private AccessibilityNodeInfo need(String want, int seconds) {
        long end = SystemClock.uptimeMillis() + seconds * 1000L;
        int looks = 0;
        while (true) {
            AccessibilityNodeInfo n = see(want);
            if (n != null) return n;
            if (SystemClock.uptimeMillis() > end) throw new AssertionError("not on screen: " + want);
            if (++looks % 4 == 0) {
                AccessibilityNodeInfo s = scrollable(h.getUiAutomation().getRootInActiveWindow());
                if (s != null && !s.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    s.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                }
            }
            SystemClock.sleep(300);
        }
    }

    private void act(String want, int action) {
        for (int attempt = 0; attempt < 5; attempt++) {
            AccessibilityNodeInfo n = need(want, 30);
            while (n != null && !(action == AccessibilityNodeInfo.ACTION_CLICK ? n.isClickable()
                    : n.isLongClickable())) n = n.getParent();
            // Cards are rebuilt while downloading, so a node can go stale: then look again.
            if (n != null && n.performAction(action)) {
                SystemClock.sleep(700);
                return;
            }
            SystemClock.sleep(300);
        }
        throw new AssertionError("could not press " + want);
    }

    private void click(String want) {
        act(want, AccessibilityNodeInfo.ACTION_CLICK);
    }

    private void shot(String name) throws Exception {
        SystemClock.sleep(500);
        UiAutomation ui = h.getUiAutomation();
        Bitmap full = ui.takeScreenshot();
        int width = full.getWidth() > full.getHeight() ? 760 : 360;
        Bitmap small = Bitmap.createScaledBitmap(full, width, width * full.getHeight() / full.getWidth(), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        small.compress(Bitmap.CompressFormat.JPEG, 70, out);
        String data = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        for (int i = 0, part = 0; i < data.length(); i += 3000, part++) {
            Log.i("AlnoorShot", name + " " + part + " " + data.substring(i, Math.min(data.length(), i + 3000)));
            if (part % 8 == 7) SystemClock.sleep(100);
        }
    }

    private void shell(String command) throws Exception {
        InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(
                h.getUiAutomation().executeShellCommand(command));
        while (in.read() >= 0) {
            // Wait for the command to finish.
        }
        in.close();
    }

    private void type(final String words) {
        h.main(new Runnable() {
            public void run() {
                h.activity.input().setText(words);
            }
        });
        SystemClock.sleep(600);
    }

    private void clipboard(final String text) {
        h.main(new Runnable() {
            public void run() {
                ((ClipboardManager) h.activity.getSystemService(Context.CLIPBOARD_SERVICE))
                        .setPrimaryClip(ClipData.newPlainText("t", text));
            }
        });
    }

    private String clipboard() {
        final String[] value = {""};
        h.main(new Runnable() {
            public void run() {
                value[0] = h.activity.clipboard();
            }
        });
        return value[0];
    }

    private void state(String link, int wanted, int seconds) {
        long end = SystemClock.uptimeMillis() + seconds * 1000L;
        while (h.task(link) == null || h.task(link).state != wanted) {
            if (SystemClock.uptimeMillis() > end) {
                Task t = h.task(link);
                throw new AssertionError("state " + (t == null ? "no task" : t.state + " " + t.error));
            }
            SystemClock.sleep(200);
        }
    }

    private void all() {
        final String s = Harness.SERVER;
        final String slow = s + "/slow/big.mp4?c=ui";
        h.main(new Runnable() {
            public void run() {
                for (Task t : Task.snapshot(h.activity)) Task.remove(h.activity, t);
                Task.save(h.activity);
                Task.prefs(h.activity).edit().remove("recent").apply();
                h.activity.goHome();
                h.activity.redraw();
            }
        });
        step("home_empty", new Step() {
            public void run() throws Exception {
                need("=Smart Paste", 10);
                need("=Home tab", 2);
                need("=Downloads tab", 2);
                need("=Browser tab", 2);
                need("=Library tab", 2);
                need("=Settings tab", 2);
                shot("home_empty");
            }
        });
        step("button_label", new Step() {
            public void run() throws Exception {
                type("funny cats");
                need("=Search", 5);
                type("https://example.com/a.mp4");
                need("=Download", 5);
                click("=Clear");
                need("=Download", 5);
            }
        });
        step("smart_paste_and_download_card", new Step() {
            public void run() throws Exception {
                clipboard(slow);
                click("=Smart Paste");
                need("Download Now", 20);
                shot("sheet");
                click(see("720p HD") != null ? "720p HD" : "Original quality");
                click("Download Now");
                need(" of ", 30);
                need(" left", 30);
                shot("downloading");
            }
        });
        step("pause_resume", new Step() {
            public void run() throws Exception {
                click("=Pause");
                state(slow, Task.PAUSED, 15);
                need("=Resume", 10);
                shot("paused");
                click("=Resume");
                state(slow, Task.RUNNING, 15);
            }
        });
        step("pause_all", new Step() {
            public void run() throws Exception {
                click("Pause All");
                state(slow, Task.PAUSED, 15);
                click("Resume All");
                state(slow, Task.RUNNING, 15);
                click("=Pause");
                state(slow, Task.PAUSED, 15);
            }
        });
        step("more_options", new Step() {
            public void run() throws Exception {
                click("=More options");
                need("=Copy link", 10);
                shot("more_menu");
                click("=Copy link");
                h.check(slow.equals(clipboard()), "link not copied");
                click("=More options");
                click("=Details");
                need("Quality:", 10);
                click("=OK");
            }
        });
        step("long_press_select", new Step() {
            public void run() throws Exception {
                act("=Thumbnail", AccessibilityNodeInfo.ACTION_LONG_CLICK);
                need("1 selected", 10);
                shot("selecting");
                click("=Cancel");
                need("Resume All", 10);
            }
        });
        step("cancel", new Step() {
            public void run() throws Exception {
                click("=Cancel");
                click("YES");
                need("No downloads yet", 10);
                h.check(h.task(slow) == null, "still listed");
                shot("downloads_empty");
            }
        });
        step("failed_card", new Step() {
            public void run() throws Exception {
                String link = s + "/file/nothing.mp4?c=ui";
                h.press(link, false, null, "720p");
                state(link, Task.FAILED, 60);
                need("no longer on the server", 10);
                need("=Retry", 5);
                shot("failed");
                click("=Cancel");
                click("YES");
            }
        });
        step("finished_and_home", new Step() {
            public void run() throws Exception {
                String link = s + "/file/big.mp4?c=uidone";
                h.press(link, false, null, "720p");
                state(link, Task.DONE, 60);
                need("Completed", 10);
                need("=Play", 5);
                click("=More options");
                need("=Share", 10);
                h.getUiAutomation().performGlobalAction(1);
                SystemClock.sleep(600);
                String running = s + "/slow/big.mp4?c=uihome";
                h.press(running, false, null, "720p");
                state(running, Task.RUNNING, 30);
                click("=Home tab");
                need("Active downloads (1)", 10);
                shot("home_active");
                need("=Recent downloads", 10);
                shot("home_recent");
                click("=See all");
                need("Completed (1)", 10);
                h.main(new Runnable() {
                    public void run() {
                        for (Task t : Task.snapshot(h.activity)) DownloadService.pause(t);
                    }
                });
            }
        });
        step("library", new Step() {
            public void run() throws Exception {
                click("=Library tab");
                need("Videos (", 10);
                need("Downloading (1)", 5);
                shot("library");
                click("Audio (");
                click("=Playlists");
                need("+ New playlist", 10);
                shot("playlists");
                click("Videos (");
            }
        });
        step("settings", new Step() {
            public void run() throws Exception {
                click("=Settings tab");
                need("Max Simultaneous", 10);
                shot("settings");
                boolean before = Task.prefs(h.getTargetContext()).getBoolean("wifi", false);
                click("Wi-Fi Only");
                h.check(before != Task.prefs(h.getTargetContext()).getBoolean("wifi", false), "switch did nothing");
                click("Wi-Fi Only");
                click("Max Simultaneous");
                need("=5", 5);
                click("=2");
                click("Clear Cache");
                click("Download Path");
                need("Folder name", 10);
                click("CANCEL");
                click("About Alnoor");
                need("Alnoor Downloader 4.0", 10);
                click("=OK");
            }
        });
        step("browser_download", new Step() {
            public void run() throws Exception {
                click("=Browser tab");
                need("=Reload", 10);
                h.main(new Runnable() {
                    public void run() {
                        h.activity.browse(Harness.SERVER + "/file/page.html");
                    }
                });
                need("Download playing video", 40);
                shot("browser");
                click("Download playing video");
                need("Download Now", 20);
                h.getUiAutomation().performGlobalAction(1);
                SystemClock.sleep(600);
                click("=Close browser");
                need("=Smart Paste", 10);
            }
        });
        step("search_and_select", new Step() {
            public void run() throws Exception {
                type("nature documentary");
                click("=Search");
                need("Select multiple", 40);
                SystemClock.sleep(2500);
                shot("results");
                click("Select multiple");
                need("0 selected", 10);
                click("=Cancel");
                click("=Back");
                need("=Recent searches", 10);
                shot("home_recent_searches");
            }
        });
        step("playlist_search", new Step() {
            public void run() throws Exception {
                h.main(new Runnable() {
                    public void run() {
                        h.activity.goHome();
                    }
                });
                type("");
                click("=Playlists");
                type("quran recitation");
                click("=Search");
                need("Playlist \u2022", 40);
                SystemClock.sleep(2500);
                shot("playlist_results");
                click("Playlist \u2022");
                need("Select multiple", 120);
                SystemClock.sleep(2500);
                shot("playlist_videos");
            }
        });
        step("all_videos_again", new Step() {
            public void run() throws Exception {
                h.main(new Runnable() {
                    public void run() {
                        h.activity.goHome();
                    }
                });
                type("");
                click("=All videos");
            }
        });
        step("offline", new Step() {
            public void run() throws Exception {
                shell("svc wifi disable");
                shell("svc data disable");
                SystemClock.sleep(3000);
                type(s + "/file/big.mp4?c=uioffline");
                click("=Download");
                need("No Internet Connection", 10);
                shot("offline");
                shell("svc wifi enable");
                shell("svc data enable");
                SystemClock.sleep(8000);
                click("=Retry");
                need("=Shortcuts", 10);
            }
        });
        step("landscape", new Step() {
            public void run() throws Exception {
                h.getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_90);
                SystemClock.sleep(2000);
                need("=Smart Paste", 10);
                shot("landscape");
                h.getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_0);
                SystemClock.sleep(1500);
            }
        });
    }
}
