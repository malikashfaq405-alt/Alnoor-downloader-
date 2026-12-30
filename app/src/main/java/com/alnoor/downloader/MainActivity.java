package com.alnoor.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Alnoor Downloader: Home, Downloads, Browser, Library and Settings tabs. GPL-3.0. */
public class MainActivity extends Activity {
    interface Pick {
        void on(int which);
    }

    interface Text {
        void on(String value);
    }

    static final int HOME = 0, RESULTS = 1, DOWNLOADS = 2, PLAY = 3, SETTINGS = 4, BROWSER = 5;
    private static final int PAGE = 30;
    static final Pattern LINK = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);

    private final Handler handler = new Handler();
    private final List<YouTube.Video> videos = new ArrayList<YouTube.Video>();
    private final LinkedHashSet<String> chosen = new LinkedHashSet<String>();
    private Library library;
    private Home homeTab;
    private Cards cards;
    private String typed = "";      // what is in the Home box, kept across rebuilds
    boolean playlists;              // search for playlists instead of videos
    private Browser browser;
    private FrameLayout content;
    private LinearLayout nav, downloadList;
    private TextView downloadCount;
    private FrameLayout toggleSlot;
    private EditText input;
    private int screen = HOME, request, limit = PAGE;
    int filter;                     // 0 video and audio, 1 video only, 2 audio only
    private String query = "", message = "", nextPage;
    private boolean selecting, loading, more, showCompleted = true, touching;
    boolean offline;
    boolean marking;                                        // choosing downloads to delete
    private final java.util.Set<Long> marked = new java.util.HashSet<Long>();
    private String signature = "";
    private final List<Dialog> dialogs = new ArrayList<Dialog>();

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (!touching) {
                if (screen == DOWNLOADS) fillDownloads(false);
                else if (screen == PLAY) library.tick(false);
                else if (screen == HOME) homeTab.tick(false);
                if (unfinished() != badge) drawNav();
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        final long t0 = android.os.SystemClock.uptimeMillis();
        final Thread ui = Thread.currentThread();
        new Thread() {
            public void run() {
                for (int i = 0; i < 40; i++) {
                    StackTraceElement[] st = ui.getStackTrace();
                    StringBuilder b = new StringBuilder("+" + (android.os.SystemClock.uptimeMillis() - t0) + " " + ui.getState());
                    for (int k = 0; k < Math.min(st.length, 14); k++) b.append(" | ").append(st[k].getClassName().replace("com.alnoor.downloader.", "")).append('.').append(st[k].getMethodName()).append(':').append(st[k].getLineNumber());
                    android.util.Log.i("AlnoorStart", b.toString());
                    try { Thread.sleep(40); } catch (InterruptedException e) { return; }
                }
            }
        }.start();
        Ui.theme(this);                 // before anything is drawn
        super.onCreate(state);
        android.util.Log.i("AlnoorStart", "super " + (android.os.SystemClock.uptimeMillis() - t0));
        library = new Library(this);
        homeTab = new Home(this);
        cards = new Cards(this);
        frame();
        android.util.Log.i("AlnoorStart", "frame " + (android.os.SystemClock.uptimeMillis() - t0));
        show(state == null ? HOME : state.getInt("screen", HOME));
        android.util.Log.i("AlnoorStart", "show " + (android.os.SystemClock.uptimeMillis() - t0));
        content.post(new Runnable() { public void run() { android.util.Log.i("AlnoorStart", "firstpost " + (android.os.SystemClock.uptimeMillis() - t0)); } });
        YtDl.refreshInBackground(getApplicationContext());
        recover();
        if (state == null) handleShare(getIntent());
    }

    /** The fixed parts of the window: system bars, page area and bottom tabs, in the theme's colours. */
    private void frame() {
        getWindow().setBackgroundDrawable(new ColorDrawable(Ui.SURFACE));
        getWindow().setStatusBarColor(Ui.CARD);
        getWindow().setNavigationBarColor(Ui.CARD);
        // Dark icons on the system bars in the light theme, light ones in the dark theme.
        getWindow().getDecorView().setSystemUiVisibility(Ui.dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | 0x10 /* LIGHT_NAVIGATION_BAR, API 26 */);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.SURFACE);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = Ui.row(this);
        nav.setBackgroundColor(Ui.CARD);
        nav.setElevation(dp(8));
        root.addView(nav, new LinearLayout.LayoutParams(-1, dp(64)));
        setContentView(root);
    }

    /** Redraws everything in the current theme, without restarting; the open screen stays. */
    private void retheme() {
        for (Dialog d : new ArrayList<Dialog>(dialogs)) if (d.isShowing()) d.cancel();     // old colours
        dialogs.clear();
        Ui.theme(this);
        if (browser != null) browser.hide();
        if (screen == HOME && input != null) typed = input.getText().toString();
        input = null;
        frame();
        redraw();
        if (screen == BROWSER) browser.show();
    }

    private void chooseTheme(String mode) {
        Task.prefs(this).edit().putString("theme", mode).apply();
        retheme();
    }

    /** Gives a dialog the theme's card colour and remembers it, so a theme change can close it. */
    Dialog shown(Dialog d) {
        d.getWindow().setBackgroundDrawable(new InsetDrawable(Ui.shape(this, Ui.CARD, 14, Ui.LINE), dp(16)));
        track(d);
        return d;
    }

    void track(Dialog d) {
        for (int i = dialogs.size() - 1; i >= 0; i--) if (!dialogs.get(i).isShowing()) dialogs.remove(i);
        dialogs.add(d);
    }

    /** Picks up downloads that were running when the app was closed, and clears leftovers. */
    private void recover() {
        final List<Task> all = Task.snapshot(this);
        Collections.reverse(all);
        for (Task t : all) if (t.interrupted) DownloadService.start(this, t);
        new Thread() {
            @Override
            public void run() {
                java.io.File[] folders = new java.io.File(getExternalFilesDir(null), "work").listFiles();
                if (folders == null) return;
                for (java.io.File f : folders) {
                    if (f.getName().matches("\\d+") && Task.find(MainActivity.this, Long.parseLong(f.getName())) == null) {
                        DownloadService.delete(f);
                    }
                }
            }
        }.start();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        // Search results and the web page are not kept, so those come back to Home.
        out.putInt("screen", screen == RESULTS || screen == BROWSER ? HOME : screen);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        int night = c.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        boolean dark = night == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (Ui.mode(this).equals("system") && dark != Ui.dark) retheme();    // the phone changed
        else if (screen != BROWSER) redraw();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShare(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
        if (browser != null && screen == BROWSER) browser.show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (browser != null) browser.hide();
        handler.removeCallbacks(refresh);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) touching = true;
        else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touching = false;
        return super.dispatchTouchEvent(e);
    }

    @Override
    public void onBackPressed() {
        if (marking && (screen == DOWNLOADS || screen == PLAY)) {
            stopMarking();
            refreshTasks();
        } else if (screen == RESULTS && selecting) {
            selecting = false;
            chosen.clear();
            redraw();
        } else if (screen == BROWSER && browser.back()) {
            return;
        } else if (screen == PLAY && library.back()) {
            return;
        } else if (screen != HOME) show(HOME);
        else super.onBackPressed();
    }

    private void handleShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        if ((intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        submit(intent.getStringExtra(Intent.EXTRA_TEXT));
    }

    // ------------------------------------------------------------------ frame

    private void show(int target) {
        stopMarking();
        boolean moved = screen != target;
        screen = target;
        redraw();
        if (moved) {                    // a short fade and lift between screens
            content.setAlpha(0f);
            content.setTranslationY(dp(8));
            content.animate().alpha(1f).translationY(0).setDuration(180).start();
        }
    }

    EditText input() {
        return input;
    }

    void keepInput() {
        if (screen == HOME) redraw();
    }

    void redraw() {
        if (screen == HOME && input != null) typed = input.getText().toString();
        content.removeAllViews();
        downloadList = null;
        input = null;
        if (browser != null && screen != BROWSER) browser.hide();
        drawNav();
        if (screen == PLAY) content.addView(library.view());
        else if (screen == RESULTS) content.addView(results());
        else if (screen == DOWNLOADS) content.addView(downloads());
        else if (screen == SETTINGS) content.addView(settings());
        else if (screen == BROWSER) content.addView(browser.view());
        else {
            input = new EditText(this);
            input.setText(typed);
            content.addView(homeTab.view(input));
        }
        // On wide screens the page stays a comfortable width in the middle.
        int wide = getResources().getConfiguration().screenWidthDp;
        int side = wide > 640 && screen != BROWSER ? dp((wide - 640) / 2) : 0;
        content.setPadding(side, 0, side, 0);
    }

    /** Opens the browser; null keeps the page that was already open. */
    void browse(String address) {
        if (browser == null) browser = new Browser(this);
        screen = BROWSER;
        redraw();
        browser.open(address);
    }

    void goHome() {
        show(HOME);
    }

    void openDownloads() {
        show(DOWNLOADS);
    }

    private int badge;

    private int unfinished() {
        int n = 0;
        for (Task t : Task.snapshot(this)) if (t.state != Task.DONE) n++;
        return n;
    }

    private void drawNav() {
        nav.removeAllViews();
        String[] names = {"Home", "Downloads", "Browser", "Library", "Settings"};
        int[] icons = {R.drawable.i_home, R.drawable.i_download, R.drawable.i_globe, R.drawable.i_playbox,
                R.drawable.i_settings};
        int current = screen == DOWNLOADS ? 1 : screen == BROWSER ? 2 : screen == PLAY ? 3
                : screen == SETTINGS ? 4 : 0;
        badge = unfinished();
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            int color = i == current ? Ui.ACCENT : Ui.GREY;
            LinearLayout item = Ui.column(this);
            item.setGravity(Gravity.CENTER);
            FrameLayout top = new FrameLayout(this);
            ImageView sign = Ui.icon(this, icons[i], color);
            sign.setPadding(0, dp(3), 0, dp(3));
            if (i == current) sign.setBackground(Ui.shape(this, Ui.TINT, 14, 0));
            top.addView(sign, new FrameLayout.LayoutParams(dp(52), dp(28), Gravity.CENTER));
            if (i == 1 && badge > 0) {
                TextView count = Ui.label(this, badge > 9 ? "9+" : String.valueOf(badge), 9, Ui.ON, true);
                count.setGravity(Gravity.CENTER);
                count.setBackground(Ui.shape(this, Ui.DANGER, 8, 0));
                FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(16), dp(16),
                        Gravity.CENTER_HORIZONTAL | Gravity.TOP);
                p.leftMargin = dp(24);
                top.addView(count, p);
            }
            item.addView(top, new LinearLayout.LayoutParams(-1, dp(30)));
            TextView name = Ui.label(this, names[i], 11, color, i == current);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            item.addView(name, new LinearLayout.LayoutParams(-1, -2));
            item.setContentDescription(names[i] + " tab");
            Ui.click(item, new Runnable() {
                public void run() {
                    library.close();
                    if (index == 2) browse(null);
                    else show(index == 1 ? DOWNLOADS : index == 3 ? PLAY : index == 4 ? SETTINGS : HOME);
                }
            });
            nav.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
    }

    View header(String subtitle) {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(dp(16), dp(10), dp(16), dp(8));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout texts = Ui.column(this);
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(Ui.label(this, "Alnoor Downloader", 18, Ui.TEXT, true));
        texts.addView(Ui.label(this, subtitle, 12, Ui.GREY, false));
        bar.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        return bar;
    }

    void offlineCard(LinearLayout into) {
        empty(into, R.drawable.i_wifi, "No Internet Connection. Please check your network and try again.",
                "Retry", new Runnable() {
                    public void run() {
                        offline = !Ui.online(MainActivity.this);
                        if (offline) toast("Still offline");
                        else if (query.length() > 0) search(query);
                        else redraw();
                    }
                });
    }

    void empty(LinearLayout into, int icon, String text, String action, Runnable then) {
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(24), dp(40), dp(24), dp(24));
        ImageView picture = Ui.icon(this, icon, Ui.GREEN);
        picture.setBackground(Ui.shape(this, Ui.TINT, 44, 0));
        picture.setPadding(dp(22), dp(22), dp(22), dp(22));
        box.addView(picture, new LinearLayout.LayoutParams(dp(88), dp(88)));
        TextView t = Ui.label(this, text, 14, Ui.GREY, false);
        t.setGravity(Gravity.CENTER);
        box.addView(t, Ui.margin(this, 0, 14, 0, 14));
        box.addView(Ui.button(this, action, true, then), new LinearLayout.LayoutParams(-2, -2));
        into.addView(box);
    }

    // ------------------------------------------------------------------ search

    void submit(String text) {
        if (text == null) return;
        text = text.trim();
        if (text.length() == 0) {
            toast("Paste a link or type a search");
            return;
        }
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(content.getWindowToken(), 0);
        Matcher m = LINK.matcher(text);
        if (!m.find()) {
            // Something that looks like an address but is not a full link.
            if (text.indexOf(' ') < 0 && text.matches("(?i).*\\.[a-z]{2,}(/.*)?")) {
                browse("https://" + text);
            } else search(text);
            return;
        }
        String link = m.group();
        if (!Ui.online(this)) {
            offline = true;
            query = "";
            show(HOME);
            return;
        }
        offline = false;
        Uri u = Uri.parse(link);
        if (String.valueOf(u.getHost()).contains("youtube.") && String.valueOf(u.getPath()).startsWith("/playlist")) {
            search(link);
        } else {
            // A plain file is named after itself; other links get their title from the site.
            String path = String.valueOf(u.getPath());
            boolean file = path.toLowerCase(Locale.US).matches(".*\\.(mp4|m4v|webm|mkv|mov|mp3|m4a)$");
            download(link, file ? YtDl.titleOf(path) : "video", "");
        }
    }

    private void search(String words) {
        query = words;
        limit = PAGE;
        videos.clear();
        chosen.clear();
        nextPage = null;
        selecting = false;
        Suggest.remember(this, words);
        offline = !Ui.online(this);
        show(RESULTS);
        if (!offline) load();
    }

    void searchWords(String words) {
        search(words);
    }

    private void load() {
        final int mine = ++request;
        final String words = query;
        final String token = videos.isEmpty() ? null : nextPage;
        final boolean adding = !videos.isEmpty();
        final int wanted = limit;
        final boolean lists = playlists && !words.startsWith("http");
        loading = true;
        message = adding ? "Loading more..." : "Searching...";
        if (screen == RESULTS) redraw();
        new Thread() {
            @Override
            public void run() {
                YouTube.Results result = null;
                boolean whole = false;      // true when the result replaces the list
                String problem = null;
                if (!words.startsWith("http") && (!adding || token != null)) {
                    try {
                        result = YouTube.search(words, token, lists);
                        if (result.videos.isEmpty()) result = null;
                    } catch (Exception e) {
                        result = null;
                    }
                }
                if (result == null && lists) {
                    if (adding) result = new YouTube.Results();
                    else problem = "No playlists found. Check your internet or search all videos.";
                } else if (result == null) {
                    try {
                        result = slowList(words, wanted);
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
                        if (mine != request) return;
                        loading = false;
                        if (error == null) {
                            if (replace) videos.clear();
                            java.util.HashSet<String> have = new java.util.HashSet<String>();
                            for (YouTube.Video v : videos) have.add(v.id);
                            for (YouTube.Video v : found.videos) if (have.add(v.id)) videos.add(v);
                            nextPage = found.next;
                            more = replace ? found.videos.size() >= wanted - 2 : found.next != null;
                            message = videos.isEmpty() ? "Nothing found." : "";
                        } else {
                            message = error;
                            offline = !Ui.online(MainActivity.this);
                        }
                        if (screen == RESULTS) redraw();
                    }
                });
            }
        }.start();
    }

    private YouTube.Results slowList(String words, int wanted) throws Exception {
        String target = words.startsWith("http") ? words : "ytsearch" + wanted + ":" + words;
        JSONArray entries = new JSONObject(YtDl.list(getApplicationContext(), target, wanted))
                .getJSONArray("entries");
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
            v.info = who + (views > 0 ? (who.length() > 0 ? " \u2022 " : "") + short_(views) + " views" : "");
            result.videos.add(v);
        }
        return result;
    }

    private static String short_(double n) {
        if (n >= 1e9) return String.format(Locale.US, "%.1fB", n / 1e9);
        if (n >= 1e6) return String.format(Locale.US, "%.1fM", n / 1e6);
        if (n >= 1e3) return String.format(Locale.US, "%.0fK", n / 1e3);
        return String.valueOf((long) n);
    }

    private int scrollAt;

    private View results() {
        LinearLayout page = Ui.column(this);
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(dp(6), dp(8), dp(12), dp(8));
        bar.addView(Ui.tap(this, R.drawable.i_back, Ui.TEXT, "Back", new Runnable() {
            public void run() {
                show(HOME);
            }
        }));
        LinearLayout field = Ui.row(this);
        field.setBackground(Ui.shape(this, Ui.FIELD, 10, Ui.LINE));
        field.setPadding(dp(8), 0, 0, 0);
        field.addView(Ui.icon(this, R.drawable.i_search, Ui.GREY), new LinearLayout.LayoutParams(dp(18), dp(18)));
        input = new EditText(this);
        input.setText(query);
        input.setTextSize(14);
        input.setTextColor(Ui.TEXT);
        input.setSingleLine(true);
        input.setBackgroundColor(0);
        input.setPadding(dp(8), 0, 0, 0);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                submit(input.getText().toString());
                return true;
            }
        });
        field.addView(input, new LinearLayout.LayoutParams(0, dp(40), 1));
        field.addView(Ui.tap(this, R.drawable.i_close, Ui.GREY, "Clear", new Runnable() {
            public void run() {
                input.setText("");
                input.requestFocus();
            }
        }));
        bar.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(bar);

        final ScrollView scroll = new ScrollView(this);
        LinearLayout list = Ui.column(this);
        list.setPadding(dp(12), dp(4), dp(12), dp(12));
        scroll.addView(list);
        FrameLayout area = new FrameLayout(this);
        area.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        area.addView(Suggest.attach(this, input, false, false), new FrameLayout.LayoutParams(-1, -1));
        page.addView(area, new LinearLayout.LayoutParams(-1, 0, 1));
        if (offline) {
            offlineCard(list);
            return page;
        }
        if (!videos.isEmpty() && !selecting && !videos.get(0).playlist) {
            TextView select = Ui.label(this, "Select multiple", 13, Ui.ACCENT, true);
            select.setGravity(Gravity.RIGHT);
            select.setPadding(0, dp(8), dp(4), 0);
            Ui.click(select, new Runnable() {
                public void run() {
                    selecting = true;
                    keep(scroll);
                }
            });
            list.addView(select);
        }
        for (YouTube.Video v : videos) list.addView(result(v, scroll), Ui.margin(this, 0, 8, 0, 0));
        if (message.length() > 0) {
            if (loading) list.addView(new ProgressBar(this), Ui.margin(this, 0, 24, 0, 0));
            TextView t = Ui.label(this, message, 13, Ui.GREY, false);
            t.setGravity(Gravity.CENTER);
            list.addView(t, Ui.margin(this, 0, 10, 0, 0));
        }
        if (more && !loading && !videos.isEmpty()) {
            list.addView(Ui.button(this, "Load more results", false, new Runnable() {
                public void run() {
                    scrollAt = scroll.getScrollY();
                    limit += PAGE;
                    load();
                }
            }), Ui.margin(this, 0, 12, 0, 0));
        }
        if (selecting) page.addView(selectionBar(scroll));
        final int y = scrollAt;
        scroll.post(new Runnable() {
            public void run() {
                scroll.scrollTo(0, y);
            }
        });
        scrollAt = 0;
        return page;
    }

    /** Redraws the results without jumping back to the top. */
    private void keep(ScrollView scroll) {
        scrollAt = scroll.getScrollY();
        redraw();
    }

    private View selectionBar(final ScrollView scroll) {
        LinearLayout panel = Ui.column(this);
        panel.setBackgroundColor(Ui.CARD);
        TextView count = Ui.label(this, chosen.size() + " selected", 13, Ui.TEXT, true);
        count.setPadding(dp(12), dp(8), dp(12), 0);
        panel.addView(count);
        LinearLayout bar = Ui.row(this);
        bar.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));
        bar.addView(Ui.button(this, "Number", false, new Runnable() {
            public void run() {
                ask("How many videos? (1 - " + videos.size() + ")", "", new Text() {
                    public void on(String value) {
                        if (!value.matches("\\d{1,4}")) return;
                        chosen.clear();
                        int n = Math.min(videos.size(), Integer.parseInt(value));
                        for (int i = 0; i < n; i++) chosen.add(videos.get(i).id);
                        keep(scroll);
                    }
                }, InputType.TYPE_CLASS_NUMBER);
            }
        }), Ui.wrap(this, 6));
        bar.addView(Ui.button(this, "Cancel", false, new Runnable() {
            public void run() {
                selecting = false;
                chosen.clear();
                keep(scroll);
            }
        }), Ui.wrap(this, 6));
        bar.addView(Ui.button(this, "Download (" + chosen.size() + ")", true, new Runnable() {
            public void run() {
                if (chosen.isEmpty()) {
                    toast("Tick the videos you want first");
                    return;
                }
                Sheet.forMany(MainActivity.this, chosen.size(), filter == 2 ? "audio" : filter == 1 ? "video" : "",
                        new Sheet.Choice() {
                            public void on(boolean audio, int height, int bitrate, String label, String t, String i) {
                                List<YouTube.Video> picked = new ArrayList<YouTube.Video>();
                                for (YouTube.Video v : videos) if (chosen.contains(v.id)) picked.add(v);
                                // Newest goes on top of the list, so add backwards to keep the order.
                                List<Task> tasks = new ArrayList<Task>();
                                for (YouTube.Video v : picked) {
                                    String link = "https://www.youtube.com/watch?v=" + v.id;
                                    Task old = Task.unfinished(MainActivity.this, link, audio, height, bitrate);
                                    if (old != null) {                  // already in the list: just resume it
                                        DownloadService.start(MainActivity.this, old);
                                        continue;
                                    }
                                    tasks.add(task(link, v.title, v.image, audio, height, bitrate, label));
                                }
                                Collections.reverse(tasks);
                                for (Task task : tasks) Task.add(MainActivity.this, task);
                                Collections.reverse(tasks);
                                for (Task task : tasks) DownloadService.start(MainActivity.this, task);
                                chosen.clear();
                                selecting = false;
                                openDownloads();
                                askNotifications();
                            }
                        });
            }
        }), Ui.wrap(this, 6));
        panel.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        return panel;
    }

    LinearLayout card() {
        LinearLayout card = Ui.row(this);
        card.setBackground(Ui.shape(this, Ui.CARD, 12, Ui.LINE));
        card.setPadding(dp(8), dp(8), dp(8), dp(8));
        return card;
    }

    TextView durationBadge(String text) {
        TextView t = Ui.label(this, text, 10, 0xFFFFFFFF, true);    // over a picture, in both themes
        t.setPadding(dp(4), 0, dp(4), 0);
        t.setBackground(Ui.shape(this, 0xCC000000, 4, 0));
        return t;
    }

    private View result(final YouTube.Video v, final ScrollView scroll) {
        LinearLayout card = card();
        if (v.playlist) return playlist(v, card);
        if (selecting) {
            CheckBox box = new CheckBox(this);
            box.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            box.setChecked(chosen.contains(v.id));
            box.setClickable(false);
            card.addView(box);
        }
        FrameLayout frame = new FrameLayout(this);
        ImageView picture = new ImageView(this);
        Ui.picture(this, v.image, picture);
        frame.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        if (v.length.length() > 0) {
            frame.addView(durationBadge(v.length), new FrameLayout.LayoutParams(-2, -2,
                    Gravity.RIGHT | Gravity.BOTTOM));
        }
        card.addView(frame, new LinearLayout.LayoutParams(dp(112), dp(66)));
        LinearLayout texts = Ui.column(this);
        texts.setPadding(dp(10), 0, dp(6), 0);
        TextView title = Ui.label(this, v.title, 13, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        TextView info = Ui.label(this, v.info, 11, Ui.GREY, false);
        info.setSingleLine(true);
        info.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(info);
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (!selecting) {
            LinearLayout get = Ui.column(this);
            get.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView arrow = Ui.icon(this, R.drawable.i_download, Ui.ON);
            arrow.setBackground(Ui.shape(this, Ui.FILL, 17, 0));
            arrow.setPadding(dp(7), dp(7), dp(7), dp(7));
            get.addView(arrow, new LinearLayout.LayoutParams(dp(34), dp(34)));
            get.addView(Ui.label(this, "Download", 10, Ui.ACCENT, false), new LinearLayout.LayoutParams(-2, -2));
            Ui.click(get, new Runnable() {
                public void run() {
                    download("https://www.youtube.com/watch?v=" + v.id, v.title, v.image);
                }
            });
            card.addView(get);
        }
        Ui.click(card, new Runnable() {
            public void run() {
                if (!selecting) {
                    download("https://www.youtube.com/watch?v=" + v.id, v.title, v.image);
                    return;
                }
                if (!chosen.remove(v.id)) chosen.add(v.id);
                keep(scroll);
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View view) {
                selecting = true;
                chosen.add(v.id);
                keep(scroll);
                return true;
            }
        });
        return card;
    }

    /** A playlist in the results: opening it lists its videos, which can then be chosen. */
    private View playlist(final YouTube.Video v, LinearLayout card) {
        ImageView picture = new ImageView(this);
        Ui.picture(this, v.image, picture);
        card.addView(picture, new LinearLayout.LayoutParams(dp(112), dp(66)));
        LinearLayout texts = Ui.column(this);
        texts.setPadding(dp(12), 0, dp(6), 0);
        TextView title = Ui.label(this, v.title, 14, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        texts.addView(Ui.label(this, "Playlist \u2022 " + v.info, 12, Ui.GREY, false));
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.click(card, new Runnable() {
            public void run() {
                search("https://www.youtube.com/playlist?list=" + v.id);
            }
        });
        return card;
    }

    // ------------------------------------------------------------------ starting downloads

    private void download(String url, String title, String image) {
        download(url, title, image, null);
    }

    void download(String url, String title, String image, final Browser.Page from) {
        if (isFinishing() || isDestroyed()) return;     // nothing to show the options on
        if (!Safety.webAddress(url)) {
            toast("Invalid link. Please paste a valid video or audio URL.");
            return;
        }
        if (!Ui.online(this)) {
            toast("No Internet Connection. Please check your network and try again.");
            return;
        }
        final String link = url;
        if (image.length() == 0) {
            Matcher id = Pattern.compile("(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|shorts/)|youtu\\.be/)([\\w-]{11})")
                    .matcher(link);
            if (id.find()) image = "https://i.ytimg.com/vi/" + id.group(1) + "/mqdefault.jpg";
        }
        Sheet.forVideo(this, link, title, image, from, filter == 2 ? "audio" : filter == 1 ? "video" : "",
                new Sheet.Choice() {
                    public void on(boolean audio, int height, int bitrate, String label, String name, String picture) {
                        Task old = Task.unfinished(MainActivity.this, link, audio, height, bitrate);
                        if (old != null) {
                            DownloadService.start(MainActivity.this, old);
                            toast("This is already in your downloads");
                            if (screen != BROWSER) openDownloads();
                            return;
                        }
                        Task t = task(link, name, picture, audio, height, bitrate, label);
                        if (from != null) {
                            t.referer = from.referer;
                            t.agent = from.agent;
                            t.cookie = from.cookie;
                            t.fixedName = from.name != null;
                        }
                        Task.add(MainActivity.this, t);
                        DownloadService.start(MainActivity.this, t);
                        toast("Download started");
                        askNotifications();
                        if (screen != BROWSER) openDownloads();
                    }
                });
    }

    private Task task(String url, String title, String image, boolean audio, int height, int bitrate, String label) {
        Task t = new Task();
        t.id = Task.newId();
        t.url = url;
        t.title = title;
        t.image = image;
        t.audioOnly = audio;
        t.height = height;
        t.bitrate = bitrate;
        t.quality = label;
        t.pressed = android.os.SystemClock.elapsedRealtime();
        return t;
    }

    // ------------------------------------------------------------------ downloads

    private View downloads() {
        LinearLayout page = Ui.column(this);
        View head = header("");
        page.addView(head);
        downloadCount = (TextView) ((LinearLayout) ((LinearLayout) head).getChildAt(1)).getChildAt(1);
        LinearLayout batch = Ui.row(this);
        batch.setBackgroundColor(Ui.CARD);
        batch.setPadding(dp(16), dp(4), dp(16), dp(10));
        toggleSlot = new FrameLayout(this);
        batch.addView(toggleSlot, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(batch);
        ScrollView scroll = new ScrollView(this);
        downloadList = Ui.column(this);
        downloadList.setPadding(dp(16), dp(4), dp(16), dp(16));
        scroll.addView(downloadList);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        fillDownloads(true);
        return page;
    }

    /** True while something is downloading or waiting its turn. */
    private boolean anyActive() {
        for (Task t : Task.snapshot(this)) {
            if (t.again || (t.control != null && !t.control.stop)) return true;
        }
        return false;
    }

    TextView pauseButton() {
        final boolean active = anyActive();
        TextView button = Ui.button(this, active ? "Pause All" : "Resume All", !active, new Runnable() {
            public void run() {
                List<Task> all = Task.snapshot(MainActivity.this);
                Collections.reverse(all);       // oldest first
                for (Task t : all) {
                    if (active) DownloadService.pause(t);
                    else if (t.state != Task.DONE && t.state != Task.FAILED) {
                        DownloadService.start(MainActivity.this, t);
                    }
                }
                refreshTasks();
            }
        });
        android.graphics.drawable.Drawable sign = getDrawable(active ? R.drawable.i_pause : R.drawable.i_play)
                .mutate();
        sign.setTint(active ? Ui.TEXT : Ui.ON);
        sign.setBounds(0, 0, dp(18), dp(18));
        button.setCompoundDrawables(sign, null, null, null);
        button.setCompoundDrawablePadding(dp(8));
        // Keep the icon next to the words on a wide button.
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPadding(dp(16), 0, dp(16), 0);
        return button;
    }

    void stopMarking() {
        marking = false;
        marked.clear();
    }

    boolean isMarked(Task t) {
        return marked.contains(t.id);
    }

    void mark(Task t) {
        if (!marked.remove(t.id)) marked.add(t.id);
        marking = !marked.isEmpty();
        if (screen == PLAY) library.open();             // every item is needed while choosing
        else refreshTasks();
    }

    /** Shown instead of the usual buttons while downloads are being chosen. */
    View markBar() {
        LinearLayout bar = Ui.column(this);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(dp(12), dp(4), dp(12), dp(8));
        TextView count = Ui.label(this, marked.size() + " selected", 15, Ui.TEXT, true);
        count.setPadding(0, 0, 0, dp(6));
        bar.addView(count);
        LinearLayout row = Ui.row(this);
        row.addView(Ui.button(this, "Select All", false, new Runnable() {
            public void run() {
                for (Task t : Task.snapshot(MainActivity.this)) {
                    // the Play tab lists unfinished downloads only
                    if (screen != PLAY || t.state != Task.DONE) marked.add(t.id);
                }
                refreshTasks();
            }
        }), new LinearLayout.LayoutParams(0, -2, 1));
        row.getChildAt(0).setPadding(dp(4), 0, dp(4), 0);
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(0, -2, 1);
        middle.leftMargin = dp(8);
        middle.rightMargin = dp(8);
        TextView delete = Ui.button(this, "Delete (" + marked.size() + ")", true, new Runnable() {
            public void run() {
                confirm("Delete " + marked.size() + " selected?", "Unfinished downloads are cancelled. "
                        + "Finished files stay on your phone.", new Runnable() {
                    public void run() {
                        for (Task t : Task.snapshot(MainActivity.this)) if (marked.contains(t.id)) drop(t);
                        stopMarking();
                        refreshTasks();
                    }
                });
            }
        });
        delete.setBackground(Ui.shape(this, Ui.DANGER, 10, 0));
        row.addView(delete, middle);
        delete.setPadding(dp(4), 0, dp(4), 0);
        row.addView(Ui.button(this, "Cancel", false, new Runnable() {
            public void run() {
                stopMarking();
                refreshTasks();
            }
        }), new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return bar;
    }

    void refreshTasks() {
        if (screen == DOWNLOADS) fillDownloads(true);
        else if (screen == PLAY) library.tick(true);
        else if (screen == HOME) homeTab.tick(true);
    }

    /** Changes whenever a card would look different. */
    String taskState() {
        StringBuilder now = new StringBuilder().append(anyActive()).append(marking).append(marked);
        for (Task t : Task.snapshot(this)) {
            now.append(t.id).append(t.state).append(t.percent).append(t.speed).append(t.got)
                    .append(t.control != null);
        }
        return now.toString();
    }

    private void fillDownloads(boolean force) {
        if (downloadList == null) return;
        List<Task> all = Task.snapshot(this);
        String now = taskState() + Ui.online(this) + showCompleted;
        if (!force && now.equals(signature)) return;     // nothing changed
        signature = now;
        toggleSlot.removeAllViews();
        toggleSlot.addView(marking ? markBar() : pauseButton(), new FrameLayout.LayoutParams(-1, -2));
        downloadList.removeAllViews();
        List<Task> open = new ArrayList<Task>(), done = new ArrayList<Task>();
        for (Task t : all) (t.state == Task.DONE ? done : open).add(t);
        downloadCount.setText("Downloading (" + open.size() + ") \u2022 Completed (" + done.size() + ")");
        toggleSlot.setVisibility(marking || !open.isEmpty() ? View.VISIBLE : View.GONE);
        if (!Ui.online(this) && !open.isEmpty()) {
            TextView banner = Ui.label(this, "No Internet Connection. Please check your network and try again."
                    + "  Tap to Retry", 13, Ui.ON, true);
            banner.setBackground(Ui.shape(this, Ui.DANGER, 10, 0));
            banner.setPadding(dp(12), dp(10), dp(12), dp(10));
            Ui.click(banner, new Runnable() {
                public void run() {
                    for (Task t : Task.snapshot(MainActivity.this)) {
                        if (t.state == Task.FAILED) DownloadService.start(MainActivity.this, t);
                    }
                    fillDownloads(true);
                }
            });
            downloadList.addView(banner, Ui.margin(this, 0, 8, 0, 0));
        }
        if (all.isEmpty()) {
            empty(downloadList, R.drawable.i_download, "No downloads yet", "Search Videos", new Runnable() {
                public void run() {
                    show(HOME);
                }
            });
            return;
        }
        for (Task t : open) downloadList.addView(taskCard(t), Ui.margin(this, 0, 8, 0, 0));
        if (!done.isEmpty()) {
            TextView title = Ui.label(this, "Downloaded (Completed)  " + (showCompleted ? "\u25BE" : "\u25B8"),
                    14, Ui.TEXT, true);
            title.setPadding(0, dp(14), 0, dp(4));
            Ui.click(title, new Runnable() {
                public void run() {
                    showCompleted = !showCompleted;
                    fillDownloads(true);
                }
            });
            downloadList.addView(title);
            if (showCompleted) for (Task t : done) downloadList.addView(taskCard(t), Ui.margin(this, 0, 6, 0, 0));
        }
    }

    View taskCard(Task t) {
        return cards.card(t);
    }

    void cancel(final Task t) {
        confirm(t.state == Task.DONE ? "Remove from list?" : "Cancel this download?",
                t.state == Task.DONE ? "The file stays on your phone." : t.title, new Runnable() {
                    public void run() {
                        drop(t);
                        refreshTasks();
                    }
                });
    }

    private void drop(Task t) {
        t.cancelled = true;
        if (t.control != null) t.control.stop = true;
        else DownloadService.delete(DownloadService.work(this, t));
        Task.remove(this, t);
        Task.save(this);
        DownloadService.forget(this, t);
    }

    /** Android 13 asks the user first; asked once, when there is a download to report on. */
    private void askNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33 || Task.prefs(this).getBoolean("askedNotify", false)) return;
        Task.prefs(this).edit().putBoolean("askedNotify", true).apply();
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }

    void open(String uri, String mime) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            toast("No app on this phone can play this file");
        }
    }

    private void open(AlertDialog d) {
        d.show();
        shown(d);
    }

    void storageDenied() {
        open(new AlertDialog.Builder(this).setTitle("Storage permission")
                .setMessage("Alnoor Downloader needs storage permission to save downloads to your device.")
                .setPositiveButton("Open settings", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                                Uri.parse("package:" + getPackageName())));
                    }
                }).setNegativeButton("Cancel", null).create());
    }

    // ------------------------------------------------------------------ settings

    private View settings() {
        LinearLayout page = Ui.column(this);
        page.addView(header("Settings"));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = Ui.column(this);
        list.setPadding(dp(16), dp(4), dp(16), dp(16));
        scroll.addView(list);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        list.addView(Ui.section(this, "Appearance", null, null));
        appearance(list, "system", "System Default", "Follows your phone's setting");
        appearance(list, "light", "Light Theme (White)", "White backgrounds, dark text");
        appearance(list, "dark", "Dark Theme (Black)", "Black backgrounds, light text");

        list.addView(Ui.section(this, "Downloads", null, null));
        setting(list, "Max Simultaneous Downloads", String.valueOf(Task.prefs(this).getInt("max", 2)),
                new Runnable() {
                    public void run() {
                        choose("Max Simultaneous Downloads", new String[]{"1", "2", "3", "4", "5"}, new Pick() {
                            public void on(int which) {
                                Task.prefs(MainActivity.this).edit().putInt("max", which + 1).apply();
                                redraw();
                            }
                        });
                    }
                });
        final boolean wifi = Task.prefs(this).getBoolean("wifi", false);
        LinearLayout row = setting(list, "Wi-Fi Only Download", wifi ? "On" : "Off", new Runnable() {
            public void run() {
                Task.prefs(MainActivity.this).edit().putBoolean("wifi", !wifi).apply();
                redraw();
            }
        });
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setChecked(wifi);
        toggle.setClickable(false);                 // the whole row is the button
        toggle.setFocusable(false);
        row.removeViewAt(row.getChildCount() - 1);
        row.addView(toggle);

        list.addView(Ui.section(this, "Storage", null, null));
        setting(list, "Download Path", "Movies/" + Task.folder(this) + "  and  Music/" + Task.folder(this),
                new Runnable() {
                    public void run() {
                        ask("Folder name", Task.folder(MainActivity.this), new Text() {
                            public void on(String value) {
                                value = value.replaceAll("[^\\p{L}\\p{N} _-]", "").trim();
                                if (value.length() == 0) return;
                                Task.prefs(MainActivity.this).edit().putString("folder", value).apply();
                                redraw();
                            }
                        });
                    }
                });
        setting(list, "Clear Cache", "Remove temporary files", new Runnable() {
            public void run() {
                DownloadService.delete(getCacheDir());
                java.io.File work = new java.io.File(getExternalFilesDir(null), "work");
                java.io.File[] folders = work.listFiles();
                if (folders != null) for (java.io.File f : folders) {
                    boolean used = false;
                    for (Task t : Task.snapshot(MainActivity.this)) used |= f.getName().equals(String.valueOf(t.id));
                    if (!used) DownloadService.delete(f);
                }
                toast("Cache cleared");
            }
        });

        list.addView(Ui.section(this, "Privacy & background", null, null));
        setting(list, "Clear Browser Data", "Sign-ins, cookies and cache of the built-in browser", new Runnable() {
            public void run() {
                confirm("Clear browser data?", "You will be signed out of websites in the built-in browser.",
                        new Runnable() {
                            public void run() {
                                clearBrowser();
                            }
                        });
            }
        });
        setting(list, "Background & Notifications", "If your phone stops downloads, allow background use here",
                new Runnable() {
                    public void run() {
                        startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                                Uri.parse("package:" + getPackageName())));
                    }
                });

        list.addView(Ui.section(this, "App", null, null));
        setting(list, "Update YouTube engine", "Use this if downloads or search stop working", new Runnable() {
            public void run() {
                toast("Updating...");
                new Thread() {
                    @Override
                    public void run() {
                        String result = "Engine is up to date";
                        try {
                            YtDl.update(MainActivity.this);
                        } catch (Exception e) {
                            result = "Update failed. Check your internet.";
                        }
                        final String text = result;
                        handler.post(new Runnable() {
                            public void run() {
                                toast(text);
                            }
                        });
                    }
                }.start();
            }
        });
        setting(list, "About Alnoor Downloader", "Version 6.0", new Runnable() {
            public void run() {
                message("Alnoor Downloader 6.0", "Uses yt-dlp through youtubedl-android. Free software under "
                        + "GPL-3.0, with no warranty.\n\nDRM-protected content is not supported. Download only "
                        + "content you have the right to save.");
            }
        });
        setting(list, "Open-source Licences", "GPL-3.0 and the components used", new Runnable() {
            public void run() {
                choose("Licences", new String[]{"Components and source code", "GNU GPL version 3"}, new Pick() {
                    public void on(int which) {
                        String file = which == 0 ? "THIRD_PARTY.txt" : "LICENSE.txt";
                        message(which == 0 ? "Components" : "GNU GPL v3", asset(file));
                    }
                });
            }
        });
        return page;
    }

    private String asset(String name) {
        try {
            java.io.InputStream in = getAssets().open(name);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            in.close();
            return out.toString("UTF-8");
        } catch (java.io.IOException e) {
            return "Not available";
        }
    }

    private void clearBrowser() {
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        android.webkit.CookieManager.getInstance().flush();
        android.webkit.WebStorage.getInstance().deleteAllData();
        android.webkit.WebView web = new android.webkit.WebView(this);
        web.clearCache(true);
        web.destroy();
        browser = null;                 // its history goes too
        for (Task t : Task.snapshot(this)) if (t.control == null) t.cookie = "";
        Task.save(this);
        toast("Browser data cleared");
    }

    private void appearance(LinearLayout list, final String mode, String title, String value) {
        final boolean on = Ui.mode(this).equals(mode);
        LinearLayout row = setting(list, title, value, new Runnable() {
            public void run() {
                if (!on) chooseTheme(mode);
            }
        });
        RadioButton radio = new RadioButton(this);
        radio.setButtonTintList(android.content.res.ColorStateList.valueOf(on ? Ui.ACCENT : Ui.GREY));
        radio.setChecked(on);
        radio.setClickable(false);                  // the whole row is the button
        radio.setFocusable(false);
        row.removeViewAt(row.getChildCount() - 1);
        row.addView(radio);
        row.setContentDescription(title + (on ? ", selected" : ""));
    }

    private LinearLayout setting(LinearLayout list, String title, String value, Runnable action) {
        LinearLayout card = card();
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setMinimumHeight(dp(64));
        LinearLayout texts = Ui.column(this);
        texts.addView(Ui.label(this, title, 14, Ui.TEXT, true));
        texts.addView(Ui.label(this, value, 12, Ui.GREY, false));
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(Ui.label(this, "\u203A", 22, Ui.GREY, false));
        Ui.click(card, action);
        list.addView(card, Ui.margin(this, 0, 0, 0, 8));
        return card;
    }

    // ------------------------------------------------------------------ helpers

    void ask(String title, String value, final Text done) {
        ask(title, value, done, InputType.TYPE_CLASS_TEXT);
    }

    private void ask(String title, String value, final Text done, int type) {
        final EditText field = new EditText(this);
        field.setInputType(type);
        field.setText(value);
        open(new AlertDialog.Builder(this).setTitle(title).setView(field)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        done.on(field.getText().toString().trim());
                    }
                }).setNegativeButton("Cancel", null).create());
    }

    void choose(String title, String[] items, final Pick pick) {
        open(new AlertDialog.Builder(this).setTitle(title).setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int which) {
                pick.on(which);
            }
        }).create());
    }

    void message(String title, String text) {
        open(new AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null).create());
    }

    void confirm(String title, String text, final Runnable yes) {
        open(new AlertDialog.Builder(this).setTitle(title).setMessage(text)
                .setPositiveButton("Yes", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        yes.run();
                    }
                }).setNegativeButton("No", null).create());
    }

    String clipboard() {
        ClipData clip = ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
        CharSequence value = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToText(this);
        return value == null || value.length() == 0 ? null : value.toString().trim();
    }

    void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }
}
