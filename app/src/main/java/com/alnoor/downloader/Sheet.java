package com.alnoor.downloader;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The "Download Options" sheet that slides up from the bottom. GPL-3.0. */
final class Sheet {
    interface Choice {
        void on(boolean audio, int height, int bitrate, String label, String title, String image);
    }

    private static final class Option {
        boolean audio;
        int height, bitrate;
        String text, label;
    }

    private static final int[] HEIGHTS = {1080, 720, 480, 360};
    private final Activity a;
    private final Dialog dialog;
    private final LinearLayout body;
    private final TextView heading, start;
    private final List<RadioButton> radios = new ArrayList<RadioButton>();
    private final Choice choice;
    private Option selected;
    private String title, image;
    private boolean keepName;     // a bare media file has no good title of its own

    private Sheet(Activity activity, String name, String picture, Choice then) {
        a = activity;
        title = name;
        image = picture;
        choice = then;
        dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = Ui.column(a);
        GradientDrawable back = new GradientDrawable();
        back.setColor(Ui.CARD);
        float r = Ui.dp(a, 18);
        back.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(back);
        sheet.setPadding(Ui.dp(a, 18), Ui.dp(a, 10), Ui.dp(a, 18), Ui.dp(a, 14));
        View handle = new View(a);
        handle.setBackground(Ui.shape(a, Ui.LINE, 3, 0));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(handle, hp);
        heading = Ui.label(a, "", 16, Ui.TEXT, true);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        sheet.addView(heading, Ui.margin(a, 0, 14, 0, 8));
        ScrollView scroll = new ScrollView(a);
        body = Ui.column(a);
        scroll.addView(body);
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        start = Ui.button(a, "Download Now", true, new Runnable() {
            public void run() {
                if (selected == null) return;
                dialog.dismiss();
                // Remembered, so that next time the same is already ticked.
                android.content.SharedPreferences.Editor keep = Task.prefs(a).edit()
                        .putBoolean("lastAudio", selected.audio);
                if (selected.audio) keep.putInt("lastBitrate", selected.bitrate);
                else if (selected.height > 0) keep.putInt("lastHeight", selected.height);
                keep.apply();
                choice.on(selected.audio, selected.height, selected.bitrate, selected.label, title, image);
            }
        });
        start.setTextSize(15);
        start.setBackground(Ui.shape(a, Ui.FILL, 10, 0));
        sheet.addView(start, new LinearLayout.LayoutParams(-1, Ui.dp(a, 48)));
        dialog.setContentView(sheet);
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setGravity(Gravity.BOTTOM);
        w.setWindowAnimations(android.R.style.Animation_InputMethod);   // slides up
        dialog.show();
        if (a instanceof MainActivity) ((MainActivity) a).track(dialog);
        w.setLayout(-1, (int) (a.getResources().getDisplayMetrics().heightPixels * 0.72f));
        heading.setText("Download Options - " + title);
    }

    /** For one video: usable at once, then updated with the qualities and sizes that really exist. */
    static void forVideo(final Activity a, final String url, String name, final String picture,
                         final Browser.Page from, Choice then) {
        final Sheet s = new Sheet(a, name, picture, then);
        // Closed without pressing Download: the look-up is no longer needed.
        s.dialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
            public void onCancel(android.content.DialogInterface d) {
                YtDl.cancelInfo(url);
            }
        });
        s.keepName = from != null && from.name != null;
        s.options(s.generic());
        s.note("Checking exact sizes... you can download right away.", Ui.GREY);
        final Handler handler = new Handler();
        new Thread() {
            @Override
            public void run() {
                JSONObject result = null;
                String error = "";
                try {
                    result = new JSONObject(YtDl.info(a.getApplicationContext(), url, from));
                } catch (Exception e) {
                    error = String.valueOf(e.getMessage());
                }
                final JSONObject info = result;
                final String problem = error;
                handler.post(new Runnable() {
                    public void run() {
                        if (!s.dialog.isShowing() || a.isFinishing()) return;
                        if (info == null) s.fail(problem);
                        else s.show(info);
                    }
                });
            }
        }.start();
    }

    private List<Option> generic() {
        List<Option> list = new ArrayList<Option>();
        list.add(audio(320, 0));
        list.add(audio(192, 0));
        for (int h : HEIGHTS) list.add(video(h, 0));
        return list;
    }

    private void note(String text, int color) {
        TextView t = Ui.label(a, text, 12, color, false);
        body.addView(t, 0, Ui.margin(a, 0, 0, 0, 0));
    }

    /** For several videos at once: one quality for all, sizes are not looked up. */
    static void forMany(Activity a, int count, Choice then) {
        Sheet s = new Sheet(a, count == 1 ? "1 video" : count + " videos", "", then);
        s.options(s.generic());
    }

    private void fail(String problem) {
        if (problem.contains("Unsupported URL") || problem.contains("not a valid URL")) {
            body.removeAllViews();
            note("Invalid link. Please paste a valid video or audio URL.", Ui.RED);
            selected = null;
            start.setVisibility(View.GONE);
            return;
        }
        body.removeViewAt(0);
        note(Ui.online(a) ? "Sizes could not be checked. You can still try: " + problem
                : "No Internet Connection. Please check your network and try again.", Ui.RED);
    }

    private static Option audio(int kbps, long duration) {
        Option o = new Option();
        o.audio = true;
        o.bitrate = kbps;
        o.label = "MP3 " + kbps + "kbps";
        o.text = "MP3 Audio (" + kbps + "kbps)" + (duration > 0 ? "  \u2022  " + Ui.size(duration * kbps * 125) : "");
        return o;
    }

    private static Option video(int height, long bytes) {
        Option o = new Option();
        o.height = height;
        o.label = height > 0 ? height + "p" : "Video";
        String name = height == 1080 ? "1080p Full HD" : height == 720 ? "720p HD" : height == 480 ? "480p SD"
                : height > 0 ? height + "p" : "Original quality";
        o.text = name + (bytes > 0 ? "  \u2022  " + Ui.size(bytes) : "");
        return o;
    }

    private static long bytes(JSONObject f, long duration) {
        double n = f.optDouble("filesize", 0);
        if (!(n > 0)) n = f.optDouble("filesize_approx", 0);
        if (!(n > 0)) n = f.optDouble("tbr", 0) * 125 * duration;
        return n > 0 ? (long) n : 0;
    }

    private void show(JSONObject info) {
        if (!keepName) title = info.optString("title", title);
        heading.setText("Download Options - " + title);
        if (image.length() == 0 && !info.isNull("thumbnail")) image = info.optString("thumbnail");
        long duration = (long) info.optDouble("duration", 0);
        JSONArray formats = info.optJSONArray("formats");
        long sound = 0;
        if (formats != null) for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if ("none".equals(f.optString("vcodec")) && "m4a".equals(f.optString("ext"))) {
                sound = Math.max(sound, bytes(f, duration));
            }
        }
        List<Option> list = new ArrayList<Option>();
        list.add(audio(320, duration));
        list.add(audio(192, duration));
        boolean picture = formats == null;
        if (formats != null) for (int i = 0; i < formats.length(); i++) {
            picture |= !"none".equals(formats.optJSONObject(i).optString("vcodec"));
        }
        if (picture) {
            int before = list.size();
            // Each button shows a height that the source really has.
            for (int h : HEIGHTS) {
                long best = -1;
                if (formats != null) for (int i = 0; i < formats.length(); i++) {
                    JSONObject f = formats.optJSONObject(i);
                    int w = f.optInt("width"), tall = f.optInt("height");
                    int res = w > 0 && tall > 0 ? Math.min(w, tall) : tall;
                    if (res != h || "none".equals(f.optString("vcodec"))) continue;
                    long total = bytes(f, duration);
                    if (total > 0 && "none".equals(f.optString("acodec"))) total += sound;
                    boolean h264 = f.optString("vcodec").startsWith("avc");
                    if (best < 0 || h264) best = total;
                }
                if (best >= 0) list.add(video(h, best));
            }
            if (list.size() == before) list.add(video(0, bytes(info, duration)));
        }
        options(list);
    }

    private void options(List<Option> list) {
        body.removeAllViews();
        radios.clear();
        start.setAlpha(1f);
        String section = "";
        // What was picked in this sheet, or else the last time something was downloaded.
        boolean sound = selected != null ? selected.audio : Task.prefs(a).getBoolean("lastAudio", true);
        int height = selected != null ? selected.height : Task.prefs(a).getInt("lastHeight", 720);
        int bitrate = selected != null ? selected.bitrate : Task.prefs(a).getInt("lastBitrate", 320);
        selected = null;
        Option wanted = closest(list, sound, sound ? bitrate : height);
        for (final Option o : list) {
            String name = o.audio ? "Audio (MP3)" : "Video (MP4)";
            if (!name.equals(section)) {
                section = name;
                body.addView(Ui.label(a, name, 14, Ui.TEXT, true), Ui.margin(a, 0, 10, 0, 4));
            }
            LinearLayout row = Ui.row(a);
            row.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
            row.addView(Ui.icon(a, o.audio ? R.drawable.i_music : R.drawable.i_playbox, Ui.GREY),
                    new LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20)));
            TextView t = Ui.label(a, o.text, 14, Ui.TEXT, false);
            t.setPadding(Ui.dp(a, 10), 0, 0, 0);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            final RadioButton radio = new RadioButton(a);
            radio.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            radio.setClickable(false);
            radios.add(radio);
            row.addView(radio);
            Ui.click(row, new Runnable() {
                public void run() {
                    select(o, radio);
                }
            });
            body.addView(row);
            if (o == wanted) select(o, radio);
        }
    }

    /** The same choice if it is offered, else the nearest below it, else the nearest of that kind. */
    private static Option closest(List<Option> list, boolean audio, int value) {
        Option best = null;
        int score = Integer.MAX_VALUE;
        for (Option o : list) {
            if (o.audio != audio) continue;
            int v = audio ? o.bitrate : o.height;
            int far = v <= value ? value - v : 10000 + v - value;
            if (far < score) {
                best = o;
                score = far;
            }
        }
        return best != null ? best : list.get(0);
    }

    private void select(Option o, RadioButton radio) {
        selected = o;
        for (RadioButton r : radios) r.setChecked(r == radio);
    }
}
