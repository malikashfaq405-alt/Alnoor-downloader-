package com.alnoor.downloader;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Handler;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The search screen: videos and playlists together ("All") or playlists only. What was found stays,
 * also after the app is closed, until it is closed here or replaced by a new search. GPL-3.0.
 */
final class Finder {
    private static final int PAGE = 30, ALL = 0, LISTS = 1, MOST = 200;
    private static final String FILE = "search.json";

    /** What one of the two tabs shows. */
    private static final class Page {
        final List<YouTube.Video> videos = new ArrayList<YouTube.Video>();
        String next, message = "";
        boolean loading, more;
        int limit = PAGE, scroll, top, request;
    }

    /** One search, or one opened playlist with the search it was opened from. */
    private static final class Session {
        String query, title;
        final Page[] pages = {new Page(), new Page()};
        int tab;
        boolean selecting;
        /** What has been ticked, by id, in the order it was ticked. */
        final LinkedHashMap<String, YouTube.Video> chosen = new LinkedHashMap<String, YouTube.Video>();
        Session parent;

        boolean playlist() {
            return query.startsWith("http");
        }
    }

    private final MainActivity a;
    private final Handler handler = new Handler();
    private Session now;
    private ListView scroll;
    private Ui.Rows<YouTube.Video> adapter;
    private FrameLayout barSlot;
    private Session scrollOf;
    private int scrollTab;

    Finder(MainActivity activity) {
        a = activity;
        restore();
    }

    private int dp(int v) {
        return Ui.dp(a, v);
    }

    /** True while there are results to come back to. */
    boolean has() {
        return now != null;
    }

    void search(String words) {
        Session s = new Session();
        s.query = words;
        s.title = words;
        if (s.playlist()) s.title = "Playlist";
        Suggest.remember(a, words);
        start(s);
    }

    private void openPlaylist(YouTube.Video v) {
        remember();
        Session s = new Session();
        // A "Mix" has no playlist page of its own: it is opened from its first video.
        s.query = v.id.startsWith("RD") && v.id.length() == 13
                ? "https://www.youtube.com/watch?v=" + v.id.substring(2) + "&list=" + v.id
                : "https://www.youtube.com/playlist?list=" + v.id;
        s.title = v.title;
        s.parent = now;
        start(s);
    }

    private void start(Session s) {
        now = s;
        a.offline = !Ui.online(a);
        a.showResults();
        if (!a.offline) load(s, s.tab);
        save();
    }

    /** One step back: out of choosing, then out of a playlist. False when the results can be closed. */
    boolean back() {
        if (now == null) return false;
        if (now.selecting) {
            stopSelecting();
            return true;
        }
        if (now.parent != null) {
            now = now.parent;
            scroll = null;
            a.redraw();
            save();
            return true;
        }
        return false;
    }

    /** The user is done with these results. */
    void close() {
        now = null;
        scroll = null;
        new File(a.getFilesDir(), FILE).delete();
    }

    void retry() {
        if (now != null) load(now, now.tab);
    }

    private void stopSelecting() {
        now.selecting = false;
        now.chosen.clear();
        ticked();
    }

    /** Notes how far down the list is, before it is taken off the screen. */
    void remember() {
        notePlace();
        scroll = null;
    }

    private void notePlace() {
        if (scroll == null || scrollOf == null) return;
        Page page = scrollOf.pages[scrollTab];
        page.scroll = scroll.getFirstVisiblePosition();
        View first = scroll.getChildAt(0);
        page.top = first == null ? 0 : first.getTop() - scroll.getPaddingTop();
    }

    /** A tick changes only the rows and the bar under them, not the whole screen. */
    private void ticked() {
        if (!a.showingResults() || adapter == null) return;
        barSlot.removeAllViews();
        if (now.selecting) barSlot.addView(selectionBar());
        adapter.notifyDataSetChanged();
    }

    private void redraw() {
        if (a.showingResults()) a.redraw();
    }

    // ------------------------------------------------------------------ loading

    private void load(final Session s, final int tab) {
        final Page page = s.pages[tab];
        final int mine = ++page.request;
        final String words = s.query;
        final boolean adding = !page.videos.isEmpty();
        final String token = adding ? page.next : null;
        final int wanted = page.limit;
        final Context app = a.getApplicationContext();
        page.loading = true;
        page.message = adding ? "Loading more..." : "Searching...";
        redraw();
        new Thread() {
            @Override
            public void run() {
                YouTube.Results result = null;
                boolean whole = false;      // true when the result replaces the list
                String problem = null;
                if (!words.startsWith("http") && (!adding || token != null)) {
                    try {
                        result = tab == ALL && !adding ? everything(words) : YouTube.search(words, token, tab == LISTS);
                        if (result.videos.isEmpty()) result = null;
                    } catch (Exception e) {
                        result = null;
                    }
                }
                if (result == null && tab == LISTS && !words.startsWith("http")) {
                    if (adding) result = new YouTube.Results();
                    else problem = "No playlists found. Check your internet or look under All.";
                } else if (result == null) {
                    try {
                        result = slowList(app, words, wanted);
                        whole = true;
                    } catch (Exception e) {
                        problem = "Search failed. " + YtDl.reason(e);
                    }
                }
                final YouTube.Results found = result;
                final boolean replace = whole;
                final String error = problem;
                handler.post(new Runnable() {
                    public void run() {
                        if (mine != page.request) return;
                        page.loading = false;
                        if (error == null) {
                            if (replace) page.videos.clear();
                            Set<String> have = new HashSet<String>();
                            for (YouTube.Video v : page.videos) have.add(v.id);
                            for (YouTube.Video v : found.videos) if (have.add(v.id)) page.videos.add(v);
                            page.next = found.next;
                            page.more = replace ? found.videos.size() >= wanted - 2 : found.next != null;
                            page.message = page.videos.isEmpty() ? "Nothing found." : "";
                        } else {
                            page.message = error;
                            a.offline = !Ui.online(a);
                        }
                        if (now != s) return;
                        remember();
                        redraw();
                        save();
                    }
                });
            }
        }.start();
    }

    /** The first "All" page: videos, with playlists among them. */
    private static YouTube.Results everything(final String words) throws Exception {
        final YouTube.Results[] lists = new YouTube.Results[1];
        Thread other = new Thread() {
            @Override
            public void run() {
                try {
                    lists[0] = YouTube.search(words, null, true);
                } catch (Exception ignored) {
                    // the videos are still worth showing
                }
            }
        };
        other.start();
        YouTube.Results found = YouTube.search(words, null, false);
        other.join();
        if (lists[0] == null) return found;
        Set<String> have = new HashSet<String>();
        for (YouTube.Video v : found.videos) have.add(v.id);
        int at = 3, added = 0;          // one playlist after every few videos
        for (YouTube.Video v : lists[0].videos) {
            if (added == 8 || !have.add(v.id)) continue;
            found.videos.add(Math.min(at, found.videos.size()), v);
            at += 5;
            added++;
        }
        return found;
    }

    private static YouTube.Results slowList(Context c, String words, int wanted) throws Exception {
        String target = words.startsWith("http") ? words : "ytsearch" + wanted + ":" + words;
        JSONArray entries = new JSONObject(YtDl.list(c, target, wanted)).getJSONArray("entries");
        YouTube.Results result = new YouTube.Results();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject e = entries.getJSONObject(i);
            String id = e.optString("id");
            if (!id.matches("[\\w-]{11}")) continue;     // channels and playlists
            YouTube.Video v = new YouTube.Video();
            v.id = id;
            v.title = e.optString("title", "YouTube video");
            v.image = "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg";
            long seconds = (long) e.optDouble("duration", 0);
            v.length = seconds > 0 ? Ui.time(seconds) : "";
            String who = e.isNull("channel") ? "" : e.optString("channel");
            double views = e.optDouble("view_count", 0);
            v.info = who + (views > 0 ? (who.length() > 0 ? " \u2022 " : "") + shortNumber(views) + " views" : "");
            result.videos.add(v);
        }
        return result;
    }

    private static String shortNumber(double n) {
        if (n >= 1e9) return String.format(Locale.US, "%.1fB", n / 1e9);
        if (n >= 1e6) return String.format(Locale.US, "%.1fM", n / 1e6);
        if (n >= 1e3) return String.format(Locale.US, "%.0fK", n / 1e3);
        return String.valueOf((long) n);
    }

    // ------------------------------------------------------------------ the screen

    View view() {
        final Session s = now;
        final Page page = s.pages[s.tab];
        LinearLayout screen = Ui.column(a);
        screen.setBackgroundColor(Ui.CARD);

        LinearLayout bar = Ui.row(a);
        bar.setPadding(dp(4), dp(10), dp(12), dp(6));
        bar.addView(Ui.tap(a, R.drawable.i_back, Ui.TEXT, "Back", new Runnable() {
            public void run() {
                a.onBackPressed();
            }
        }));
        LinearLayout field = Ui.row(a);
        field.setBackground(Ui.shape(a, Ui.FIELD, 26, Ui.LINE));
        field.setPadding(dp(14), 0, 0, 0);
        field.addView(Ui.icon(a, R.drawable.i_search, Ui.TEXT), new LinearLayout.LayoutParams(dp(22), dp(22)));
        final EditText input = new EditText(a);
        input.setText(s.title);
        input.setTextSize(16);
        input.setTextColor(Ui.TEXT);
        input.setSingleLine(true);
        input.setBackgroundColor(0);
        input.setPadding(dp(12), 0, 0, 0);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                a.submit(input.getText().toString());
                return true;
            }
        });
        field.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1));
        field.addView(Ui.tap(a, R.drawable.i_close, Ui.TEXT, "Clear text", new Runnable() {
            public void run() {
                input.setText("");
                input.requestFocus();
            }
        }));
        bar.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        screen.addView(bar);
        a.setInput(input);

        if (!s.playlist()) {
            LinearLayout tabs = Ui.row(a);
            tabs.setPadding(dp(16), dp(4), dp(16), dp(10));
            tabs.addView(tab("All", R.drawable.i_play, ALL), new LinearLayout.LayoutParams(0, dp(46), 1));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(46), 1);
            p.leftMargin = dp(14);
            tabs.addView(tab("Playlists", R.drawable.i_list, LISTS), p);
            screen.addView(tabs);
        }
        View line = new View(a);
        line.setBackgroundColor(Ui.LINE);
        screen.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));

        final ListView list = Ui.list(a);
        list.setPadding(dp(8), dp(4), dp(8), dp(12));
        list.setDivider(new ColorDrawable(Ui.LINE));
        list.setDividerHeight(dp(1));
        list.setFooterDividersEnabled(false);
        LinearLayout foot = Ui.column(a);
        FrameLayout area = new FrameLayout(a);
        area.addView(list, new FrameLayout.LayoutParams(-1, -1));
        area.addView(Suggest.attach(a, input, false), new FrameLayout.LayoutParams(-1, -2));
        screen.addView(area, new LinearLayout.LayoutParams(-1, 0, 1));

        if (a.offline && page.videos.isEmpty()) a.offlineCard(foot);
        if (page.message.length() > 0 && !(a.offline && page.videos.isEmpty())) {
            if (page.loading) foot.addView(new ProgressBar(a), Ui.margin(a, 0, 24, 0, 0));
            TextView t = Ui.label(a, page.message, 13, Ui.GREY, false);
            t.setGravity(Gravity.CENTER);
            foot.addView(t, Ui.margin(a, 0, 10, 0, 0));
        }
        if (page.more && !page.loading && !page.videos.isEmpty()) {
            foot.addView(Ui.button(a, "Load more results", false, new Runnable() {
                public void run() {
                    remember();
                    page.limit += PAGE;
                    load(s, s.tab);
                }
            }), Ui.margin(a, 0, 12, 0, 0));
        }
        list.addFooterView(foot, null, false);
        adapter = new Ui.Rows<YouTube.Video>() {
            @Override
            public View getView(int i, View old, ViewGroup parent) {
                Row row = old != null ? (Row) old.getTag() : new Row();
                row.bind(items.get(i));
                return row.view;
            }
        };
        list.setAdapter(adapter);
        adapter.show(page.videos);
        barSlot = new FrameLayout(a);
        screen.addView(barSlot);
        if (s.selecting) barSlot.addView(selectionBar());
        // Brought back, or a tab, with nothing read yet: read it now.
        if (page.videos.isEmpty() && !page.loading && page.message.length() == 0 && !a.offline) {
            handler.post(new Runnable() {
                public void run() {
                    if (now == s && !page.loading && page.videos.isEmpty()) load(s, s.tab);
                }
            });
        }
        scroll = list;
        scrollOf = s;
        scrollTab = s.tab;
        list.setSelectionFromTop(page.scroll, page.top);
        return screen;
    }

    private View tab(String name, int icon, final int index) {
        boolean on = now.tab == index;
        LinearLayout tab = Ui.row(a);
        tab.setGravity(Gravity.CENTER);
        tab.setBackground(Ui.shape(a, on ? Ui.ACCENT : Ui.TINT, 24, on ? 0 : Ui.LINE));
        int color = on ? (Ui.dark ? Ui.SURFACE : Ui.ON) : Ui.TEXT;
        tab.addView(Ui.icon(a, icon, color), new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = Ui.label(a, name, 15, color, true);
        t.setPadding(dp(10), 0, 0, 0);
        Ui.cap(t, 16);
        tab.addView(t);
        tab.setContentDescription(name + (on ? " results, selected" : " results"));
        Ui.click(tab, new Runnable() {
            public void run() {
                if (now.tab == index) return;
                remember();
                now.tab = index;
                Page page = now.pages[index];
                if (page.videos.isEmpty() && !page.loading && Ui.online(a)) load(now, index);
                else redraw();
                save();
            }
        });
        return tab;
    }

    private static String link(YouTube.Video v) {
        if (!v.playlist) return "https://www.youtube.com/watch?v=" + v.id;
        return v.id.startsWith("RD") && v.id.length() == 13
                ? "https://www.youtube.com/watch?v=" + v.id.substring(2) + "&list=" + v.id
                : "https://www.youtube.com/playlist?list=" + v.id;
    }

    /** One result's views, made once and then filled again for whichever result scrolls into sight. */
    private final class Row {
        final LinearLayout view = Ui.row(a);
        final CheckBox box = new CheckBox(a);
        final ImageView sign = Ui.icon(a, R.drawable.i_list, 0xFFFFFFFF);
        final ImageView picture = new ImageView(a);
        final TextView length = a.durationBadge("");
        final FrameLayout frame = new FrameLayout(a);
        final TextView title, info, chevron;
        final LinearLayout get = Ui.column(a);
        final ImageView more = Ui.icon(a, R.drawable.i_more, Ui.TEXT);

        Row() {
            view.setTag(this);
            view.setPadding(dp(4), dp(8), 0, dp(8));
            box.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
            box.setClickable(false);
            box.setFocusable(false);
            view.addView(box);
            int width = a.getResources().getConfiguration().screenWidthDp < 360 ? 96 : 112;
            sign.setBackground(Ui.shape(a, 0xFF5B2BE0, 8, 0));
            sign.setPadding(dp(7), dp(7), dp(7), dp(7));
            frame.addView(sign, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
            frame.addView(picture, new FrameLayout.LayoutParams(-1, -1));
            FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT | Gravity.BOTTOM);
            corner.setMargins(0, 0, dp(3), dp(3));
            frame.addView(length, corner);
            view.addView(frame, new LinearLayout.LayoutParams(dp(width), dp(width * 9 / 14)));

            LinearLayout texts = Ui.column(a);
            texts.setPadding(dp(10), 0, dp(4), 0);
            title = Ui.label(a, "", 13, Ui.TEXT, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);
            info = Ui.label(a, "", 11, Ui.GREY, false);
            info.setSingleLine(true);
            info.setEllipsize(TextUtils.TruncateAt.END);
            if (width < 112) {
                Ui.cap(title, 13);
                Ui.cap(info, 11);
            }
            texts.addView(info);
            view.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            chevron = Ui.label(a, "\u203A", 22, Ui.TEXT, false);
            view.addView(chevron);

            get.setGravity(Gravity.CENTER_HORIZONTAL);
            get.setPadding(dp(4), 0, 0, 0);
            ImageView arrow = Ui.icon(a, R.drawable.n_download, 0xFFFFFFFF);
            arrow.setBackground(Ui.shape(a, Ui.FILL, 19, 0));
            arrow.setPadding(dp(8), dp(8), dp(8), dp(8));
            get.addView(arrow, new LinearLayout.LayoutParams(dp(38), dp(38)));
            TextView word = Ui.label(a, "Download", 10, Ui.GREEN, true);
            Ui.cap(word, 11);
            get.addView(word, new LinearLayout.LayoutParams(-2, -2));
            view.addView(get);
            more.setPadding(dp(3), dp(13), dp(3), dp(13));
            view.addView(more, new LinearLayout.LayoutParams(dp(26), dp(48)));
        }

        void bind(final YouTube.Video v) {
            final Session s = now;
            boolean ticked = s.chosen.containsKey(v.id);
            boolean mix = v.id.startsWith("RD");
            final boolean tile = v.playlist && !mix;
            view.setBackground(ticked ? Ui.shape(a, Ui.TINT, 12, 0) : null);
            box.setVisibility(s.selecting ? View.VISIBLE : View.GONE);
            box.setChecked(ticked);
            box.jumpDrawablesToCurrentState();      // no animation when the row is used again
            sign.setVisibility(tile ? View.VISIBLE : View.GONE);
            picture.setVisibility(tile ? View.GONE : View.VISIBLE);
            length.setVisibility(!tile && v.length.length() > 0 ? View.VISIBLE : View.GONE);
            length.setText(v.length);
            if (tile) {
                picture.setTag(null);
                frame.setBackground(Ui.shape(a, Ui.TINT, 10, 0));
            } else {
                frame.setBackground(null);
                Ui.picture(a, v.image, picture);
            }
            title.setText(v.title);
            info.setText(!v.playlist ? v.info : "Playlist" + (mix ? " \u2022 Mix"
                    : v.info.length() > 0 && !v.info.equals("Playlist") ? " \u2022 " + v.info : ""));
            chevron.setVisibility(tile ? View.VISIBLE : View.GONE);
            get.setContentDescription("Download " + v.title);
            Ui.click(get, new Runnable() {
                public void run() {
                    if (v.playlist) takeAll(java.util.Collections.singletonList(v), false);
                    else a.download(link(v), v.title, v.image);
                }
            });
            more.setContentDescription("More for " + v.title);
            Ui.click(more, new Runnable() {
                public void run() {
                    menu(v);
                }
            });
            Ui.click(view, new Runnable() {
                public void run() {
                    if (s.selecting) {
                        if (s.chosen.remove(v.id) == null) s.chosen.put(v.id, v);
                        ticked();
                    } else if (v.playlist) openPlaylist(v);
                    else a.download(link(v), v.title, v.image);
                }
            });
            view.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View pressed) {
                    s.selecting = true;
                    s.chosen.put(v.id, v);
                    ticked();
                    return true;
                }
            });
        }
    }

    private void menu(final YouTube.Video v) {
        a.choose(v.title, new String[]{"Copy link", "Share", "Open on YouTube"}, new MainActivity.Pick() {
            public void on(int which) {
                if (which == 0) {
                    ((android.content.ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
                            .setPrimaryClip(android.content.ClipData.newPlainText("link", link(v)));
                    a.toast("Link copied");
                    return;
                }
                Intent i = which == 1 ? Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, link(v)), "Share link")
                        : new Intent(Intent.ACTION_VIEW, Uri.parse(link(v)));
                try {
                    a.startActivity(i);
                } catch (Exception e) {
                    a.toast("No app on this phone can open this");
                }
            }
        });
    }

    /** "N Selected | Download | Clear", shown after a long press. */
    private View selectionBar() {
        final Session s = now;
        LinearLayout outer = Ui.column(a);
        outer.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout bar = Ui.row(a);
        bar.setBackground(Ui.shape(a, Ui.TINT, 14, 0));
        CheckBox box = new CheckBox(a);
        box.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
        box.setChecked(!s.chosen.isEmpty());
        box.setClickable(false);
        box.setFocusable(false);
        // Tapping the count lets a number be typed: the first so many are ticked.
        bar.addView(part(box, s.chosen.size() + " Selected", new Runnable() {
            public void run() {
                final List<YouTube.Video> all = s.pages[s.tab].videos;
                a.ask("How many? (1 - " + all.size() + ")", "", new MainActivity.Text() {
                    public void on(String value) {
                        if (!value.matches("\\d{1,4}")) return;
                        s.chosen.clear();
                        int n = Math.min(all.size(), Integer.parseInt(value));
                        for (int i = 0; i < n; i++) s.chosen.put(all.get(i).id, all.get(i));
                        ticked();
                    }
                }, InputType.TYPE_CLASS_NUMBER);
            }
        }), new LinearLayout.LayoutParams(0, dp(52), 1.1f));
        bar.addView(divider());
        ImageView down = Ui.icon(a, R.drawable.n_download, Ui.TEXT);
        View take = part(down, "Download", new Runnable() {
            public void run() {
                if (s.chosen.isEmpty()) a.toast("Tick what you want first");
                else takeAll(new ArrayList<YouTube.Video>(s.chosen.values()), true);
            }
        });
        take.setContentDescription("Download selected");   // the rows have "Download" too
        bar.addView(take, new LinearLayout.LayoutParams(0, dp(52), 1.1f));
        bar.addView(divider());
        bar.addView(part(Ui.icon(a, R.drawable.i_trash, Ui.TEXT), "Clear", new Runnable() {
            public void run() {
                stopSelecting();
            }
        }), new LinearLayout.LayoutParams(0, dp(52), 0.9f));
        outer.addView(bar);
        return outer;
    }

    private View part(View sign, String words, Runnable action) {
        LinearLayout part = Ui.row(a);
        part.setGravity(Gravity.CENTER);
        part.addView(sign, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView t = Ui.label(a, words, 13, Ui.TEXT, true);
        t.setSingleLine(true);
        t.setPadding(dp(8), 0, 0, 0);
        Ui.cap(t, 14);
        part.addView(t);
        Ui.click(part, action);
        return part;
    }

    private View divider() {
        View line = new View(a);
        line.setBackgroundColor(Ui.ACCENT);
        line.setAlpha(0.35f);
        line.setLayoutParams(new LinearLayout.LayoutParams(dp(1), dp(30)));
        return line;
    }

    /** One quality is asked for all of them, at once; playlists are read afterwards, behind the scenes. */
    private void takeAll(final List<YouTube.Video> picked, final boolean selection) {
        int lists = 0;
        for (YouTube.Video v : picked) if (v.playlist) lists++;
        final boolean read = lists > 0;
        if (read && !Ui.online(a)) {
            a.toast("No Internet Connection. Please check your network and try again.");
            return;
        }
        final Session s = now;
        String what = !read ? picked.size() == 1 ? "1 video" : picked.size() + " videos"
                : picked.size() == 1 ? "Playlist" : picked.size() + " selected";
        Sheet.forMany(a, what, new Sheet.Choice() {
            public void on(boolean audio, int height, int bitrate, String label, String title, String image) {
                if (selection) {
                    s.selecting = false;
                    s.chosen.clear();
                    ticked();
                }
                if (read) readThenTake(picked, audio, height, bitrate, label);
                else {
                    a.enqueue(picked, audio, height, bitrate, label);
                    a.drawNav();
                }
            }
        });
    }

    private void readThenTake(final List<YouTube.Video> picked, final boolean audio, final int height,
                              final int bitrate, final String label) {
        a.toast("Reading playlist... downloads will start shortly");
        final Context app = a.getApplicationContext();
        new Thread() {
            @Override
            public void run() {
                Ui.stepBack();
                final LinkedHashMap<String, YouTube.Video> all = new LinkedHashMap<String, YouTube.Video>();
                String problem = null;
                for (YouTube.Video v : picked) {
                    if (!v.playlist) {
                        all.put(v.id, v);
                        continue;
                    }
                    try {
                        for (YouTube.Video in : slowList(app, link(v), MOST).videos) all.put(in.id, in);
                    } catch (Exception e) {
                        problem = "Could not read the playlist. " + YtDl.reason(e);
                    }
                }
                final String error = problem;
                handler.post(new Runnable() {
                    public void run() {
                        if (a.isFinishing() || a.isDestroyed()) return;
                        if (error != null) a.toast(error);
                        if (all.isEmpty()) {
                            if (error == null) a.toast("This playlist has no videos to download");
                            return;
                        }
                        a.enqueue(new ArrayList<YouTube.Video>(all.values()), audio, height, bitrate, label);
                        a.drawNav();
                    }
                });
            }
        }.start();
    }

    // ------------------------------------------------------------------ kept between visits

    void save() {
        if (now == null) return;
        notePlace();
        try {
            byte[] data = json(now).toString().getBytes("UTF-8");
            FileOutputStream out = new FileOutputStream(new File(a.getFilesDir(), FILE));
            out.write(data);
            out.close();
        } catch (Exception ignored) {
            // the results stay in memory
        }
    }

    private static JSONObject json(Session s) throws Exception {
        JSONArray pages = new JSONArray();
        for (Page page : s.pages) {
            JSONArray videos = new JSONArray();
            for (YouTube.Video v : page.videos) {
                videos.put(new JSONObject().put("id", v.id).put("title", v.title).put("info", v.info)
                        .put("image", v.image).put("length", v.length).put("list", v.playlist));
            }
            pages.put(new JSONObject().put("videos", videos).put("next", page.next).put("more", page.more)
                    .put("limit", page.limit).put("row", page.scroll).put("top", page.top));
        }
        JSONObject o = new JSONObject().put("query", s.query).put("title", s.title).put("tab", s.tab)
                .put("pages", pages);
        if (s.parent != null) o.put("parent", json(s.parent));
        return o;
    }

    private static Session session(JSONObject o) throws Exception {
        Session s = new Session();
        s.query = o.getString("query");
        s.title = o.getString("title");
        s.tab = o.getInt("tab");
        JSONArray pages = o.getJSONArray("pages");
        for (int p = 0; p < s.pages.length; p++) {
            JSONObject from = pages.getJSONObject(p);
            Page page = s.pages[p];
            JSONArray videos = from.getJSONArray("videos");
            for (int i = 0; i < videos.length(); i++) {
                JSONObject j = videos.getJSONObject(i);
                YouTube.Video v = new YouTube.Video();
                v.id = j.getString("id");
                v.title = j.getString("title");
                v.info = j.optString("info");
                v.image = j.optString("image");
                v.length = j.optString("length");
                v.playlist = j.optBoolean("list");
                page.videos.add(v);
            }
            page.next = from.has("next") ? from.getString("next") : null;
            page.more = from.optBoolean("more");
            page.limit = from.optInt("limit", PAGE);
            page.scroll = from.optInt("row");
            page.top = from.optInt("top");
        }
        if (o.has("parent")) s.parent = session(o.getJSONObject("parent"));
        return s;
    }

    private void restore() {
        File file = new File(a.getFilesDir(), FILE);
        if (!file.exists() || file.length() > 4 * 1024 * 1024) return;
        try {
            byte[] data = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int at = 0, n;
            while (at < data.length && (n = in.read(data, at, data.length - at)) > 0) at += n;
            in.close();
            now = session(new JSONObject(new String(data, 0, at, "UTF-8")));
            // Nothing to show means nothing to come back to.
            if (now.pages[now.tab].videos.isEmpty() && now.parent == null) now = null;
        } catch (Exception e) {
            now = null;
        }
    }
}
