package com.alnoor.downloader;

import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** The in-app browser. It shows a download button when the open page has a video. GPL-3.0. */
final class Browser {
    /** What the engine needs to fetch a video the way this browser did. */
    static final class Page {
        String referer = "", agent = "", cookie = "", name;
    }

    private static final Pattern MEDIA =
            Pattern.compile("\\.(mp4|m4v|webm|mkv|mov|flv|mp3|m4a|m3u8|mpd)$", Pattern.CASE_INSENSITIVE);
    private static final String[] ADS = {"doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "amazon-adsystem.com", "adnxs.com", "taboola.com", "outbrain.com",
            "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "juicyads.com",
            "onclickads.net", "trafficjunky.net", "clickadu.com", "hilltopads.net"};

    private final MainActivity a;
    private final Handler handler = new Handler();
    private final ArrayList<String> found = new ArrayList<String>();    // newest first
    private String playing;                 // address of the <video> that is playing now
    private WebView web;
    private FrameLayout stage;
    private EditText address;
    private ProgressBar loading;
    private TextView button;
    private View full;
    private WebChromeClient.CustomViewCallback fullDone;
    private boolean visible;

    /** Looks for players on the page, also the ones that change without a reload. */
    private final Runnable watch = new Runnable() {
        public void run() {
            if (!visible) return;
            web.evaluateJavascript("(function(){var r={playing:'',all:[]};"
                    + "document.querySelectorAll('video').forEach(function(v){"
                    + "var s=v.currentSrc||v.src||'';if(!v.paused&&!v.ended&&v.readyState>1)r.playing=s||'blob:';"
                    + "if(s.indexOf('http')==0)r.all.push(s);"
                    + "v.querySelectorAll('source').forEach(function(e){if(e.src.indexOf('http')==0)r.all.push(e.src)})});"
                    + "return r})()", new ValueCallback<String>() {
                public void onReceiveValue(String value) {
                    try {
                        JSONObject r = new JSONObject(value);
                        playing = r.getString("playing");
                        JSONArray list = r.getJSONArray("all");
                        for (int i = 0; i < list.length(); i++) remember(list.getString(i));
                    } catch (Exception ignored) {
                    }
                    refreshButton();
                }
            });
            handler.postDelayed(this, 1200);
        }
    };

    Browser(MainActivity activity) {
        a = activity;
        create();
    }

    private void create() {
        web = new WebView(a);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);      // no pop-ups
        web.setWebViewClient(new WebViewClient() {
            // API 24 method: no @Override because the local check compiles against API 23.
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return !"http".equals(scheme) && !"https".equals(scheme);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap icon) {
                found.clear();
                playing = "";
                showAddress(url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                showAddress(url);
                refreshButton();
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                final String url = request.getUrl().toString();
                String host = String.valueOf(request.getUrl().getHost()).toLowerCase(Locale.US);
                if (!request.isForMainFrame()) {
                    for (String ad : ADS) {
                        if (matches(host, ad)) {
                            return new WebResourceResponse("text/plain", "utf-8",
                                    new ByteArrayInputStream(new byte[0]));
                        }
                    }
                }
                String path = request.getUrl().getPath();
                if (path != null && MEDIA.matcher(path).find()) {
                    handler.post(new Runnable() {
                        public void run() {
                            remember(url);
                            refreshButton();
                        }
                    });
                }
                return null;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int progress) {
                if (loading == null) return;
                loading.setProgress(progress);
                loading.setVisibility(progress < 100 ? View.VISIBLE : View.INVISIBLE);
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                full = view;
                fullDone = callback;
                view.setBackgroundColor(0xFF000000);
                ((ViewGroup) a.getWindow().getDecorView()).addView(view, new FrameLayout.LayoutParams(-1, -1));
            }

            @Override
            public void onHideCustomView() {
                leaveFullScreen();
            }
        });
        web.setDownloadListener(new DownloadListener() {
            public void onDownloadStart(String url, String agent, String disposition, String mime, long length) {
                if (mime != null && (mime.startsWith("video/") || mime.startsWith("audio/"))) {
                    fetch(url, URLUtil.guessFileName(url, disposition, mime));
                } else a.toast("Only video and audio files can be downloaded");
            }
        });
        web.loadUrl("https://www.google.com");
    }

    View view() {
        darkPages();
        LinearLayout page = Ui.column(a);
        LinearLayout bar = Ui.row(a);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6));
        bar.addView(Ui.tap(a, R.drawable.i_back, Ui.TEXT, "Back", new Runnable() {
            public void run() {
                if (web.canGoBack()) web.goBack();
                else a.goHome();
            }
        }));
        address = new EditText(a);
        address.setSingleLine(true);
        address.setTextSize(13);
        address.setTextColor(Ui.TEXT);
        address.setHintTextColor(Ui.GREY);
        address.setHint("Search or type a website");
        address.setSelectAllOnFocus(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setBackground(Ui.shape(a, Ui.FIELD, 10, Ui.LINE));
        address.setPadding(Ui.dp(a, 10), 0, Ui.dp(a, 10), 0);
        address.setText(web.getUrl());
        address.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                String text = address.getText().toString().trim();
                if (text.length() == 0) return true;
                if (!text.startsWith("http://") && !text.startsWith("https://")) {
                    text = text.indexOf(' ') < 0 && text.indexOf('.') > 0 ? "https://" + text
                            : "https://www.google.com/search?q=" + Uri.encode(text);
                }
                web.loadUrl(text);
                address.clearFocus();
                ((InputMethodManager) a.getSystemService(MainActivity.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(address.getWindowToken(), 0);
                return true;
            }
        });
        bar.addView(address, new LinearLayout.LayoutParams(0, Ui.dp(a, 40), 1));
        bar.addView(Ui.tap(a, R.drawable.i_refresh, Ui.TEXT, "Reload", new Runnable() {
            public void run() {
                web.reload();
            }
        }));
        bar.addView(Ui.tap(a, R.drawable.i_close, Ui.TEXT, "Close browser", new Runnable() {
            public void run() {
                a.goHome();
            }
        }));
        page.addView(bar);
        loading = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        loading.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.GREEN));
        loading.setVisibility(View.INVISIBLE);
        page.addView(loading, new LinearLayout.LayoutParams(-1, Ui.dp(a, 3)));

        stage = new FrameLayout(a);
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        stage.addView(web, new FrameLayout.LayoutParams(-1, -1));
        button = Ui.button(a, "", true, new Runnable() {
            public void run() {
                pressed();
            }
        });
        button.setTextSize(15);
        button.setSingleLine(false);                    // the longer labels must not be cut off
        button.setCompoundDrawablesWithIntrinsicBounds(R.drawable.i_download, 0, 0, 0);
        button.setCompoundDrawablePadding(Ui.dp(a, 8));
        button.setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 30), Ui.dp(a, 12));
        button.setElevation(Ui.dp(a, 6));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = Ui.dp(a, 18);
        stage.addView(button, p);
        page.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        refreshButton();
        return page;
    }

    /**
     * Websites follow the app's theme. Newer WebViews do that from the activity theme alone; older ones
     * need this call, made by reflection because the local check compiles against API 23.
     */
    private void darkPages() {
        try {
            WebSettings.class.getMethod("setForceDark", int.class)
                    .invoke(web.getSettings(), Ui.dark ? 2 /* on */ : 0 /* off */);
        } catch (Exception ignored) {
        }
    }

    void open(String url) {
        if (url != null) web.loadUrl(url);
        show();
    }

    void show() {
        visible = true;
        web.onResume();
        handler.removeCallbacks(watch);
        handler.post(watch);
    }

    /** Stops videos from playing on behind other screens. */
    void hide() {
        visible = false;
        handler.removeCallbacks(watch);
        web.onPause();
    }

    boolean back() {
        if (full != null) {
            leaveFullScreen();
            return true;
        }
        if (web.canGoBack()) {
            web.goBack();
            return true;
        }
        return false;
    }

    private void leaveFullScreen() {
        if (full == null) return;
        ((ViewGroup) a.getWindow().getDecorView()).removeView(full);
        full = null;
        fullDone.onCustomViewHidden();
    }

    private void showAddress(String url) {
        if (address != null && !address.hasFocus()) address.setText(url);
    }

    private void remember(String url) {
        if (url.startsWith("http") && !found.contains(url)) {
            found.add(0, url);
            if (found.size() > 30) found.remove(found.size() - 1);
        }
    }

    private static boolean matches(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    /** True for the page of one video on a site the engine knows. */
    static boolean isVideoPage(String url) {
        if (url == null) return false;
        Uri u = Uri.parse(url);
        String host = String.valueOf(u.getHost()).toLowerCase(Locale.US);
        String path = String.valueOf(u.getPath());
        if (matches(host, "youtube.com")) return path.equals("/watch") || path.startsWith("/shorts/");
        if (matches(host, "youtu.be") || matches(host, "fb.watch") || matches(host, "dai.ly")) return path.length() > 1;
        if (matches(host, "facebook.com")) {
            return path.contains("/videos/") || path.startsWith("/reel/") || u.getQueryParameter("v") != null;
        }
        if (matches(host, "instagram.com")) return path.matches("/(p|reel|reels|tv)/.+");
        if (matches(host, "tiktok.com")) return path.contains("/video/");
        if (matches(host, "twitter.com") || matches(host, "x.com")) return path.contains("/status/");
        if (matches(host, "vimeo.com")) return path.matches(".*/\\d+.*");
        if (matches(host, "dailymotion.com")) return path.startsWith("/video/");
        return false;
    }

    private static String searchWords(String url) {
        if (url == null) return null;
        Uri u = Uri.parse(url);
        String host = String.valueOf(u.getHost()).toLowerCase(Locale.US);
        return matches(host, "youtube.com") && "/results".equals(u.getPath())
                ? u.getQueryParameter("search_query") : null;
    }

    private void refreshButton() {
        if (button == null) return;
        String url = web.getUrl();
        String text = null;
        if (searchWords(url) != null) text = "Select videos to download";
        else if (isVideoPage(url)) text = "Download this video";
        else if (playing != null && playing.length() > 0) text = "Download playing video";
        else if (!found.isEmpty()) text = "Download video (" + found.size() + ")";
        button.setVisibility(text == null ? View.GONE : View.VISIBLE);
        if (text != null) button.setText(text + "\u00A0\u00A0");     // room for the last letter
    }

    private void pressed() {
        String url = web.getUrl();
        if (searchWords(url) != null) {
            a.searchWords(searchWords(url));
        } else if (isVideoPage(url)) {
            Page p = page(url);
            a.download(url, clean(web.getTitle()), "", p);
        } else if (playing != null && playing.startsWith("http")) {
            fetch(playing, web.getTitle());
        } else if (found.size() == 1) {
            fetch(found.get(0), web.getTitle());
        } else if (found.isEmpty()) {
            // The player hides its address; let the engine read the page itself.
            a.download(url, clean(web.getTitle()), "", page(url));
        } else {
            final List<String> links = new ArrayList<String>(found);
            String[] names = new String[links.size() + 1];
            for (int i = 0; i < links.size(); i++) {
                Uri u = Uri.parse(links.get(i));
                names[i] = (i + 1) + ". " + u.getLastPathSegment() + "\n" + u.getHost();
            }
            names[links.size()] = "None of these: read the page";
            a.choose("Which video?", names, new MainActivity.Pick() {
                public void on(int which) {
                    if (which < links.size()) fetch(links.get(which), web.getTitle());
                    else a.download(web.getUrl(), clean(web.getTitle()), "", page(web.getUrl()));
                }
            });
        }
    }

    private static String clean(String title) {
        return title == null || title.trim().length() == 0 ? "Video" : title.trim();
    }

    private Page page(String target) {
        Page p = new Page();
        p.referer = web.getUrl() == null ? "" : web.getUrl();
        p.agent = web.getSettings().getUserAgentString();
        String cookie = CookieManager.getInstance().getCookie(target);
        p.cookie = cookie == null ? "" : cookie;
        return p;
    }

    /** A media file or stream address that the page used. */
    private void fetch(String link, String title) {
        Page p = page(link);
        p.name = clean(title);
        a.download(link, p.name, "", p);
    }
}
