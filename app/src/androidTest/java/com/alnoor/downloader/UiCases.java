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

    // ------------------------------------------------------------------ library file management

    static void files(final Harness h) throws Exception {
        final UiCases u = new UiCases(h);
        u.manage();
        h.check(u.failures.length() == 0, "failed steps:" + u.failures);
    }

    private String savedName(String uri) {
        android.database.Cursor c = h.getTargetContext().getContentResolver().query(android.net.Uri.parse(uri),
                new String[]{"_display_name"}, null, null, null);
        try {
            return c != null && c.moveToFirst() ? c.getString(0) : null;
        } finally {
            if (c != null) c.close();
        }
    }

    private void fill(String words) {
        long end = SystemClock.uptimeMillis() + 10000;
        AccessibilityNodeInfo field = null;
        while (field == null) {
            h.check(SystemClock.uptimeMillis() < end, "no text box");
            field = editable(h.getUiAutomation().getRootInActiveWindow());
            SystemClock.sleep(200);
        }
        android.os.Bundle b = new android.os.Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, words);
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        SystemClock.sleep(400);
    }

    private static AccessibilityNodeInfo editable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo found = editable(n.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    /** Waits until another app's window is in front, then comes back. */
    private void leaveAndReturn(String what) {
        String ours = h.getTargetContext().getPackageName(), other = null;
        long end = SystemClock.uptimeMillis() + 15000;
        while (other == null && SystemClock.uptimeMillis() < end) {
            SystemClock.sleep(500);
            AccessibilityNodeInfo root = h.getUiAutomation().getRootInActiveWindow();
            if (root != null && !ours.equals(String.valueOf(root.getPackageName()))) {
                other = String.valueOf(root.getPackageName());
            }
        }
        h.report(what + "_opened", other);
        h.check(other != null, "nothing opened for " + what);
        for (int i = 0; i < 4; i++) {
            AccessibilityNodeInfo root = h.getUiAutomation().getRootInActiveWindow();
            if (root != null && ours.equals(String.valueOf(root.getPackageName()))) return;
            back();
            SystemClock.sleep(800);
        }
        throw new AssertionError("could not come back from " + what);
    }

    private void manage() {
        final String s = Harness.SERVER;
        final String[] uri = new String[1];
        step("files_prepare", new Step() {
            public void run() throws Exception {
                h.main(new Runnable() {
                    public void run() {
                        for (Task t : Task.snapshot(h.activity)) {
                            DownloadService.pause(t);
                            Task.remove(h.activity, t);
                        }
                        Task.save(h.activity);
                        Task.prefs(h.activity).edit().remove("playlists").apply();
                        h.activity.goHome();
                        h.activity.redraw();
                    }
                });
                try {
                    h.getTargetContext().getContentResolver().delete(
                            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, null);
                } catch (SecurityException ignored) {
                }
                String link = s + "/file/big.mp4?c=files";
                h.press(link, false, null, "720p");
                state(link, Task.DONE, 90);
                uri[0] = h.task(link).uri;
                h.main(new Runnable() {
                    public void run() {
                        Task.remove(h.activity, h.task(s + "/file/big.mp4?c=files"));
                        Task.save(h.activity);
                        h.activity.redraw();
                    }
                });
                click("=Library tab");
                need("Videos (1)", 15);
            }
        });
        step("file_rename", new Step() {
            public void run() throws Exception {
                click("=More options");
                click("=Rename");
                fill("renamed_file");
                click("=OK");
                need("renamed_file", 10);
                h.report("name_after_rename", savedName(uri[0]));
                h.check("renamed_file.mp4".equals(savedName(uri[0])), "name is " + savedName(uri[0]));
            }
        });
        step("file_play", new Step() {
            public void run() throws Exception {
                click("=More options");
                click("=Play");
                leaveAndReturn("play");
            }
        });
        step("file_share", new Step() {
            public void run() throws Exception {
                click("=More options");
                click("=Share");
                leaveAndReturn("share");
            }
        });
        step("playlist_create_add_remove_delete", new Step() {
            public void run() throws Exception {
                click("=More options");
                click("=Add to playlist");
                click("=+ New playlist");
                fill("test list");
                click("=OK");
                click("=Playlists");
                need("test list  (1)", 10);
                click("test list  (1)");
                need("renamed_file", 10);
                click("=More options");
                click("=Remove from playlist");
                SystemClock.sleep(800);
                h.check(see("renamed_file") == null, "still in the playlist");
                click("=Playlists");
                need("test list  (0)", 10);
                click("=Delete playlist");
                click("YES");
                SystemClock.sleep(800);
                h.check(see("test list") == null, "playlist still there");
                h.check(savedName(uri[0]) != null, "the file went with the playlist");
                click("Videos (");
            }
        });
        step("file_delete", new Step() {
            public void run() throws Exception {
                click("=More options");
                click("=Delete");
                click("YES");
                need("Videos (0)", 10);
                h.check(savedName(uri[0]) == null, "file still on the phone");
            }
        });
        step("stop_and_save_live", new Step() {
            public void run() throws Exception {
                final String link = s + "/live/indexfiles.m3u8";
                h.press(link, false, null, "720p");
                long end = SystemClock.uptimeMillis() + 90000;
                while (h.task(link) == null || !h.task(link).live || h.task(link).amount.length() == 0) {
                    h.check(SystemClock.uptimeMillis() < end, "recording did not start");
                    SystemClock.sleep(200);
                }
                SystemClock.sleep(10000);
                click("=Downloads tab");
                click("=Stop & Save");
                state(link, Task.DONE, 90);
                h.check(h.task(link).uri.length() > 0, "recording not saved");
            }
        });
        step("update_engine", new Step() {
            public void run() throws Exception {
                click("=Settings");
                click("Update YouTube engine");
                SystemClock.sleep(30000);
                h.check(!h.activity.isDestroyed(), "the app closed");
                need("Update YouTube engine", 5);
            }
        });
    }

    // ------------------------------------------------------------------ themes

    static void theme(Harness h, String name, String run) throws Exception {
        UiCases u = new UiCases(h);
        if (name.equals("theme")) {
            u.prepare();
            u.walk("light", false);
            u.walk("dark", true);
        } else if (run.equals("dark")) {            // a new process: the saved choice must come back
            u.step("restart_keeps_dark", u.looks(true, "restart_dark"));
            u.step("choose_light", new Step() {
                public void run() throws Exception {
                    u.choose("Light Theme", false);
                }
            });
        } else {
            u.step("restart_keeps_light", u.looks(false, "restart_light"));
            u.system();
        }
        h.check(u.failures.length() == 0, "failed steps:" + u.failures);
    }

    private Step looks(final boolean dark, final String picture) {
        return new Step() {
            public void run() throws Exception {
                need("=Search button", 10);
                shot(picture);
                brightness(picture, dark);
            }
        };
    }

    /** Looks at the real pixels of the front window: mostly dark, or mostly light. */
    private void brightness(String what, boolean dark) {
        SystemClock.sleep(600);
        android.graphics.Rect r = new android.graphics.Rect();
        h.getUiAutomation().getRootInActiveWindow().getBoundsInScreen(r);
        Bitmap full = h.getUiAutomation().takeScreenshot();
        r.intersect(0, 0, full.getWidth(), full.getHeight());
        int[] seen = new int[400];
        for (int i = 0; i < 400; i++) {
            int c = full.getPixel(r.left + (i % 20) * (r.width() - 1) / 19, r.top + (i / 20) * (r.height() - 1) / 19);
            seen[i] = (android.graphics.Color.red(c) * 3 + android.graphics.Color.green(c) * 6
                    + android.graphics.Color.blue(c)) / 10;
        }
        java.util.Arrays.sort(seen);
        int middle = seen[200];
        h.report("brightness_" + what, middle);
        if (dark ? middle > 70 : middle < 190) throw new AssertionError(what + " brightness " + middle);
    }

    private void choose(String theme, boolean dark) throws Exception {
        click("=Settings");
        need("Appearance", 10);
        final MainActivity before = h.activity;
        click(theme);
        SystemClock.sleep(1000);
        h.check(!before.isDestroyed() && !before.isFinishing(), "the app restarted");
        need("Appearance", 10);                     // still on the same screen
        brightness("settings_after_" + (dark ? "dark" : "light"), dark);
    }

    private void seen(String mode, boolean dark, String name) throws Exception {
        shot(mode + "_" + name);
        brightness(mode + "_" + name, dark);
    }

    private void home() {
        h.main(new Runnable() {
            public void run() {
                h.activity.goHome();
            }
        });
        SystemClock.sleep(500);
    }

    private void back() {
        h.getUiAutomation().performGlobalAction(1);
        SystemClock.sleep(700);
    }

    /** One finished and one paused download, so every kind of card is on screen. */
    private void prepare() {
        final String s = Harness.SERVER;
        h.main(new Runnable() {
            public void run() {
                for (Task t : Task.snapshot(h.activity)) Task.remove(h.activity, t);
                Task.save(h.activity);
                Task.prefs(h.activity).edit().remove("recent").remove("theme").apply();
                h.activity.goHome();
                h.activity.redraw();
            }
        });
        step("prepare", new Step() {
            public void run() throws Exception {
                String done = s + "/file/big.mp4?c=themedone";
                h.press(done, false, null, "720p");
                state(done, Task.DONE, 90);
                String paused = s + "/slow/big.mp4?c=themeslow";
                h.press(paused, false, null, "720p");
                state(paused, Task.RUNNING, 30);
                SystemClock.sleep(2000);
                click("=Pause");
                state(paused, Task.PAUSED, 20);
                String failed = s + "/file/nothing.mp4?c=theme";
                h.press(failed, false, null, "720p");
                state(failed, Task.FAILED, 60);
                h.main(new Runnable() {
                    public void run() {
                        Task.prefs(h.activity).edit().putString("recent", "funny cats\nnature").apply();
                    }
                });
            }
        });
    }

    private void walk(final String mode, final boolean dark) {
        final String s = Harness.SERVER;
        step(mode + "_choose", new Step() {
            public void run() throws Exception {
                choose(dark ? "Dark Theme" : "Light Theme", dark);
                h.check(mode.equals(Task.prefs(h.getTargetContext()).getString("theme", "")), "not saved");
                seen(mode, dark, "settings");
            }
        });
        step(mode + "_home", new Step() {
            public void run() throws Exception {
                click("=Home tab");
                need("=Search button", 10);
                SystemClock.sleep(1500);
                seen(mode, dark, "home");
                need("=Recent Searches", 10);
                seen(mode, dark, "home_lower");
            }
        });
        step(mode + "_suggestions", new Step() {
            public void run() throws Exception {
                home();
                type("nat");
                SystemClock.sleep(3000);
                seen(mode, dark, "suggestions");
                type("");
            }
        });
        step(mode + "_sheet", new Step() {
            public void run() throws Exception {
                home();
                type(s + "/file/big.mp4?c=themesheet" + mode);
                click("=Search button");
                need("Download Now", 20);
                SystemClock.sleep(2500);
                seen(mode, dark, "sheet");
                back();
                type("");
            }
        });
        step(mode + "_downloads", new Step() {
            public void run() throws Exception {
                click("=Downloads tab");
                need("Downloaded (Completed)", 10);
                seen(mode, dark, "downloads");
                click("=More options");
                need("=Copy link", 10);
                seen(mode, dark, "menu");
                back();
                click("=Cancel");
                need("YES", 10);
                seen(mode, dark, "confirm");
                click("NO");
            }
        });
        step(mode + "_selecting", new Step() {
            public void run() throws Exception {
                act("=Thumbnail", AccessibilityNodeInfo.ACTION_LONG_CLICK);
                need("1 selected", 10);
                seen(mode, dark, "selecting");
                click("=Cancel");
            }
        });
        step(mode + "_library", new Step() {
            public void run() throws Exception {
                click("=Library tab");
                need("Videos (", 10);
                SystemClock.sleep(1500);
                seen(mode, dark, "library");
                click("=Playlists");
                need("+ New playlist", 10);
                click("+ New playlist");
                need("=CANCEL", 10);
                seen(mode, dark, "input_dialog");
                click("=CANCEL");
                click("Videos (");
            }
        });
        step(mode + "_dialogs", new Step() {
            public void run() throws Exception {
                click("=Settings");
                click("Max Simultaneous");
                need("=5", 5);
                seen(mode, dark, "choice_dialog");
                back();
                click("About Alnoor");
                need("=OK", 10);
                seen(mode, dark, "about_dialog");
                click("=OK");
            }
        });
        step(mode + "_browser", new Step() {
            public void run() throws Exception {
                h.main(new Runnable() {
                    public void run() {
                        h.activity.browse(Harness.SERVER + "/file/page.html");
                    }
                });
                need("Download playing video", 40);
                SystemClock.sleep(2000);
                // The website itself follows the theme too, when it supports dark mode.
                seen(mode, dark, "browser");
                click("=Close browser");
            }
        });
        step(mode + "_results", new Step() {
            public void run() throws Exception {
                home();
                type("nature documentary");
                click("=Search button");
                need("More for ", 60);
                SystemClock.sleep(2500);
                seen(mode, dark, "results");
                longPressResult();
                need("1 Selected", 10);
                seen(mode, dark, "results_selecting");
                click("=Clear");
                click("=Back");
            }
        });
    }

    /** "System Default" must follow the phone both ways, on whatever screen is open. */
    private void system() {
        step("choose_system", new Step() {
            public void run() throws Exception {
                shell("cmd uimode night no");
                SystemClock.sleep(2000);
                click("=Settings");
                click("System Default");
                h.check("system".equals(Task.prefs(h.getTargetContext()).getString("theme", "")), "not saved");
                brightness("system_phone_light", false);
            }
        });
        for (final boolean dark : new boolean[]{true, false}) {
            step("phone_turns_" + (dark ? "dark" : "light"), new Step() {
                public void run() throws Exception {
                    MainActivity before = h.activity;
                    shell("cmd uimode night " + (dark ? "yes" : "no"));
                    SystemClock.sleep(3000);
                    h.check(!before.isDestroyed(), "the app restarted");
                    need("Appearance", 10);
                    seen("system", dark, "settings_" + (dark ? "dark" : "light"));
                }
            });
        }
        step("chosen_theme_ignores_phone", new Step() {
            public void run() throws Exception {
                click("Light Theme");
                shell("cmd uimode night yes");
                SystemClock.sleep(3000);
                brightness("light_on_dark_phone", false);
                click("System Default");
                SystemClock.sleep(1000);
                brightness("system_on_dark_phone", true);
                shell("cmd uimode night no");
                SystemClock.sleep(3000);
                brightness("system_on_light_phone", false);
            }
        });
    }

    /** Long-presses the first result that is a video or a playlist. */
    private void longPressResult() {
        act("More for ", AccessibilityNodeInfo.ACTION_LONG_CLICK);
    }

    private int count(AccessibilityNodeInfo n, String start) {
        if (n == null) return 0;
        int found = n.isVisibleToUser() && String.valueOf(n.getContentDescription()).startsWith(start) ? 1 : 0;
        for (int i = 0; i < n.getChildCount(); i++) found += count(n.getChild(i), start);
        return found;
    }

    private String firstResult() {
        return String.valueOf(need("More for ", 40).getContentDescription()).substring("More for ".length());
    }

    /** The new search screen: one list, two tabs, long press, the menu, and results that stay. */
    private void search() {
        final String[] first = {""};
        step("search_all", new Step() {
            public void run() throws Exception {
                home();
                type("naat sharif");
                click("=Search button");
                need("All results, selected", 40);
                first[0] = firstResult();
                SystemClock.sleep(3000);
                shot("results");
                need("Playlist \u2022", 30);          // playlists are among the videos
                shot("results_playlist_in_all");
            }
        });
        step("results_stay_between_tabs", new Step() {
            public void run() throws Exception {
                click("=Back");
                need("=Recent Searches", 10);
                shot("home_recent_searches");
                click("naat sharif");
                first[0] = firstResult();
                click("=Downloads tab");
                SystemClock.sleep(800);
                click("=Home tab");
                need("More for " + first[0], 10);
                click("=Library tab");
                SystemClock.sleep(800);
                click("=Home tab");
                need("More for " + first[0], 10);
                back();
                need("=Search button", 10);
            }
        });
        step("row_menu", new Step() {
            public void run() throws Exception {
                click("naat sharif");
                click("More for ");
                need("=Open on YouTube", 10);
                need("=Share", 5);
                shot("row_menu");
                click("=Copy link");
                h.check(clipboard().contains("youtube.com/"), "link not copied: " + clipboard());
            }
        });
        step("long_press_select_number_clear", new Step() {
            public void run() throws Exception {
                h.check(see("Selected") == null, "selection bar before a long press");
                longPressResult();
                need("1 Selected", 10);
                need("=Clear", 5);
                shot("results_selecting");
                click("1 Selected");
                fill("3");
                click("=OK");
                need("3 Selected", 10);
                click("3 Selected");
                fill("2");
                click("=OK");
                need("2 Selected", 10);
                click("=Downloads tab");
                SystemClock.sleep(800);
                click("=Home tab");
                need("2 Selected", 10);                 // the ticks stay too
                click("=Clear");
                SystemClock.sleep(600);
                h.check(see("Selected") == null, "still selecting");
                need("More for ", 5);
            }
        });
        step("selection_download_asks_quality", new Step() {
            public void run() throws Exception {
                longPressResult();
                click("1 Selected");
                fill("2");
                click("=OK");
                click("=Download selected");
                need("Download Now", 20);
                need("Download Options - 2 ", 5);
                shot("many_sheet");
                back();
                click("=Clear");
            }
        });
        step("video_and_playlist_video_listed_first", new Step() {
            public void run() throws Exception {
                final int before = Task.snapshot(h.activity).size();
                longPressResult();                          // the first result, a video
                need("1 Selected", 10);
                click("Playlist \u2022");                   // and a playlist with it
                need("2 Selected", 10);
                click("=Download selected");
                click("Download Now");
                long start = SystemClock.uptimeMillis();
                while (Task.snapshot(h.activity).size() == before) {
                    h.check(SystemClock.uptimeMillis() - start < 4000, "the picked video was not listed at once");
                    SystemClock.sleep(20);
                }
                long first = SystemClock.uptimeMillis() - start;
                int atFirst = Task.snapshot(h.activity).size() - before;
                while (Task.snapshot(h.activity).size() == before + atFirst) {
                    h.check(SystemClock.uptimeMillis() - start < 120000, "the playlist's videos were not added");
                    SystemClock.sleep(100);
                }
                android.util.Log.i("AlnoorTiming", "video listed in " + first + " ms (" + atFirst
                        + "), playlist added after " + (SystemClock.uptimeMillis() - start) + " ms");
                SystemClock.sleep(1000);
                h.main(new Runnable() {
                    public void run() {
                        for (Task t : Task.snapshot(h.activity)) {
                            if (t.url.contains("youtube.com")) DownloadService.cancel(h.activity, t);
                        }
                    }
                });
                SystemClock.sleep(1000);
            }
        });
        step("playlists_tab", new Step() {
            public void run() throws Exception {
                click("Playlists results");
                need("Playlists results, selected", 10);
                need("Playlist \u2022", 40);
                SystemClock.sleep(2500);
                shot("playlist_results");
                first[0] = firstResult();
                click("=Downloads tab");
                click("=Home tab");
                need("Playlists results, selected", 10);
                need("More for " + first[0], 10);
            }
        });
        step("playlist_menu_at_once_then_downloads", new Step() {
            public void run() throws Exception {
                final int before = Task.snapshot(h.activity).size();
                click("=Download");                                 // the first playlist's own button
                need("Download Options - Playlist", 3);             // at once: nothing is read yet
                click("Download Now");
                long end = SystemClock.uptimeMillis() + 120000;
                while (Task.snapshot(h.activity).size() == before) {
                    h.check(SystemClock.uptimeMillis() < end, "the playlist's videos were not added");
                    SystemClock.sleep(500);
                }
                SystemClock.sleep(1500);
                h.main(new Runnable() {
                    public void run() {
                        for (Task t : Task.snapshot(h.activity)) {
                            if (!t.url.contains("youtube.com")) continue;
                            t.cancelled = true;
                            if (t.control != null) t.control.stop = true;
                            Task.remove(h.activity, t);
                        }
                        Task.save(h.activity);
                    }
                });
                SystemClock.sleep(1000);
            }
        });
        step("playlist_opens_and_back", new Step() {
            public void run() throws Exception {
                click("Playlist \u2022");
                SystemClock.sleep(1000);
                long end = SystemClock.uptimeMillis() + 120000;
                while (see("Searching...") != null) {
                    h.check(SystemClock.uptimeMillis() < end, "playlist did not load");
                    SystemClock.sleep(500);
                }
                shot("playlist_videos");
                back();
                need("Playlists results, selected", 10);
                need("More for " + first[0], 10);
                click("=Back");
                need("=Search button", 10);
            }
        });
        step("recent_remove_and_clear", new Step() {
            public void run() throws Exception {
                need("=Remove naat sharif", 10);
                click("=Remove naat sharif");
                h.check(see("=Remove naat sharif") == null, "still remembered");
                h.main(new Runnable() {
                    public void run() {
                        Task.prefs(h.activity).edit().putString("recent", "Naat\nAudio Naat").apply();
                        h.activity.redraw();
                    }
                });
                SystemClock.sleep(800);
                shot("home_chips");
                click("Clear All");
                h.check(see("=Recent Searches") == null, "recent searches still shown");
            }
        });
        step("quality_is_remembered", new Step() {
            public void run() throws Exception {
                String link = Harness.SERVER + "/file/big.mp4?c=remember";
                type(link);
                click("=Search button");
                need("Download Now", 20);
                SystemClock.sleep(3000);
                click("MP3 Audio (192kbps)");
                click("Download Now");
                state(link, Task.DONE, 90);
                h.check(h.task(link).audioOnly && h.task(link).bitrate == 192, "not the chosen quality");
                home();
                type(Harness.SERVER + "/file/big.mp4?c=remember2");
                click("=Search button");
                need("Download Now", 20);
                SystemClock.sleep(3000);
                AccessibilityNodeInfo row = need("MP3 Audio (192kbps)", 10);
                while (row != null && !row.isClickable()) row = row.getParent();
                h.check(row != null && anyChecked(row), "192kbps is not ticked next time");
                shot("sheet_remembered");
                back();
                type("");
            }
        });
        step("dark_home_and_results", new Step() {
            public void run() throws Exception {
                home();
                click("=Settings");
                click("Dark Theme");
                SystemClock.sleep(1500);
                shot("dark_settings");
                home();
                shot("dark_home");
                type("naat sharif");
                click("=Search button");
                need("More for ", 60);
                SystemClock.sleep(4000);
                shot("dark_results");
                longPressResult();
                need("1 Selected", 10);
                shot("dark_selecting");
                click("=Download selected");
                need("Download Now", 20);
                shot("dark_sheet");
                back();
                click("=Clear");
                click("=Back");
                click("=Settings");
                click("System Default");
                SystemClock.sleep(1500);
                home();
            }
        });
    }

    private static boolean anyChecked(AccessibilityNodeInfo n) {
        if (n == null) return false;
        if (n.isChecked()) return true;
        for (int i = 0; i < n.getChildCount(); i++) if (anyChecked(n.getChild(i))) return true;
        return false;
    }

    /** A new process, as after the app was closed: the results must still be there. */
    static void keeps(final Harness h, String run) throws Exception {
        final UiCases u = new UiCases(h);
        if (run.equals("first")) {
            u.step("search_before_restart", new Step() {
                public void run() throws Exception {
                    u.home();
                    u.type("naat sharif");
                    u.click("=Search button");
                    u.need("More for ", 60);
                    SystemClock.sleep(3000);
                }
            });
        } else {
            u.step("results_after_restart", new Step() {
                public void run() throws Exception {
                    u.need("All results, selected", 20);
                    u.need("More for ", 10);
                    u.shot("after_restart");
                    u.click("=Back");
                    u.need("=Search button", 10);
                }
            });
        }
        h.check(u.failures.length() == 0, "failed steps:" + u.failures);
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
                need("=Search button", 10);
                need("=Home tab", 2);
                need("=Downloads tab", 2);
                need("=Browser tab", 2);
                need("=Library tab", 2);
                need("=Settings", 2);
                need("=More", 2);
                need("Search for your favorite videos", 5);
                for (String gone : new String[]{"Smart Paste", "Download options", "Search for", "Recent downloads",
                        "All videos", "=Audio"}) {
                    h.check(!gone.equals("Search for") ? see(gone) == null : see("=Search for") == null, gone + " is still shown");
                }
                shot("home_empty");
            }
        });
        step("clear_box", new Step() {
            public void run() throws Exception {
                type("funny cats");
                click("=Clear text");
                need("=Search here...", 5);
            }
        });
        step("smart_paste_and_download_card", new Step() {
            public void run() throws Exception {
                clipboard(slow);
                click("=More");
                click("=Paste link");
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
                need("=Search button", 10);
                h.check(see("Active downloads") == null && see("=Recent downloads") == null, "downloads on Home");
                click("=Downloads tab");
                need("Completed (1)", 10);
                shot("downloads_mixed");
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
                click("=Settings");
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
                need("Alnoor Downloader 7.2", 10);
                click("=OK");
                click("Clear Browser Data");
                need("YES", 10);
                click("YES");
                click("Open-source Licences");
                need("Components and source code", 10);
                click("Components and source code");
                need("youtubedl-android", 10);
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
                need("=Search button", 10);
            }
        });
        search();
        step("offline", new Step() {
            public void run() throws Exception {
                shell("svc wifi disable");
                shell("svc data disable");
                SystemClock.sleep(3000);
                type(s + "/file/big.mp4?c=uioffline");
                click("=Search button");
                need("No Internet Connection", 10);
                shot("offline");
                shell("svc wifi enable");
                shell("svc data enable");
                SystemClock.sleep(8000);
                click("=Retry");
                need("Search for your favorite videos", 10);
            }
        });
        step("landscape", new Step() {
            public void run() throws Exception {
                h.getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_90);
                SystemClock.sleep(2000);
                need("=Search button", 10);
                shot("landscape");
                h.getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_0);
                SystemClock.sleep(1500);
            }
        });
    }
}
