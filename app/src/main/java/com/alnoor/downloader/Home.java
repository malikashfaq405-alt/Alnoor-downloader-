package com.alnoor.downloader;

import android.text.TextUtils;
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

import java.util.List;

/** The Home tab: shortcuts, the search box and recent searches. GPL-3.0. */
final class Home {
    private final MainActivity a;

    Home(MainActivity activity) {
        a = activity;
    }

    private int dp(int v) {
        return Ui.dp(a, v);
    }

    View view(final EditText input) {
        LinearLayout page = Ui.column(a);
        page.setBackgroundColor(Ui.CARD);
        page.addView(a.header("Save videos and music"));
        LinearLayout field = Ui.row(a);
        field.setBackground(Ui.shape(a, Ui.FIELD, 28, Ui.LINE));
        field.setPadding(dp(18), 0, dp(4), 0);
        field.addView(Ui.icon(a, R.drawable.i_search, Ui.TEXT), new LinearLayout.LayoutParams(dp(26), dp(26)));
        input.setHint("Search here...");
        input.setHintTextColor(Ui.GREY);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(16);
        input.setSingleLine(true);
        Ui.cap(input, 18);
        input.setBackgroundColor(0);
        input.setPadding(dp(14), 0, 0, 0);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                a.submit(input.getText().toString());
                return true;
            }
        });
        field.addView(input, new LinearLayout.LayoutParams(0, dp(54), 1));
        field.addView(Ui.tap(a, R.drawable.i_close, Ui.TEXT, "Clear text", new Runnable() {
            public void run() {
                input.setText("");
            }
        }));
        ScrollView scroll = new ScrollView(a);
        LinearLayout body = Ui.column(a);
        body.setPadding(0, 0, 0, dp(16));
        scroll.addView(body);
        // Everything under the header scrolls, so a short screen (landscape) can reach it all.
        body.addView(shortcuts());
        body.addView(field, Ui.margin(a, 16, 6, 16, 0));
        if (!a.offline) body.addView(Suggest.attach(a, input, false), Ui.margin(a, 0, 4, 0, 0));
        LinearLayout rest = Ui.column(a);
        rest.setPadding(dp(16), dp(10), dp(16), 0);
        body.addView(rest);

        LinearLayout go = Ui.row(a);
        go.setGravity(Gravity.CENTER);
        go.setBackground(Ui.shape(a, Ui.FILL, 32, 0));
        go.addView(Ui.icon(a, R.drawable.i_search, 0xFFFFFFFF), new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView word = Ui.label(a, "Search", 20, 0xFFFFFFFF, true);
        word.setPadding(dp(18), 0, 0, 0);
        Ui.cap(word, 22);
        go.addView(word);
        go.setContentDescription("Search button");
        Ui.click(go, new Runnable() {
            public void run() {
                a.submit(input.getText().toString());
            }
        });
        rest.addView(go, new LinearLayout.LayoutParams(-1, dp(58)));

        if (a.offline) a.offlineCard(rest);
        recent(rest);

        if (!a.offline) {
            ImageView art = new ImageView(a);
            art.setImageResource(R.drawable.art_search);
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            rest.addView(art, Ui.margin(a, 0, 14, 0, 0));
            art.getLayoutParams().height = dp(132);
            TextView title = Ui.label(a, "Search for your favorite videos", 17, Ui.TEXT, true);
            title.setGravity(Gravity.CENTER);
            rest.addView(title, Ui.margin(a, 0, 10, 0, 4));
            TextView more = Ui.label(a, "Find and download videos and playlists\nfrom multiple platforms", 14,
                    Ui.GREY, true);
            more.setGravity(Gravity.CENTER);
            rest.addView(more);
        }

        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return page;
    }

    private View shortcuts() {
        LinearLayout sites = Ui.row(a);
        sites.setPadding(dp(8), dp(4), dp(8), dp(6));
        String[] names = {"Browser", "YouTube", "Facebook", "Instagram", "TikTok", "More"};
        // Sites are shown by their initials on their colour, not by their trademarks.
        String[] marks = {null, "YT", "FB", "IG", "TT", null};
        int[] colors = {0, 0xFFD50000, 0xFF1464E0, 0xFFC02680, 0xFF111111, 0};
        final String[] addresses = {null, "https://m.youtube.com", "https://m.facebook.com/watch",
                "https://www.instagram.com", "https://www.tiktok.com", null};
        int wide = a.getResources().getConfiguration().screenWidthDp;
        int round = wide < 360 ? 44 : 50;
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            LinearLayout tile = Ui.column(a);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setPadding(0, dp(4), 0, dp(4));
            FrameLayout circle = new FrameLayout(a);
            circle.setBackground(Ui.shape(a, Ui.CARD, round / 2, Ui.LINE));
            circle.setElevation(dp(1));
            if (marks[i] != null) {
                TextView letters = Ui.label(a, marks[i], 13, 0xFFFFFFFF, true);
                letters.setGravity(Gravity.CENTER);
                letters.setBackground(Ui.shape(a, colors[i], 9, 0));
                Ui.cap(letters, 14);
                circle.addView(letters, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
            } else {
                circle.addView(Ui.icon(a, i == 0 ? R.drawable.i_globe : R.drawable.i_grid,
                        i == 0 ? Ui.GREEN : Ui.TEXT), new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
            }
            tile.addView(circle, new LinearLayout.LayoutParams(dp(round), dp(round)));
            TextView label = Ui.label(a, names[i], 11, Ui.TEXT, true);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            Ui.cap(label, wide < 360 ? 10 : 11);
            tile.addView(label, Ui.margin(a, 0, 5, 0, 0));
            Ui.click(tile, new Runnable() {
                public void run() {
                    if (index == 5) more();
                    else a.browse(addresses[index]);
                }
            });
            sites.addView(tile, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return sites;
    }

    private void more() {
        a.choose("More", new String[]{"Paste link", "Open a website"}, new MainActivity.Pick() {
            public void on(int which) {
                if (which == 1) {
                    a.ask("Website address", "", new MainActivity.Text() {
                        public void on(String value) {
                            if (value.length() == 0) return;
                            a.browse(value.matches("(?i)https?://.*") ? value : "https://" + value);
                        }
                    });
                    return;
                }
                String clip = a.clipboard();
                if (clip == null) {
                    a.toast("Clipboard is empty. Copy a link first.");
                    return;
                }
                java.util.regex.Matcher m = MainActivity.LINK.matcher(clip);
                if (m.find()) a.submit(m.group());      // straight to the download options
                else if (a.input() != null) {
                    a.input().setText(clip);
                    a.input().setSelection(a.input().length());
                    a.toast("No link found. Pasted as search text.");
                }
            }
        });
    }

    private void recent(LinearLayout body) {
        List<String> recent = Suggest.recent(a);
        if (recent.isEmpty()) return;
        LinearLayout title = Ui.row(a);
        title.addView(Ui.icon(a, R.drawable.i_clock, Ui.TEXT), new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView words = Ui.label(a, "Recent Searches", 15, Ui.TEXT, true);
        words.setPadding(dp(10), 0, 0, 0);
        title.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        title.addView(Ui.text(a, "Clear All", Ui.GREEN, new Runnable() {
            public void run() {
                Task.prefs(a).edit().remove("recent").apply();
                a.redraw();
            }
        }));
        body.addView(title, Ui.margin(a, 0, 6, 0, 0));
        HorizontalScrollView scroller = new HorizontalScrollView(a);
        scroller.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(a);
        scroller.addView(row);
        body.addView(scroller, Ui.margin(a, 0, 0, 0, 4));
        for (int i = 0; i < recent.size(); i++) {
            final String search = recent.get(i);
            LinearLayout chip = Ui.row(a);
            chip.setBackground(Ui.shape(a, Ui.TINT, 22, 0));
            chip.setPadding(dp(12), 0, 0, 0);
            chip.addView(Ui.icon(a, R.drawable.i_clock, Ui.TEXT), new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView t = Ui.label(a, search, 13, Ui.TEXT, true);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(dp(8), 0, 0, 0);
            t.setMaxWidth(dp(150));
            chip.addView(t);
            ImageView remove = Ui.tap(a, R.drawable.i_close, Ui.TEXT, "Remove " + search, new Runnable() {
                public void run() {
                    Suggest.forget(a, search);
                    a.redraw();
                }
            });
            remove.setPadding(dp(10), dp(13), dp(12), dp(13));
            chip.addView(remove, new LinearLayout.LayoutParams(dp(38), dp(44)));
            Ui.click(chip, new Runnable() {
                public void run() {
                    a.submit(search);
                }
            });
            row.addView(chip, Ui.wrap(a, i == 0 ? 0 : 10));
        }
    }
}
