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
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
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
    static final Pattern LINK = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);

    private final Handler handler = new Handler();
    private Library library;
    private Home homeTab;
    private Finder finder;
    private Cards cards;
    private String typed = "";      // what is in the Home box, kept across rebuilds
    private Browser browser;
    private FrameLayout content;
    private LinearLayout nav, downloadNotes;
    private Ui.Rows<Object> downloadRows;       // tasks, and the title over the finished ones
    private TextView downloadCount;
    private FrameLayout toggleSlot;
    private EditText input;
    private int screen = HOME;
    private boolean showCompleted = true, touching;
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
                if (unfinished() != badge) drawNav();
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        Ui.theme(this);                 // before anything is drawn
        super.onCreate(state);
        library = new Library(this);
        homeTab = new Home(this);
        cards = new Cards(this);
        finder = new Finder(this);
        frame();
        // Results that were not closed are still there.
        int open = state == null ? HOME : state.getInt("screen", HOME);
        show((open == HOME || open == RESULTS) && finder.has() ? RESULTS : open == RESULTS ? HOME : open);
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
        root.addView(nav, new LinearLayout.LayoutParams(-1, dp(86)));
        setContentView(root);
    }

    /** Redraws everything in the current theme, without restarting; the open screen stays. */
    private void retheme() {
        for (Dialog d : new ArrayList<Dialog>(dialogs)) if (d.isShowing()) d.cancel();     // old colours
        dialogs.clear();
        Ui.theme(this);
        if (browser != null) browser.hide();
        keepTyped();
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
        // The web page is not kept, so that comes back to Home.
        out.putInt("screen", screen == BROWSER ? HOME : screen);
        finder.save();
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
        finder.save();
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
        } else if (screen == RESULTS && finder.back()) {
            return;
        } else if (screen == RESULTS) {             // back out of the results: done with them
            closeResults();
        } else if (screen == BROWSER && browser.back()) {
            return;
        } else if (screen == PLAY && library.back()) {
            return;
        } else if (screen != HOME) goHome();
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

    void setInput(EditText box) {
        input = box;
    }

    void showResults() {
        show(RESULTS);
    }

    boolean showingResults() {
        return screen == RESULTS;
    }

    /** What is in the Home box survives redraws and visits to other screens. */
    private void keepTyped() {
        if (input != null && "home".equals(input.getTag())) typed = input.getText().toString();
    }

    private void closeResults() {
        finder.close();
        typed = "";
        input = null;
        show(HOME);
    }

    void redraw() {
        keepTyped();
        finder.remember();
        content.removeAllViews();
        downloadRows = null;
        input = null;
        if (browser != null && screen != BROWSER) browser.hide();
        drawNav();
        if (screen == PLAY) content.addView(library.view());
        else if (screen == RESULTS) content.addView(finder.view());
        else if (screen == DOWNLOADS) content.addView(downloads());
        else if (screen == SETTINGS) content.addView(settings());
        else if (screen == BROWSER) content.addView(browser.view());
        else {
            input = new EditText(this);
            input.setTag("home");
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

    /** The Home tab: the results that are still open, or the start page. */
    void goHome() {
        show(finder.has() ? RESULTS : HOME);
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

    void drawNav() {
        nav.removeAllViews();
        nav.setPadding(dp(8), dp(6), dp(8), dp(8));
        nav.setGravity(Gravity.CENTER_VERTICAL);
        String[] names = {"Home", "Downloads", "Browser", "Library"};
        int[] icons = {R.drawable.n_home, R.drawable.n_download, R.drawable.i_globe, R.drawable.n_library};
        int[][] colors = {{0xFF17C93A, 0xFF07852A}, {0xFF1191F5, 0xFF0848D8},
                {0xFF9444F5, 0xFF5B12D0}, {0xFFF59300, 0xFFD85C00}};
        int current = screen == DOWNLOADS ? 1 : screen == BROWSER ? 2 : screen == PLAY ? 3
                : screen == SETTINGS ? -1 : 0;
        badge = unfinished();
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            FrameLayout place = new FrameLayout(this);
            LinearLayout tile = Ui.column(this);
            tile.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, colors[i]);
            back.setCornerRadius(dp(18));
            if (i == current) back.setStroke(dp(3), Ui.dark ? 0xFFFFFFFF : 0xFF0B1452);     // where you are
            tile.setBackground(back);
            tile.setElevation(dp(3));
            tile.addView(Ui.icon(this, icons[i], 0xFFFFFFFF), new LinearLayout.LayoutParams(dp(30), dp(30)));
            TextView name = Ui.label(this, names[i], 12, 0xFFFFFFFF, true);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            Ui.cap(name, 12);
            tile.addView(name, new LinearLayout.LayoutParams(-1, -2));
            place.addView(tile, new FrameLayout.LayoutParams(-1, -1));
            if (i == 1 && badge > 0) {
                TextView count = Ui.label(this, badge > 9 ? "9+" : String.valueOf(badge), 10, 0xFFFFFFFF, true);
                count.setGravity(Gravity.CENTER);
                count.setBackground(Ui.shape(this, Ui.DANGER, 10, 0));
                count.setElevation(dp(4));
                FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(20), dp(20),
                        Gravity.RIGHT | Gravity.TOP);
                p.setMargins(0, dp(3), dp(6), 0);
                place.addView(count, p);
            }
            tile.setContentDescription(names[i] + " tab");
            tile.setSelected(i == current);
            Ui.click(tile, new Runnable() {
                public void run() {
                    library.close();
                    if (index == 2) browse(null);
                    else if (index == 1) show(DOWNLOADS);
                    else if (index == 3) show(PLAY);
                    else if (screen == RESULTS) {       // Home again: done with the results
                        closeResults();
                    } else goHome();
                }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
            p.leftMargin = p.rightMargin = dp(6);
            nav.addView(place, p);
        }
    }

    View header(String subtitle) {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(dp(16), dp(10), dp(14), dp(8));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout texts = Ui.column(this);
        texts.setPadding(dp(14), 0, 0, 0);
        TextView name = Ui.label(this, "Alnoor Downloader", 19, Ui.TEXT, true);
        Ui.cap(name, 20);
        texts.addView(name);
        texts.addView(Ui.label(this, subtitle, 13, Ui.GREY, true));
        bar.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (screen != SETTINGS) {
            ImageView gear = Ui.tap(this, R.drawable.i_gear, Ui.TEXT, "Settings", new Runnable() {
                public void run() {
                    library.close();
                    show(SETTINGS);
                }
            });
            gear.setBackground(Ui.shape(this, Ui.TINT, 24, 0));
            gear.setPadding(dp(11), dp(11), dp(11), dp(11));
            bar.addView(gear);
        }
        return bar;
    }

    void offlineCard(LinearLayout into) {
        empty(into, R.drawable.i_wifi, "No Internet Connection. Please check your network and try again.",
                "Retry", new Runnable() {
                    public void run() {
                        offline = !Ui.online(MainActivity.this);
                        if (offline) toast("Still offline");
                        redraw();
                        if (!offline && screen == RESULTS) finder.retry();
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
            } else finder.search(text);
            return;
        }
        String link = m.group();
        if (!Ui.online(this)) {
            offline = true;
            show(HOME);
            return;
        }
        offline = false;
        Uri u = Uri.parse(link);
        if (String.valueOf(u.getHost()).contains("youtube.") && String.valueOf(u.getPath()).startsWith("/playlist")) {
            finder.search(link);
        } else {
            // A plain file is named after itself; other links get their title from the site.
            String path = String.valueOf(u.getPath());
            boolean file = path.toLowerCase(Locale.US).matches(".*\\.(mp4|m4v|webm|mkv|mov|mp3|m4a)$");
            download(link, file ? YtDl.titleOf(path) : "video", "");
        }
    }

    /** Puts several videos in the list at once, keeping their order. */
    void enqueue(List<YouTube.Video> picked, boolean audio, int height, int bitrate, String label) {
        List<Task> tasks = new ArrayList<Task>();
        for (YouTube.Video v : picked) {
            String link = "https://www.youtube.com/watch?v=" + v.id;
            Task old = Task.unfinished(this, link, audio, height, bitrate);
            if (old != null) {                  // already in the list: just resume it
                DownloadService.start(this, old);
                continue;
            }
            tasks.add(task(link, v.title, v.image, audio, height, bitrate, label));
        }
        // Newest goes on top of the list, so add backwards to keep the order.
        Collections.reverse(tasks);
        for (Task task : tasks) Task.add(this, task);
        Collections.reverse(tasks);
        for (Task task : tasks) DownloadService.start(this, task);
        toast(picked.size() == 1 ? "Download started" : picked.size() + " downloads started");
        askNotifications();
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

    // ------------------------------------------------------------------ starting downloads

    void download(String url, String title, String image) {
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
        Sheet.forVideo(this, link, title, image, from, new Sheet.Choice() {
                    public void on(boolean audio, int height, int bitrate, String label, String name, String picture) {
                        Task old = Task.unfinished(MainActivity.this, link, audio, height, bitrate);
                        if (old != null) {
                            DownloadService.start(MainActivity.this, old);
                            toast("This is already in your downloads");
                            if (screen != BROWSER && screen != RESULTS) openDownloads();
                            else redraw();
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
                        if (screen != BROWSER && screen != RESULTS) openDownloads();
                        else if (screen == RESULTS) drawNav();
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
        ListView list = Ui.list(this);
        list.setPadding(dp(16), dp(4), dp(16), dp(16));
        downloadNotes = Ui.column(this);        // "no connection", "no downloads yet"
        list.addHeaderView(downloadNotes, null, false);
        downloadRows = new Ui.Rows<Object>() {
            @Override
            public View getView(int i, View old, ViewGroup parent) {
                FrameLayout space = new FrameLayout(MainActivity.this);
                Object item = items.get(i);
                if (item instanceof Task) {
                    space.setPadding(0, dp(8), 0, 0);
                    space.addView(taskCard((Task) item));
                } else {
                    space.addView(completedTitle());
                }
                return space;
            }
        };
        list.setAdapter(downloadRows);
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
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
        if (downloadRows == null) return;
        List<Task> all = Task.snapshot(this);
        String now = taskState() + Ui.online(this) + showCompleted;
        if (!force && now.equals(signature)) return;     // nothing changed
        signature = now;
        toggleSlot.removeAllViews();
        toggleSlot.addView(marking ? markBar() : pauseButton(), new FrameLayout.LayoutParams(-1, -2));
        downloadNotes.removeAllViews();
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
            downloadNotes.addView(banner, Ui.margin(this, 0, 8, 0, 0));
        }
        List<Object> rows = new ArrayList<Object>(open);
        if (!done.isEmpty()) {
            rows.add("completed");
            if (showCompleted) rows.addAll(done);
        }
        downloadRows.show(rows);
        if (all.isEmpty()) {
            empty(downloadNotes, R.drawable.i_download, "No downloads yet", "Search Videos", new Runnable() {
                public void run() {
                    goHome();
                }
            });
        }
    }

    private View completedTitle() {
        TextView title = Ui.label(this, "Downloaded (Completed)  " + (showCompleted ? "\u25BE" : "\u25B8"),
                14, Ui.TEXT, true);
        title.setPadding(0, dp(14), 0, dp(4));
        Ui.click(title, new Runnable() {
            public void run() {
                showCompleted = !showCompleted;
                fillDownloads(true);
            }
        });
        return title;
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
        setting(list, "About Alnoor Downloader", "Version 7.1", new Runnable() {
            public void run() {
                message("Alnoor Downloader 7.1", "Uses yt-dlp through youtubedl-android. Free software under "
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

    void ask(String title, String value, final Text done, int type) {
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
