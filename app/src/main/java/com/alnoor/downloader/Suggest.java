package com.alnoor.downloader;

import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Recent searches and as-you-type suggestions under a search box. GPL-3.0. */
final class Suggest {
    private static final int RECENT = 4;
    private final MainActivity a;
    private final EditText field;
    private final ScrollView panel;
    private final LinearLayout list;
    private final Handler handler = new Handler();
    private final boolean alwaysRecent;     // show recent searches while the box is empty
    private Runnable pending;

    /**
     * The returned view is laid over the normal content and hides itself when it has nothing to show.
     */
    static View attach(MainActivity a, EditText field, boolean alwaysRecent) {
        return new Suggest(a, field, alwaysRecent).panel;
    }

    private Suggest(MainActivity activity, EditText box, boolean always) {
        a = activity;
        field = box;
        alwaysRecent = always;
        panel = new ScrollView(a);
        panel.setBackgroundColor(Ui.CARD);
        list = Ui.column(a);
        panel.addView(list);
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            public void afterTextChanged(Editable s) {
                changed(s.toString().trim());
            }
        });
        if (alwaysRecent) changed(field.getText().toString().trim());
        else panel.setVisibility(View.GONE);
    }

    static List<String> recent(MainActivity a) {
        List<String> list = new ArrayList<String>();
        for (String s : Task.prefs(a).getString("recent", "").split("\n")) if (s.length() > 0) list.add(s);
        return list;
    }

    static void remember(MainActivity a, String words) {
        words = words.replace('\n', ' ').trim();
        if (words.length() == 0 || words.startsWith("http")) return;
        List<String> list = recent(a);
        list.remove(words);
        list.add(0, words);
        while (list.size() > RECENT) list.remove(list.size() - 1);
        Task.prefs(a).edit().putString("recent", android.text.TextUtils.join("\n", list)).apply();
    }

    static void forget(MainActivity a, String words) {
        List<String> list = recent(a);
        list.remove(words);
        Task.prefs(a).edit().putString("recent", android.text.TextUtils.join("\n", list)).apply();
    }

    private void changed(final String typed) {
        if (pending != null) handler.removeCallbacks(pending);
        pending = null;
        if (typed.startsWith("http")) {
            panel.setVisibility(View.GONE);
            return;
        }
        if (typed.length() == 0 && !alwaysRecent) {
            panel.setVisibility(View.GONE);
            return;
        }
        fill(typed, new ArrayList<String>());
        if (typed.length() == 0) return;
        pending = new Runnable() {
            public void run() {
                new Thread() {
                    @Override
                    public void run() {
                        try {
                            final List<String> words = YouTube.suggest(typed);
                            handler.post(new Runnable() {
                                public void run() {
                                    // Ignore an answer for text that has since changed.
                                    if (field.getText().toString().trim().equals(typed)) fill(typed, words);
                                }
                            });
                        } catch (Exception ignored) {
                            // No suggestions is fine; searching still works.
                        }
                    }
                }.start();
            }
        };
        handler.postDelayed(pending, 200);
    }

    private void fill(String typed, List<String> suggestions) {
        list.removeAllViews();
        List<String> history = new ArrayList<String>();
        for (String s : recent(a)) {
            if (s.toLowerCase().startsWith(typed.toLowerCase())) history.add(s);
        }
        if (typed.length() == 0 && !history.isEmpty()) {
            TextView title = Ui.label(a, "Recent searches", 13, Ui.TEXT, true);
            list.addView(title, Ui.margin(a, 16, 12, 16, 4));
        }
        for (String s : history) row(s, R.drawable.i_history);
        for (String s : suggestions) if (!history.contains(s)) row(s, R.drawable.i_search);
        if (typed.length() == 0 && !history.isEmpty()) {
            TextView clear = Ui.label(a, "Clear recent searches", 12, Ui.ACCENT, true);
            clear.setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
            Ui.click(clear, new Runnable() {
                public void run() {
                    Task.prefs(a).edit().remove("recent").apply();
                    changed("");
                }
            });
            list.addView(clear);
        }
        panel.setVisibility(list.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void row(final String words, int icon) {
        LinearLayout row = Ui.row(a);
        row.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 6), 0);
        row.addView(Ui.icon(a, icon, Ui.GREY), new LinearLayout.LayoutParams(Ui.dp(a, 18), Ui.dp(a, 18)));
        TextView t = Ui.label(a, words, 14, Ui.TEXT, false);
        t.setSingleLine(true);
        t.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 12));
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView put = Ui.label(a, "\u2196", 20, Ui.GREY, false);     // copy into the box to keep typing
        put.setPadding(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6));
        Ui.click(put, new Runnable() {
            public void run() {
                field.setText(words + " ");
                field.setSelection(field.length());
                field.requestFocus();
            }
        });
        row.addView(put);
        Ui.click(row, new Runnable() {
            public void run() {
                a.submit(words);
            }
        });
        list.addView(row);
    }
}
