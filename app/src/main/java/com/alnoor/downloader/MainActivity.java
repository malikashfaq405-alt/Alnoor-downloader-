package com.alnoor.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.io.ByteArrayInputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Alnoor Downloader screens. GPL-3.0. */
public class MainActivity extends Activity {
    static final int BG = 0xFF1A212B, TOP = 0xFF232C37, CARD = 0xFF262F3B, LINE = 0xFF3B4655;
    static final int GREEN = 0xFF2FD39A, BUTTON = 0xFF1F9563, WHITE = 0xFFF2F4F7, GREY = 0xFF9AA5B4;
    private static final int GOLD = 0xFFE5B94E, RED = 0xFFF06A6A;
    private static final int HOME = 0, BROWSER = 1, STREAMS = 2, DOWNLOADS = 3, SETTINGS = 4, SEARCH = 5;
    private static final Pattern LINK = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEDIA = Pattern.compile("\\.(mp4|webm|mkv|mp3|m4a|m3u8|mpd)$", Pattern.CASE_INSENSITIVE);
    private static final String[] ADS = {"doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "google-analytics.com", "googletagmanager.com", "googletagservices.com",
            "amazon-adsystem.com", "adnxs.com", "taboola.com", "outbrain.com", "popads.net", "popcash.net",
            "propellerads.com", "adsterra.com", "exoclick.com", "juicyads.com", "mgid.com", "revcontent.com",
            "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com", "openx.net", "scorecardresearch.com",
            "quantserve.com", "hotjar.com", "adsafeprotected.com", "moatads.com", "onclickads.net",
            "trafficjunky.net", "clickadu.com", "hilltopads.net", "admob.com", "unityads.unity3d.com"};

    private final Handler handler = new Handler();
    private final ArrayList<String> found = new ArrayList<String>();
    private FrameLayout content;
    private LinearLayout nav, downloads;
    private TextView downloadsTitle, badge, foundButton;
    private EditText input, address;
    private WebView web;
    private String pageUrl;
    private int tab = HOME;
    private boolean touching;
    private SearchScreen results;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        int action = e.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) touching = true;
        else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
            touching = false;
        }
        return super.dispatchTouchEvent(e);
    }

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (!touching) fillDownloads();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(TOP);
        getWindow().setNavigationBarColor(TOP);
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(line());
        nav = row();
        nav.setBackgroundColor(TOP);
        root.addView(nav, new LinearLayout.LayoutParams(-1, dp(62)));
        setContentView(root);
        show(HOME);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        if (state == null) handleShare(getIntent());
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
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
    }

    @Override
    public void onBackPressed() {
        if (tab == BROWSER && web != null && web.canGoBack()) web.goBack();
        else if (tab != HOME) show(HOME);
        else super.onBackPressed();
    }

    private void handleShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        if ((intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        String link = firstLink(intent.getStringExtra(Intent.EXTRA_TEXT));
        show(HOME);
        if (link == null) {
            toast("The shared text has no web link");
            return;
        }
        input.setText(link);
        analyze(link, false, null);
    }

    // ------------------------------------------------------------------ navigation

    private void show(int index) {
        tab = index;
        String typed = input == null ? "" : input.getText().toString();
        content.removeAllViews();
        downloads = null;
        downloadsTitle = null;
        foundButton = null;
        drawNav();
        if (index == SEARCH) {
            content.addView(results().view());
            return;
        }
        if (index == BROWSER) {
            showBrowser();
            return;
        }
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        scroll.addView(page);
        content.addView(scroll);
        if (index == HOME) showHome(page, typed);
        else {
            page.setPadding(dp(16), dp(16), dp(16), dp(16));
            if (index == STREAMS) showStreams(page);
            else if (index == DOWNLOADS) {
                downloadsTitle = label("Downloads", 19, WHITE, true);
                page.addView(downloadsTitle);
                downloads = column();
                page.addView(downloads);
            } else showSettings(page);
        }
        fillDownloads();
    }

    private SearchScreen results() {
        if (results == null) results = new SearchScreen(this);
        return results;
    }

    void openDownloads() {
        show(DOWNLOADS);
    }

    private void searchYouTube(String words) {
        show(SEARCH);
        results().search(words);
    }

    private void drawNav() {
        nav.removeAllViews();
        String[] names = {"Home", "Browser", "Streams", "Downloads", "Settings"};
        int[] icons = {R.drawable.i_home, R.drawable.i_globe, R.drawable.i_live, R.drawable.i_download,
                R.drawable.i_settings};
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            int color = i == tab ? GREEN : GREY;
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            View mark = new View(this);
            mark.setBackgroundColor(i == tab ? GREEN : Color.TRANSPARENT);
            item.addView(mark, new LinearLayout.LayoutParams(dp(52), dp(2)));
            FrameLayout holder = new FrameLayout(this);
            holder.addView(image(icons[i], color), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
            if (i == DOWNLOADS) {
                badge = label("", 10, Color.BLACK, true);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(shape(GREEN, 9, 0));
                badge.setVisibility(View.GONE);
                holder.addView(badge, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.RIGHT | Gravity.TOP));
            }
            item.addView(holder, new LinearLayout.LayoutParams(dp(48), dp(34)));
            item.addView(label(names[i], 11, color, false));
            click(item, new Runnable() {
                public void run() {
                    show(index);
                }
            });
            nav.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
    }

    // ------------------------------------------------------------------ home

    private void showHome(LinearLayout page, String typed) {
        LinearLayout top = column();
        top.setBackgroundColor(TOP);
        top.setPadding(dp(16), dp(12), dp(16), dp(12));
        page.addView(top);

        LinearLayout header = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        header.addView(logo, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView name = label("Alnoor\nDownloader", 18, WHITE, true);
        name.setPadding(dp(8), 0, 0, 0);
        header.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(headerIcon(R.drawable.i_search, new Runnable() {
            public void run() {
                input.requestFocus();
                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input, 0);
            }
        }));
        header.addView(headerIcon(R.drawable.i_bookmark, new Runnable() {
            public void run() {
                bookmarks();
            }
        }));
        header.addView(headerIcon(R.drawable.i_settings, go(SETTINGS)));
        header.addView(headerIcon(R.drawable.i_history, go(DOWNLOADS)));
        top.addView(header);

        LinearLayout search = row();
        search.setBackground(shape(CARD, 10, LINE));
        search.setPadding(dp(10), dp(6), dp(6), dp(6));
        search.addView(image(R.drawable.i_search, GREY), new LinearLayout.LayoutParams(dp(20), dp(20)));
        input = new EditText(this);
        input.setHint("Paste link or search YouTube...");
        input.setHintTextColor(GREY);
        input.setTextColor(WHITE);
        input.setTextSize(13);
        input.setSingleLine(true);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setImeOptions(EditorInfo.IME_ACTION_GO);
        input.setText(typed);
        input.setPadding(dp(8), 0, dp(4), 0);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                submit();
                return true;
            }
        });
        search.addView(input, new LinearLayout.LayoutParams(0, dp(38), 1));
        ImageView paste = image(R.drawable.i_clipboard, GREY);
        paste.setPadding(dp(8), dp(8), dp(8), dp(8));
        paste.setBackground(shape(TOP, 8, LINE));
        click(paste, new Runnable() {
            public void run() {
                String link = clipboardLink();
                if (link == null) toast("No link found in the clipboard");
                else input.setText(link);
            }
        });
        search.addView(paste, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView button = label("GO / Download", 13, WHITE, true);
        button.setGravity(Gravity.CENTER);
        button.setBackground(shape(BUTTON, 8, 0));
        button.setPadding(dp(10), 0, dp(10), 0);
        click(button, new Runnable() {
            public void run() {
                submit();
            }
        });
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-2, dp(38));
        gp.leftMargin = dp(6);
        search.addView(button, gp);
        top.addView(search, margin(12, 0));

        LinearLayout chips = row();
        chips.addView(chip(R.drawable.i_live, "Detect Streams", GREEN, go(STREAMS)), weight(1.1f));
        chips.addView(chip(R.drawable.i_shield, "AdBlock", RED, go(BROWSER)), weight(1.15f));
        chips.addView(chip(R.drawable.i_live, "Live Capture", RED, new Runnable() {
            public void run() {
                liveDialog();
            }
        }), weight(1f));
        chips.addView(chip(R.drawable.i_globe, "Proxy", 0xFF4FC3F7, new Runnable() {
            public void run() {
                proxyDialog();
            }
        }), weight(.8f));
        top.addView(chips, margin(10, 0));
        page.addView(line());

        LinearLayout body = column();
        body.setPadding(dp(16), dp(14), dp(16), dp(16));
        page.addView(body);
        body.addView(label("Supported Platforms & Sites", 15, WHITE, true));
        String[][] sites = {
                {"YouTube", "YT", "#E02424", "https://m.youtube.com"},
                {"Facebook", "FB", "#1877F2", "https://m.facebook.com/watch"},
                {"Instagram", "IG", "#C13584", "https://www.instagram.com"},
                {"TikTok", "TT", "#0B0B0F", "https://www.tiktok.com"},
                {"Twitter/X", "X", "#1D9BF0", "https://x.com"},
                {"Vimeo", "Vm", "#17A9D6", "https://vimeo.com/watch"},
                {"DailyMotion", "DM", "#1565D8", "https://www.dailymotion.com"},
                {"Live Streams", "\u25B6", "#E5484D", ""}};
        LinearLayout line = null;
        for (int i = 0; i < sites.length; i++) {
            if (i % 4 == 0) {
                line = row();
                body.addView(line, margin(10, 0));
            }
            final String[] s = sites[i];
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView tile = label(s[1], 17, Color.WHITE, true);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(shape(Color.parseColor(s[2]), 12, 0));
            cell.addView(tile, new LinearLayout.LayoutParams(dp(44), dp(44)));
            TextView title = label(s[0], 12, WHITE, false);
            title.setGravity(Gravity.CENTER);
            cell.addView(title, margin(4, 0));
            click(cell, new Runnable() {
                public void run() {
                    if (s[3].length() == 0) liveDialog();
                    else browse(s[3]);
                }
            });
            line.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }

        LinearLayout status = row();
        status.setBackground(shape(CARD, 10, LINE));
        status.setPadding(dp(10), dp(8), dp(10), dp(8));
        status.addView(statusItem(R.drawable.i_live, "M3U8 Stream Grabber", "(Ready)"), weight(1f));
        status.addView(statusItem(R.drawable.i_shield, "Browser Ad Blocker",
                adBlock() ? "(On)" : "(Off)"), weight(1f));
        body.addView(status, margin(14, 0));

        LinearLayout head = row();
        downloadsTitle = label("Downloads", 16, WHITE, true);
        head.addView(downloadsTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView all = label("View All", 13, GREEN, false);
        all.setPadding(dp(10), dp(6), 0, dp(6));
        click(all, go(DOWNLOADS));
        head.addView(all);
        body.addView(head, margin(12, 0));
        downloads = column();
        body.addView(downloads);

        LinearLayout a = row();
        a.addView(feature(R.drawable.i_shield, "Built-in AdBlock Browser",
                "Web browser with ad and pop-up blocker", go(BROWSER)), tile(0));
        a.addView(feature(R.drawable.i_live, "M3U8 Grabber",
                "Stream detector & downloader", go(STREAMS)), tile(8));
        body.addView(a, margin(10, 0));
        LinearLayout b = row();
        b.addView(feature(R.drawable.i_music, "Audio Extractor",
                "Save only the audio (MP3 / M4A)", new Runnable() {
                    public void run() {
                        audioDialog();
                    }
                }), tile(0));
        b.addView(feature(R.drawable.i_wifi, "Network & Proxy",
                "yt-dlp engine, multi-thread and proxy", new Runnable() {
                    public void run() {
                        proxyDialog();
                    }
                }), tile(8));
        body.addView(b, margin(8, 0));
    }

    private void submit() {
        String text = input.getText().toString().trim();
        if (text.length() == 0) {
            toast("Paste a link or type a search");
            return;
        }
        String link = firstLink(text);
        if (link != null) analyze(link, false, null);
        else if (text.indexOf(' ') < 0 && text.indexOf('.') > 0) browse(toUrl(text));
        else searchYouTube(text);
    }

    private static String toUrl(String text) {
        if (text.startsWith("http://") || text.startsWith("https://")) return text;
        if (text.indexOf(' ') < 0 && text.indexOf('.') > 0) return "https://" + text;
        return "https://duckduckgo.com/?q=" + Uri.encode(text);
    }

    private LinearLayout statusItem(int icon, String title, String state) {
        LinearLayout item = row();
        item.addView(image(icon, GREEN), new LinearLayout.LayoutParams(dp(22), dp(22)));
        LinearLayout texts = column();
        texts.setPadding(dp(8), 0, 0, 0);
        texts.addView(label(title, 11, WHITE, false));
        texts.addView(label(state, 11, GREEN, false));
        item.addView(texts);
        return item;
    }

    private LinearLayout feature(int icon, String title, String about, Runnable action) {
        LinearLayout card = row();
        card.setGravity(Gravity.TOP);
        card.setBackground(shape(CARD, 10, LINE));
        card.setPadding(dp(9), dp(10), dp(9), dp(10));
        ImageView i = image(icon, GREEN);
        i.setPadding(dp(5), dp(5), dp(5), dp(5));
        i.setBackground(shape(0x332FD39A, 7, 0));
        card.addView(i, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout texts = column();
        texts.setPadding(dp(8), 0, 0, 0);
        texts.addView(label(title, 12, WHITE, true));
        texts.addView(label(about, 11, GREY, false));
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        click(card, action);
        return card;
    }

    private LinearLayout chip(int icon, String text, int color, Runnable action) {
        LinearLayout chip = row();
        chip.setGravity(Gravity.CENTER);
        chip.setBackground(shape(CARD, 7, LINE));
        chip.setPadding(dp(3), dp(6), dp(3), dp(6));
        chip.addView(image(icon, color), new LinearLayout.LayoutParams(dp(14), dp(14)));
        TextView t = label(text, 10, WHITE, false);
        t.setSingleLine(true);
        t.setPadding(dp(3), 0, 0, 0);
        chip.addView(t);
        click(chip, action);
        return chip;
    }

    // ------------------------------------------------------------------ download cards

    private void fillDownloads() {
        List<Task> all = Task.all(this);
        int busy = 0;
        for (Task t : all) if (t.state == Task.RUNNING || t.state == Task.SAVING || t.state == Task.QUEUED) busy++;
        if (badge != null) {
            badge.setText(String.valueOf(busy));
            badge.setVisibility(busy > 0 ? View.VISIBLE : View.GONE);
        }
        if (downloads == null) return;
        downloadsTitle.setText("Downloads (" + all.size() + ")");
        downloads.removeAllViews();
        int limit = tab == HOME ? 2 : all.size();
        for (int i = 0; i < all.size() && i < limit; i++) downloads.addView(taskCard(all.get(i)), margin(8, 0));
        if (all.isEmpty()) {
            TextView empty = label("No downloads yet. Paste a link above.", 13, GREY, false);
            empty.setBackground(shape(CARD, 10, LINE));
            empty.setPadding(dp(14), dp(18), dp(14), dp(18));
            downloads.addView(empty, margin(8, 0));
        }
    }

    private View taskCard(final Task t) {
        LinearLayout card = row();
        card.setBackground(shape(CARD, 10, LINE));
        card.setPadding(dp(10), dp(10), dp(10), dp(10));

        ImageView pic = new ImageView(this);
        pic.setBackground(shape(0xFF3A4452, 8, LINE));
        java.io.File thumb = DownloadService.thumb(this, t);
        if (thumb.exists()) {
            pic.setImageBitmap(BitmapFactory.decodeFile(thumb.getPath()));
            pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else {
            pic.setImageResource(t.audioOnly ? R.drawable.i_music : t.hls ? R.drawable.i_live : R.drawable.i_download);
            pic.setColorFilter(GREY);
            pic.setPadding(dp(20), dp(12), dp(20), dp(12));
        }
        card.addView(pic, new LinearLayout.LayoutParams(dp(78), dp(58)));

        LinearLayout info = column();
        info.setPadding(dp(10), 0, dp(6), 0);
        TextView title = label(t.title, 13, WHITE, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        final Engine.Control control = t.control;
        final boolean running = t.state == Task.RUNNING && control != null;
        final boolean waiting = t.state == Task.QUEUED && control != null;
        boolean live = running && control.live;
        String tag = live ? "LIVE CAPTURING" : t.quality.length() > 0 ? t.quality : t.ytdlp ? "YT-DLP" : t.hls ? "M3U8 HLS"
                : t.audioOnly ? "AUDIO" : "DIRECT";
        TextView badgeView = label(tag, 10, live ? GREEN : GOLD, true);
        badgeView.setPadding(dp(5), dp(1), dp(5), dp(1));
        badgeView.setBackground(shape(live ? 0x332FD39A : 0x33E5B94E, 4, live ? GREEN : 0x66E5B94E));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.topMargin = dp(3);
        info.addView(badgeView, bp);

        String detail;
        if (running && t.ytdlp) {
            detail = t.note.length() > 60 ? t.note.substring(0, 60) : t.note;
        } else if (running) {
            long now = System.currentTimeMillis(), done = control.done.get();
            if (t.speedTime == 0) {
                t.speedTime = now;
                t.speedBytes = done;
            } else if (now - t.speedTime >= 900) {
                t.speed = Math.max(0, done - t.speedBytes) * 1000 / (now - t.speedTime);
                t.speedTime = now;
                t.speedBytes = done;
            }
            if (t.hls && control.parts > 0 && !control.live) t.percent = control.partsDone * 100 / control.parts;
            else if (control.total > 0) t.percent = (int) (done * 100 / control.total);
            detail = size(t.speed) + "/s  (" + size(done) + (control.total > 0 ? " / " + size(control.total) : "") + ")";
            if (live) {
                long s = (now - t.started) / 1000;
                detail += String.format(Locale.US, "  %02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
            }
        } else if (waiting) detail = "Waiting in queue...";
        else if (t.state == Task.SAVING) detail = "Saving to Gallery...";
        else if (t.state == Task.DONE) detail = size(t.size) + " \u2022 Saved, tap to open";
        else if (t.state == Task.FAILED) detail = t.error;
        else detail = "Paused at " + t.percent + "%";

        if (!live && t.state != Task.DONE) {
            ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            p.setProgress(t.percent);
            p.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
            LinearLayout bar = row();
            bar.addView(p, new LinearLayout.LayoutParams(0, dp(14), 1));
            TextView pc = label(" " + t.percent + "%", 11, WHITE, false);
            bar.addView(pc);
            info.addView(bar);
        }
        info.addView(label(detail, 11, t.state == Task.FAILED ? RED : GREY, false));
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        if (t.state != Task.DONE && t.state != Task.SAVING) {
            ImageView act = image(running || waiting ? R.drawable.i_pause : R.drawable.i_play, WHITE);
            act.setPadding(dp(7), dp(7), dp(7), dp(7));
            act.setBackground(shape(0xFF384252, 16, LINE));
            click(act, new Runnable() {
                public void run() {
                    if (t.control != null) t.control.stop = true;    // pause, or finish a live capture
                    else DownloadService.start(MainActivity.this, t);
                    fillDownloads();
                }
            });
            card.addView(act, new LinearLayout.LayoutParams(dp(32), dp(32)));
        }
        click(card, new Runnable() {
            public void run() {
                if (t.state == Task.DONE) open(t);
                else remove(t);
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                remove(t);
                return true;
            }
        });
        return card;
    }

    private void open(Task t) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(t.uri), t.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            toast("Could not open this file");
        }
    }

    private void remove(final Task t) {
        confirm("Remove from list?", t.state == Task.DONE ? "The file stays in your Gallery."
                : "The download will be cancelled.", new Runnable() {
            public void run() {
                t.cancelled = true;
                if (t.control != null) t.control.stop = true;
                else DownloadService.delete(DownloadService.work(MainActivity.this, t));
                DownloadService.thumb(MainActivity.this, t).delete();
                Task.remove(MainActivity.this, t);
                Task.save(MainActivity.this);
                fillDownloads();
            }
        });
    }

    // ------------------------------------------------------------------ analysing a link

    private static boolean isSite(String url) {
        String host = String.valueOf(Uri.parse(url).getHost()).toLowerCase(Locale.US);
        for (String d : new String[]{"youtube.com", "youtu.be", "facebook.com", "fb.watch", "instagram.com",
                "tiktok.com", "twitter.com", "x.com", "vimeo.com", "dailymotion.com", "dai.ly"}) {
            if (matches(host, d)) return true;
        }
        return false;
    }

    private static boolean isYouTube(String url) {
        String host = String.valueOf(Uri.parse(url).getHost()).toLowerCase(Locale.US);
        return matches(host, "youtube.com") || matches(host, "youtu.be");
    }

    private void youtubePage(final String url) {
        Uri u = Uri.parse(url);
        String path = String.valueOf(u.getPath());
        String words = path.startsWith("/results") ? u.getQueryParameter("search_query") : null;
        if (words != null) {
            searchYouTube(words);
        } else if (path.startsWith("/playlist")) {
            searchYouTube(url);
        } else if (path.startsWith("/watch") || path.startsWith("/shorts/") || url.contains("youtu.be/")) {
            choose("Download", new String[]{"This video", "Choose from the videos on this page"}, new Pick() {
                public void on(int which) {
                    if (which == 0) offerSite(url, false);
                    else collectVideos();
                }
            });
        } else collectVideos();
    }

    /** Home, channel and other YouTube pages: list the video links that are on the screen. */
    private void collectVideos() {
        web.evaluateJavascript("(function(){var seen={},a=[];"
                + "document.querySelectorAll('a[href*=\"/watch?\"],a[href*=\"/shorts/\"]').forEach(function(e){"
                + "var m=e.href.match(/(?:[?&]v=|\\/shorts\\/)([\\w-]{11})/);if(!m)return;"
                + "var box=e.closest('ytm-video-with-context-renderer,ytm-compact-video-renderer,"
                + "ytm-rich-item-renderer,ytm-shorts-lockup-view-model,yt-lockup-view-model')||e;"
                + "var h=box.querySelector('h3,h4');"
                + "var t=((h&&h.textContent)||e.getAttribute('aria-label')||e.getAttribute('title')||'').trim();"
                + "if(!seen[m[1]]){seen[m[1]]={id:m[1],title:t};a.push(seen[m[1]])}"
                + "else if(!seen[m[1]].title)seen[m[1]].title=t});return a})()",
                new ValueCallback<String>() {
                    public void onReceiveValue(String value) {
                        List<SearchScreen.Video> list = new ArrayList<SearchScreen.Video>();
                        try {
                            JSONArray a = new JSONArray(value);
                            for (int i = 0; i < a.length(); i++) {
                                String title = a.getJSONObject(i).optString("title");
                                list.add(new SearchScreen.Video(a.getJSONObject(i).getString("id"),
                                        title.length() > 0 ? title : "YouTube video " + (i + 1)));
                            }
                        } catch (Exception ignored) {
                        }
                        show(SEARCH);
                        results().showFound(list);
                    }
                });
    }

    private void offerSite(final String link, boolean audioOnly) {
        if (audioOnly) {
            addSite(link, true, 0);
            return;
        }
        final int[] heights = {0, 1080, 720, 480, 360, -1};
        choose("Download", new String[]{"Best quality", "1080p", "720p", "480p", "360p", "Audio only (MP3)"},
                new Pick() {
                    public void on(int which) {
                        addSite(link, heights[which] < 0, Math.max(0, heights[which]));
                    }
                });
    }

    private void addSite(String link, boolean audioOnly, int height) {
        queueVideo(link, String.valueOf(Uri.parse(link).getHost()).replace("www.", "") + " video",
                audioOnly, height);
        toast("Download started");
        if (tab != DOWNLOADS) show(DOWNLOADS);
        else fillDownloads();
    }

    void queueVideo(String link, String title, boolean audioOnly, int height) {
        Task t = new Task();
        t.id = Task.newId();
        t.url = link;
        t.title = clean(title + ".mp4");
        t.quality = audioOnly ? "MP3" : height > 0 ? height + "p" : "BEST";
        t.ytdlp = true;
        t.audioOnly = audioOnly;
        t.height = height;
        Task.add(this, t);
        DownloadService.start(this, t);
    }

    private void analyze(final String link, final boolean audioOnly, final String referer) {
        if (isSite(link)) {
            offerSite(link, audioOnly);
            return;
        }
        toast("Checking the link...");
        final String agent = WebSettings.getDefaultUserAgent(this);
        Task.prefs(this).edit().putString("agent", agent).apply();
        final String cookie = CookieManager.getInstance().getCookie(link);
        new Thread() {
            @Override
            public void run() {
                String error = null, type = "", name = "";
                Engine.Playlist playlist = null;
                try {
                    Engine.Net net = DownloadService.net(MainActivity.this, cookie, referer, agent);
                    String path = String.valueOf(Uri.parse(link).getPath()).toLowerCase(Locale.US);
                    if (!path.endsWith(".m3u8")) {
                        HttpURLConnection c = net.open(link, "bytes=0-0");
                        type = String.valueOf(c.getContentType()).toLowerCase(Locale.US).split(";")[0];
                        name = URLUtil.guessFileName(c.getURL().toString(),
                                c.getHeaderField("Content-Disposition"), type);
                        c.disconnect();
                    }
                    if (path.endsWith(".m3u8") || type.contains("mpegurl")) {
                        playlist = Engine.parse(net.text(link), link);
                    }
                } catch (Exception e) {
                    error = "Could not open the link: " + e.getMessage();
                }
                final String problem = error, mime = type, file = name;
                final Engine.Playlist list = playlist;
                handler.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (problem != null) toast(problem);
                        else if (list != null) offerStream(link, list, audioOnly, cookie, referer);
                        else if (mime.startsWith("video/") || mime.startsWith("audio/")
                                || (mime.equals("application/octet-stream") && isMedia(link))) {
                            offerFile(link, file, mime, audioOnly, cookie, referer);
                        } else if (mime.contains("dash+xml")) {
                            toast("MPD (DASH) streams are not supported yet");
                        } else {
                            choose("This is a web page", new String[]{"Try to download its video",
                                    "Open in browser"}, new Pick() {
                                public void on(int which) {
                                    if (which == 0) offerSite(link, audioOnly);
                                    else browse(link);
                                }
                            });
                        }
                    }
                });
            }
        }.start();
    }

    private void offerFile(final String link, String name, final String mime, final boolean audioOnly,
                           final String cookie, final String referer) {
        final String title = clean(name);
        if (mime.startsWith("audio/") || audioOnly) {
            add(link, null, title, "", mime, false, true, cookie, referer);
            return;
        }
        choose(title, new String[]{"Video", "Audio only (M4A)"}, new Pick() {
            public void on(int which) {
                add(link, null, title, "", mime, false, which == 1, cookie, referer);
            }
        });
    }

    private void offerStream(final String link, final Engine.Playlist p, final boolean audioOnly,
                             final String cookie, final String referer) {
        if (p.encrypted) {
            toast("This stream is encrypted/protected and is not supported");
            return;
        }
        final String title = clean("Stream " + Uri.parse(link).getHost());
        if (p.variants.isEmpty()) {
            add(link, null, title, "", "", true, audioOnly, cookie, referer);
            return;
        }
        if (audioOnly) {
            Engine.Variant v = p.variants.get(p.variants.size() - 1);
            add(v.url, v.audioUrl, title, "", "", true, true, cookie, referer);
            return;
        }
        String[] names = new String[p.variants.size()];
        for (int i = 0; i < names.length; i++) names[i] = p.variants.get(i).label;
        choose("Choose quality", names, new Pick() {
            public void on(int which) {
                Engine.Variant v = p.variants.get(which);
                add(v.url, v.audioUrl, title, v.label, "", true, false, cookie, referer);
            }
        });
    }

    private void add(String url, String audioUrl, String title, String quality, String mime, boolean hls,
                     boolean audioOnly, String cookie, String referer) {
        Task t = new Task();
        t.id = Task.newId();
        t.url = url;
        t.audioUrl = audioUrl;
        t.title = title;
        t.quality = quality;
        t.mime = mime;
        t.hls = hls;
        t.audioOnly = audioOnly;
        t.cookie = cookie;
        t.referer = referer;
        Task.add(this, t);
        DownloadService.start(this, t);
        toast("Download started");
        if (tab != DOWNLOADS) show(DOWNLOADS);
        else fillDownloads();
    }

    private static String clean(String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0 && name.length() - dot <= 5) name = name.substring(0, dot);
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (name.length() > 70) name = name.substring(0, 70);
        return name.length() == 0 ? "video" : name;
    }

    // ------------------------------------------------------------------ browser and streams

    private void browse(String url) {
        show(BROWSER);
        web.loadUrl(url);
    }

    private boolean adBlock() {
        return Task.prefs(this).getBoolean("adblock", true);
    }

    private static boolean matches(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    private void showBrowser() {
        LinearLayout page = column();
        LinearLayout bar = row();
        bar.setBackgroundColor(TOP);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));
        bar.addView(headerIcon(R.drawable.i_back, new Runnable() {
            public void run() {
                if (web.canGoBack()) web.goBack();
            }
        }));
        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextSize(13);
        address.setTextColor(WHITE);
        address.setHintTextColor(GREY);
        address.setHint("Search or type address");
        address.setSelectAllOnFocus(true);
        address.setBackground(shape(CARD, 10, LINE));
        address.setPadding(dp(10), 0, dp(10), 0);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                String text = address.getText().toString().trim();
                if (text.length() > 0) web.loadUrl(toUrl(text));
                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(address.getWindowToken(), 0);
                return true;
            }
        });
        bar.addView(address, new LinearLayout.LayoutParams(0, dp(40), 1));
        bar.addView(headerIcon(R.drawable.i_refresh, new Runnable() {
            public void run() {
                web.reload();
            }
        }));
        bar.addView(headerIcon(R.drawable.i_bookmark, new Runnable() {
            public void run() {
                addBookmark();
            }
        }));
        page.addView(bar);
        if (web == null) createWebView();
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        page.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        foundButton = label("", 14, WHITE, true);
        foundButton.setGravity(Gravity.CENTER);
        foundButton.setBackgroundColor(BUTTON);
        click(foundButton, new Runnable() {
            public void run() {
                String current = web.getUrl();
                if (current != null && isYouTube(current)) {
                    youtubePage(current);
                    return;
                }
                if (current != null && isSite(current)) {
                    offerSite(current, false);
                    return;
                }
                scanVideoTags(new Runnable() {
                    public void run() {
                        show(STREAMS);
                    }
                });
            }
        });
        page.addView(foundButton, new LinearLayout.LayoutParams(-1, dp(44)));
        content.addView(page);
        if (web.getUrl() != null) address.setText(web.getUrl());
        updateFound();
    }

    /** Some players set the video address without a recognisable file name. */
    private void scanVideoTags(final Runnable then) {
        web.evaluateJavascript("(function(){var a=[];document.querySelectorAll('video,audio,source')"
                + ".forEach(function(e){var s=e.currentSrc||e.src;if(s&&s.indexOf('http')==0)a.push(s)});return a})()",
                new ValueCallback<String>() {
                    public void onReceiveValue(String value) {
                        try {
                            JSONArray a = new JSONArray(value);
                            for (int i = 0; i < a.length(); i++) remember(a.getString(i));
                        } catch (Exception ignored) {
                        }
                        then.run();
                    }
                });
    }

    private void remember(String url) {
        if (!found.contains(url) && found.size() < 60) found.add(0, url);
        updateFound();
    }

    private void updateFound() {
        if (foundButton == null) return;
        String url = web.getUrl();
        foundButton.setText(url != null && isYouTube(url) ? "Select videos to download"
                : url != null && isSite(url) ? "Download this video"
                : "Download detected media (" + found.size() + ")");
    }

    private void createWebView() {
        web = new WebView(this);
        web.setBackgroundColor(BG);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);   // no pop-ups
        s.setSupportMultipleWindows(false);
        web.setWebViewClient(new WebViewClient() {
            // API 24 method: no @Override because the build compiles against API 23.
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return !"http".equals(scheme) && !"https".equals(scheme);
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                pageUrl = url;
                found.clear();
                updateFound();
                if (address != null) address.setText(url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                pageUrl = url;
                if (address != null && !address.hasFocus()) address.setText(url);
                updateFound();
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                final String url = request.getUrl().toString();
                String host = String.valueOf(request.getUrl().getHost()).toLowerCase(Locale.US);
                if (!request.isForMainFrame() && adBlock()) {
                    for (String ad : ADS) {
                        if (matches(host, ad)) {
                            return new WebResourceResponse("text/plain", "utf-8",
                                    new ByteArrayInputStream(new byte[0]));
                        }
                    }
                }
                if (isMedia(url)) {
                    handler.post(new Runnable() {
                        public void run() {
                            remember(url);
                        }
                    });
                }
                return null;
            }
        });
        web.setDownloadListener(new DownloadListener() {
            public void onDownloadStart(String url, String agent, String disposition, String mime, long length) {
                if (mime != null && (mime.startsWith("video/") || mime.startsWith("audio/"))) {
                    offerFile(url, URLUtil.guessFileName(url, disposition, mime), mime, false,
                            CookieManager.getInstance().getCookie(url), pageUrl);
                } else toast("Only video and audio files can be downloaded");
            }
        });
        web.loadUrl("https://duckduckgo.com");
    }

    private void showStreams(LinearLayout page) {
        page.addView(label("Detected Streams", 19, WHITE, true));
        page.addView(label("Open a page in the Browser and play the video. M3U8, MP4 and audio links appear here.",
                12, GREY, false));
        TextView live = label("Enter an M3U8 / live link", 14, WHITE, true);
        live.setGravity(Gravity.CENTER);
        live.setBackground(shape(BUTTON, 10, 0));
        click(live, new Runnable() {
            public void run() {
                liveDialog();
            }
        });
        page.addView(live, new LinearLayout.LayoutParams(-1, dp(44)));
        for (final String url : found) {
            Uri u = Uri.parse(url);
            String path = String.valueOf(u.getPath()).toLowerCase(Locale.US);
            LinearLayout card = column();
            card.setBackground(shape(CARD, 10, LINE));
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.addView(label((path.endsWith(".m3u8") ? "M3U8 stream" : path.endsWith(".mpd")
                    ? "MPD (not supported yet)" : "Media file") + " \u2022 " + u.getHost(), 13, WHITE, true));
            TextView l = label(u.getLastPathSegment() == null ? url : u.getLastPathSegment(), 12, GREY, false);
            l.setSingleLine(true);
            card.addView(l);
            click(card, new Runnable() {
                public void run() {
                    analyze(url, false, pageUrl);
                }
            });
            page.addView(card, margin(8, 0));
        }
        if (found.isEmpty()) page.addView(label("Nothing detected yet.", 13, GREY, false), margin(14, 0));
    }

    // ------------------------------------------------------------------ settings and dialogs

    private void showSettings(final LinearLayout page) {
        page.addView(label("Settings", 19, WHITE, true));
        page.addView(setting("Ad blocker in browser", adBlock() ? "On" : "Off", new Runnable() {
            public void run() {
                Task.prefs(MainActivity.this).edit().putBoolean("adblock", !adBlock()).apply();
                show(SETTINGS);
            }
        }), margin(10, 0));
        final int threads = Task.prefs(this).getInt("threads", 8);
        page.addView(setting("Download threads", threads + "x", new Runnable() {
            public void run() {
                final int[] values = {1, 4, 8, 16};
                choose("Download threads", new String[]{"1x", "4x", "8x", "16x"}, new Pick() {
                    public void on(int which) {
                        Task.prefs(MainActivity.this).edit().putInt("threads", values[which]).apply();
                        show(SETTINGS);
                    }
                });
            }
        }), margin(8, 0));
        page.addView(setting("Update YouTube engine", "yt-dlp", new Runnable() {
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
        }), margin(8, 0));
        String proxy = Task.prefs(this).getString("proxy", "");
        page.addView(setting("Download proxy (HTTP)", proxy.length() == 0 ? "Not set" : proxy, new Runnable() {
            public void run() {
                proxyDialog();
            }
        }), margin(8, 0));
        page.addView(label("Videos are saved in Movies/" + DownloadService.FOLDER + ", audio in Music/"
                + DownloadService.FOLDER + ".\n\nDRM-protected content is not supported.\n\nDownload only content you have the right to save. Free software under "
                + "GPL-3.0, with no warranty.", 12, GREY, false), margin(14, 0));
    }

    private View setting(String title, String value, Runnable action) {
        LinearLayout card = row();
        card.setBackground(shape(CARD, 10, LINE));
        card.setPadding(dp(14), dp(16), dp(14), dp(16));
        card.addView(label(title, 14, WHITE, false), new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(label(value, 14, GREEN, true));
        click(card, action);
        return card;
    }

    private interface Text {
        void on(String value);
    }

    private interface Pick {
        void on(int which);
    }

    private void ask(String title, String hint, String value, final Text done) {
        final EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setText(value);
        new AlertDialog.Builder(this).setTitle(title).setView(field)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        done.on(field.getText().toString().trim());
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void choose(String title, String[] items, final Pick pick) {
        new AlertDialog.Builder(this).setTitle(title).setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int which) {
                pick.on(which);
            }
        }).show();
    }

    private void confirm(String title, String message, final Runnable yes) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton("Yes", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        yes.run();
                    }
                }).setNegativeButton("No", null).show();
    }

    private void liveDialog() {
        String clip = clipboardLink();
        ask("Live / M3U8 capture", "https://.../stream.m3u8", clip == null ? "" : clip, new Text() {
            public void on(String value) {
                String link = firstLink(value);
                if (link == null) toast("Enter a valid link");
                else analyze(link, false, null);
            }
        });
    }

    private void audioDialog() {
        String clip = clipboardLink();
        ask("Extract audio", "Video link", clip == null ? "" : clip, new Text() {
            public void on(String value) {
                String link = firstLink(value);
                if (link == null) toast("Enter a valid link");
                else analyze(link, true, null);
            }
        });
    }

    private void proxyDialog() {
        ask("HTTP proxy for downloads", "host:port (empty = off)", Task.prefs(this).getString("proxy", ""),
                new Text() {
                    public void on(String value) {
                        if (value.length() > 0 && !value.matches("[^\\s:/]+:\\d{1,5}")) {
                            toast("Use the form host:port");
                            return;
                        }
                        Task.prefs(MainActivity.this).edit().putString("proxy", value).apply();
                        toast(value.length() == 0 ? "Proxy off" : "Proxy saved");
                        if (tab == SETTINGS) show(SETTINGS);
                    }
                });
    }

    private ArrayList<String> savedBookmarks() {
        ArrayList<String> list = new ArrayList<String>();
        for (String s : Task.prefs(this).getString("bookmarks", "").split("\n")) if (s.length() > 0) list.add(s);
        return list;
    }

    private void addBookmark() {
        String url = web.getUrl();
        ArrayList<String> list = savedBookmarks();
        if (url == null || list.contains(url)) return;
        list.add(0, url);
        Task.prefs(this).edit().putString("bookmarks", TextUtils.join("\n", list)).apply();
        toast("Bookmark saved");
    }

    private void bookmarks() {
        final ArrayList<String> list = savedBookmarks();
        if (list.isEmpty()) {
            toast("No bookmarks. Add one from the Browser.");
            return;
        }
        choose("Bookmarks", list.toArray(new String[0]), new Pick() {
            public void on(int which) {
                browse(list.get(which));
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    private String clipboardLink() {
        ClipboardManager m = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = m.getPrimaryClip();
        CharSequence value = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToText(this);
        return firstLink(value == null ? null : value.toString());
    }

    private static boolean isMedia(String url) {
        String path = Uri.parse(url).getPath();
        return path != null && MEDIA.matcher(path).find();
    }

    private static String firstLink(String text) {
        if (text == null) return null;
        Matcher m = LINK.matcher(text);
        return m.find() ? m.group() : null;
    }

    private static String size(long bytes) {
        return String.format(Locale.US, "%.1f MB", Math.max(bytes, 0) / 1048576.0);
    }

    void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private View line() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1)));
        return v;
    }

    GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    TextView label(String value, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    ImageView image(int resource, int color) {
        ImageView v = new ImageView(this);
        v.setImageResource(resource);
        v.setColorFilter(color);
        return v;
    }

    private View headerIcon(int resource, Runnable action) {
        ImageView v = image(resource, WHITE);
        v.setPadding(dp(8), dp(8), dp(8), dp(8));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(39), dp(40)));
        click(v, action);
        return v;
    }

    private Runnable go(final int target) {
        return new Runnable() {
            public void run() {
                show(target);
            }
        };
    }

    void click(View v, final Runnable action) {
        v.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                action.run();
            }
        });
    }

    LinearLayout.LayoutParams margin(int top, int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        p.leftMargin = dp(left);
        return p;
    }

    private LinearLayout.LayoutParams weight(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, w);
        p.rightMargin = dp(4);
        return p;
    }

    private LinearLayout.LayoutParams tile(int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
        p.leftMargin = dp(left);
        return p;
    }
}
