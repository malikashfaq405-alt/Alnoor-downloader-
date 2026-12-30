package com.alnoor.downloader;

import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;

/** The Home tab: link box, search options, shortcuts and the latest downloads. GPL-3.0. */
final class Home {
    private final MainActivity a;
    private LinearLayout downloads;
    private String shown = "";

    Home(MainActivity activity) {
        a = activity;
    }

    private int dp(int v) {
        return Ui.dp(a, v);
    }

    private static boolean isSearch(String text) {
        text = text.trim();
        return text.length() > 0 && !MainActivity.LINK.matcher(text).find()
                && !(text.indexOf(' ') < 0 && text.matches("(?i).*\\.[a-z]{2,}(/.*)?"));
    }

    View view(final EditText input) {
        LinearLayout page = Ui.column(a);
        page.addView(a.header("Save videos and music"));

        LinearLayout top = Ui.column(a);
        top.setBackgroundColor(Ui.CARD);
        top.setPadding(dp(16), dp(4), dp(16), dp(12));
        LinearLayout field = Ui.row(a);
        field.setBackground(Ui.shape(a, Ui.FIELD, 10, Ui.LINE));
        field.setPadding(dp(12), 0, 0, 0);
        field.addView(Ui.icon(a, R.drawable.i_search, Ui.GREY), new LinearLayout.LayoutParams(dp(20), dp(20)));
        input.setHint("Paste a link or search YouTube");
        input.setHintTextColor(Ui.GREY);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        Ui.cap(input, 15);
        input.setBackgroundColor(0);
        input.setPadding(dp(10), 0, 0, 0);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                a.submit(input.getText().toString());
                return true;
            }
        });
        field.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1));
        final View clear = Ui.tap(a, R.drawable.i_close, Ui.GREY, "Clear", new Runnable() {
            public void run() {
                input.setText("");
            }
        });
        clear.setVisibility(input.length() > 0 ? View.VISIBLE : View.INVISIBLE);
        field.addView(clear);
        top.addView(field);

        LinearLayout buttons = Ui.row(a);
        TextView paste = Ui.button(a, "Smart Paste", false, new Runnable() {
            public void run() {
                String clip = a.clipboard();
                if (clip == null) {
                    a.toast("Clipboard is empty. Copy a link first.");
                    return;
                }
                Matcher m = MainActivity.LINK.matcher(clip);
                if (m.find()) {                     // a link: go straight to the download options
                    input.setText(m.group());
                    a.submit(m.group());
                } else {
                    input.setText(clip);
                    input.setSelection(input.length());
                    a.toast("No link found. Pasted as search text.");
                }
            }
        });
        paste.setCompoundDrawablesWithIntrinsicBounds(R.drawable.i_clipboard, 0, 0, 0);
        paste.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        paste.setCompoundDrawablePadding(dp(8));
        paste.setPadding(dp(10), 0, dp(8), 0);
        Ui.cap(paste, 15);
        buttons.addView(paste, new LinearLayout.LayoutParams(0, dp(48), 1));
        final TextView go = Ui.button(a, isSearch(input.getText().toString()) ? "Search" : "Download", true,
                new Runnable() {
                    public void run() {
                        a.submit(input.getText().toString());
                    }
                });
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(0, dp(48), 1);
        gp.leftMargin = dp(8);
        buttons.addView(go, gp);
        top.addView(buttons, Ui.margin(a, 0, 8, 0, 0));
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            public void afterTextChanged(Editable s) {
                go.setText(isSearch(s.toString()) ? "Search" : "Download");
                clear.setVisibility(s.length() > 0 ? View.VISIBLE : View.INVISIBLE);
            }
        });
        page.addView(top);

        ScrollView scroll = new ScrollView(a);
        LinearLayout body = Ui.column(a);
        body.setPadding(dp(16), dp(4), dp(16), dp(20));
        scroll.addView(body);
        if (a.offline) a.offlineCard(body);

        body.addView(Ui.section(a, "Search for", null, null));
        body.addView(chips(input, new String[]{"All videos", "Playlists"}, a.playlists ? 1 : 0, new MainActivity.Pick() {
            public void on(int which) {
                a.playlists = which == 1;
                a.keepInput();
                String words = a.input() == null ? "" : a.input().getText().toString();
                if (isSearch(words)) a.submit(words);
            }
        }));
        body.addView(Ui.section(a, "Download options", null, null));
        body.addView(chips(input, new String[]{"All", "Video", "Audio"}, a.filter,
                new MainActivity.Pick() {
                    public void on(int which) {
                        a.filter = which;
                        a.keepInput();
                    }
                }));

        body.addView(Ui.section(a, "Shortcuts", null, null));
        LinearLayout sites = Ui.row(a);
        String[] names = {"Browser", "YouTube", "Facebook", "Instagram", "TikTok"};
        String[] marks = {null, "YT", "FB", "IG", "TT"};
        final String[] addresses = {null, "https://m.youtube.com", "https://m.facebook.com/watch",
                "https://www.instagram.com", "https://www.tiktok.com"};
        for (int i = 0; i < names.length; i++) {
            final String site = addresses[i];
            LinearLayout tile = Ui.column(a);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setPadding(0, dp(6), 0, dp(6));
            View mark;
            if (marks[i] == null) {
                ImageView globe = Ui.icon(a, R.drawable.i_globe, Ui.ACCENT);
                globe.setPadding(dp(12), dp(12), dp(12), dp(12));
                mark = globe;
            } else {
                TextView letters = Ui.label(a, marks[i], 14, Ui.ACCENT, true);
                letters.setGravity(Gravity.CENTER);
                mark = letters;
            }
            mark.setBackground(Ui.shape(a, Ui.CARD, 12, Ui.LINE));
            tile.addView(mark, new LinearLayout.LayoutParams(dp(48), dp(48)));
            TextView label = Ui.label(a, names[i], 11, Ui.GREY, false);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            Ui.cap(label, 11);
            tile.addView(label, Ui.margin(a, 0, 4, 0, 0));
            Ui.click(tile, new Runnable() {
                public void run() {
                    a.browse(site);
                }
            });
            sites.addView(tile, new LinearLayout.LayoutParams(0, -2, 1));
        }
        body.addView(sites);

        downloads = Ui.column(a);
        body.addView(downloads);

        List<String> recent = Suggest.recent(a);
        if (!recent.isEmpty()) {
            body.addView(Ui.section(a, "Recent searches", "Clear", new Runnable() {
                public void run() {
                    Task.prefs(a).edit().remove("recent").apply();
                    a.keepInput();
                }
            }));
            for (final String words : recent) {
                TextView row = Ui.label(a, words, 14, Ui.TEXT, false);
                row.setSingleLine(true);
                row.setEllipsize(TextUtils.TruncateAt.END);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), 0, dp(4), 0);
                row.setCompoundDrawablesWithIntrinsicBounds(R.drawable.i_history, 0, 0, 0);
                row.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Ui.GREY));
                row.setCompoundDrawablePadding(dp(12));
                Ui.click(row, new Runnable() {
                    public void run() {
                        a.submit(words);
                    }
                });
                body.addView(row, new LinearLayout.LayoutParams(-1, dp(48)));
            }
        }

        FrameLayout area = new FrameLayout(a);
        area.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        if (!a.offline) area.addView(Suggest.attach(a, input, false, true), new FrameLayout.LayoutParams(-1, -2));
        page.addView(area, new LinearLayout.LayoutParams(-1, 0, 1));
        tick(true);
        return page;
    }

    private View chips(final EditText input, String[] names, int chosen, final MainActivity.Pick pick) {
        HorizontalScrollView scroller = new HorizontalScrollView(a);
        scroller.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(a);
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            row.addView(Ui.chip(a, names[i], i == chosen, new Runnable() {
                public void run() {
                    pick.on(index);
                }
            }), Ui.wrap(a, i == 0 ? 0 : 8));
        }
        scroller.addView(row);
        return scroller;
    }

    /** Keeps "Active" and "Recent downloads" up to date without rebuilding the page. */
    void tick(boolean force) {
        if (downloads == null) return;
        String now = a.taskState();
        if (!force && now.equals(shown)) return;
        shown = now;
        downloads.removeAllViews();
        List<Task> open = new ArrayList<Task>(), done = new ArrayList<Task>();
        for (Task t : Task.snapshot(a)) (t.state == Task.DONE ? done : open).add(t);
        if (a.marking) downloads.addView(a.markBar());
        if (!open.isEmpty()) {
            downloads.addView(Ui.section(a, "Active downloads (" + open.size() + ")", "See all", seeAll()));
            for (int i = 0; i < Math.min(open.size(), 3); i++) {
                downloads.addView(a.taskCard(open.get(i)), Ui.margin(a, 0, 0, 0, 8));
            }
        }
        downloads.addView(Ui.section(a, "Recent downloads", done.isEmpty() ? null : "See all", seeAll()));
        for (int i = 0; i < Math.min(done.size(), 3); i++) {
            downloads.addView(a.taskCard(done.get(i)), Ui.margin(a, 0, 0, 0, 8));
        }
        if (done.isEmpty()) {
            TextView none = Ui.label(a, "Finished downloads will appear here.", 13, Ui.GREY, false);
            none.setGravity(Gravity.CENTER);
            none.setBackground(Ui.shape(a, Ui.CARD, 12, Ui.LINE));
            none.setPadding(dp(12), dp(20), dp(12), dp(20));
            downloads.addView(none);
        }
    }

    private Runnable seeAll() {
        return new Runnable() {
            public void run() {
                a.openDownloads();
            }
        };
    }
}
