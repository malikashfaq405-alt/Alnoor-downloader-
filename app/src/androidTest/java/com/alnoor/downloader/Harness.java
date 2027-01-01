package com.alnoor.downloader;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.List;

/** Drives the real app on an emulator: presses the real buttons and lets the real engine transfer data. */
public class Harness extends Instrumentation {
    static final String SERVER = "http://10.0.2.2:8000";
    private Bundle args;
    private final Bundle out = new Bundle();
    MainActivity activity;
    Runnable opener;        // opens the download menu some other way than pasting

    @Override
    public void onCreate(Bundle a) {
        super.onCreate(a);
        args = a;
        start();
    }

    @Override
    public void onStart() {
        int code = -1;
        try {
            // Each case starts on the start page, not on the results an earlier one left.
            if (!"keeps".equals(args.getString("case"))) {
                new java.io.File(getTargetContext().getFilesDir(), "search.json").delete();
            }
            if ("speed".equals(args.getString("case"))) Speed.prepare(getTargetContext());
            activity = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            SystemClock.sleep(1500);
            Cases.run(this, args.getString("case"), args);
            out.putString("result", out.getString("result", "PASS"));
        } catch (Throwable t) {
            out.putString("result", "FAIL " + t);
            code = 0;
        }
        finish(code, out);
    }

    void report(String key, Object value) {
        out.putString(key, String.valueOf(value));
    }

    void mark(String name) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(SERVER + "/__mark?name=" + name).openConnection();
        c.getInputStream().close();
    }

    void main(Runnable r) {
        runOnMainSync(r);
    }

    AccessibilityNodeInfo find(String text) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(text);
        return nodes.isEmpty() ? null : nodes.get(0);
    }

    /** Pastes the link and presses "Download Now"; "late" first waits for the quality check to finish. */
    void press(final String link, boolean late, String mark, String choose) throws Exception {
        final Runnable way = opener;
        opener = null;
        main(way != null ? way : new Runnable() {
            public void run() {
                activity.submit(link);
            }
        });
        long end = SystemClock.uptimeMillis() + 90000;
        while (find("Download Now") == null) {
            check(SystemClock.uptimeMillis() < end, "download menu did not open");
            SystemClock.sleep(50);
        }
        if (late) {
            SystemClock.sleep(500);
            while (find("Checking exact sizes") != null) {
                check(SystemClock.uptimeMillis() < end, "quality check never finished");
                SystemClock.sleep(200);
            }
        }
        if (choose != null) {
            AccessibilityNodeInfo option = find(choose);
            // A plain file has one video choice once its details are known.
            if (option == null && choose.endsWith("p")) option = find("Original quality");
            check(option != null, "no option " + choose);
            while (option != null && !option.isClickable()) option = option.getParent();
            option.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            SystemClock.sleep(200);
        }
        AccessibilityNodeInfo button = find("Download Now");
        if (mark != null) mark(mark);
        check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK), "button could not be pressed");
    }

    Task task(String link) {
        for (Task t : Task.snapshot(getTargetContext())) if (t.url.equals(link)) return t;
        return null;
    }

    Task await(String link, int seconds) {
        long end = SystemClock.uptimeMillis() + seconds * 1000L;
        while (SystemClock.uptimeMillis() < end) {
            Task t = task(link);
            if (t != null && (t.state == Task.DONE || t.state == Task.FAILED)) return t;
            SystemClock.sleep(200);
        }
        Task t = task(link);
        throw new AssertionError("timed out; " + (t == null ? "no task" : "state=" + t.state + " " + t.percent + "% "
                + t.speed + " " + t.error));
    }

    void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    /** Reads the saved file back through MediaStore and keeps a copy for the computer to inspect. */
    String saved(Task t, String name) throws Exception {
        check(t.state == Task.DONE, "download failed: " + t.error);
        File copy = new File(getTargetContext().getExternalFilesDir(null), name);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        InputStream in = getTargetContext().getContentResolver().openInputStream(android.net.Uri.parse(t.uri));
        OutputStream o = new FileOutputStream(copy);
        byte[] b = new byte[65536];
        long size = 0;
        int n;
        while ((n = in.read(b)) > 0) {
            digest.update(b, 0, n);
            o.write(b, 0, n);
            size += n;
        }
        in.close();
        o.close();
        StringBuilder hex = new StringBuilder();
        for (byte x : digest.digest()) hex.append(String.format("%02x", x));
        report("size", size);
        report("sha256", hex);
        report("mime", t.mime);
        report("title", t.title);
        return hex.toString();
    }
}
