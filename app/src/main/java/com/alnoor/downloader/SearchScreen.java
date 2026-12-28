package com.alnoor.downloader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.text.InputType;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** YouTube search and playlist results with multi-selection. GPL-3.0. */
final class SearchScreen {
    static final class Video {
        String id, title, info = "";

        Video(String id, String title) {
            this.id = id;
            this.title = title;
        }

        String url() {
            return "https://www.youtube.com/watch?v=" + id;
        }
    }

    private static final int PAGE = 30;
    private final MainActivity a;
    private final Handler handler = new Handler();
    private final ExecutorService pictures = Executors.newFixedThreadPool(4);
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(100);
    private final List<Video> videos = new ArrayList<Video>();
    private final LinkedHashSet<String> chosen = new LinkedHashSet<String>();
    private final List<CheckBox> boxes = new ArrayList<CheckBox>();
    private String query = "";          // search words, or a playlist / results address
    private String message = "Type what you want to find on YouTube.";
    private int limit = PAGE;
    private int request;                // ignores answers to older searches
    private boolean loading, more;
    private LinearLayout list;
    private TextView count, download;

    SearchScreen(MainActivity activity) {
        a = activity;
    }

    void search(String text) {
        query = text;
        limit = PAGE;
        videos.clear();
        chosen.clear();
        load();
    }

    /** Videos collected from the page that is open in the browser. */
    void showFound(List<Video> found) {
        request++;
        loading = false;
        more = false;
        query = "";
        videos.clear();
        chosen.clear();
        videos.addAll(found);
        message = found.isEmpty() ? "No videos were found on this page. Scroll the page and try again." : "";
        fill();
    }

    private void load() {
        final int mine = ++request;
        final String target = query.startsWith("http") ? query : "ytsearch" + limit + ":" + query;
        final int wanted = limit;
        loading = true;
        message = videos.isEmpty() ? "Searching..." : "Loading more...";
        fill();
        new Thread() {
            @Override
            public void run() {
                final List<Video> result = new ArrayList<Video>();
                String problem = null;
                try {
                    JSONArray entries = new JSONObject(YtDl.list(a.getApplicationContext(), target, wanted))
                            .getJSONArray("entries");
                    for (int i = 0; i < entries.length(); i++) {
                        JSONObject e = entries.getJSONObject(i);
                        String id = e.optString("id");
                        if (!id.matches("[\\w-]{11}")) continue;     // channels and playlists
                        Video v = new Video(id, e.optString("title", "YouTube video"));
                        int seconds = (int) e.optDouble("duration", 0);
                        String who = e.isNull("channel") ? "" : e.optString("channel");
                        v.info = (seconds > 0 ? time(seconds) + "  " : "") + who;
                        result.add(v);
                    }
                } catch (Exception e) {
                    problem = "Search failed. Check your internet, or update the engine in Settings.";
                }
                final String error = problem;
                handler.post(new Runnable() {
                    public void run() {
                        if (mine != request) return;
                        loading = false;
                        if (error == null) {
                            videos.clear();
                            videos.addAll(result);
                            more = result.size() >= wanted - 2;
                            message = result.isEmpty() ? "Nothing found." : "";
                        } else message = error;
                        fill();
                    }
                });
            }
        }.start();
    }

    private static String time(int s) {
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    View view() {
        LinearLayout page = a.column();
        LinearLayout bar = a.row();
        bar.setBackgroundColor(MainActivity.TOP);
        bar.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8));
        final EditText field = new EditText(a);
        field.setSingleLine(true);
        field.setTextSize(14);
        field.setTextColor(MainActivity.WHITE);
        field.setHintTextColor(MainActivity.GREY);
        field.setHint("Search YouTube");
        field.setText(query);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setBackground(a.shape(MainActivity.CARD, 10, MainActivity.LINE));
        field.setPadding(a.dp(12), 0, a.dp(12), 0);
        final Runnable go = new Runnable() {
            public void run() {
                String text = field.getText().toString().trim();
                if (text.length() == 0) return;
                ((InputMethodManager) a.getSystemService(MainActivity.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(field.getWindowToken(), 0);
                search(text);
            }
        };
        field.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                go.run();
                return true;
            }
        });
        bar.addView(field, new LinearLayout.LayoutParams(0, a.dp(42), 1));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, a.dp(42));
        bp.leftMargin = a.dp(8);
        bar.addView(button("Search", MainActivity.BUTTON, go), bp);
        page.addView(bar);

        ScrollView scroll = new ScrollView(a);
        list = a.column();
        list.setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(10));
        scroll.addView(list);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout foot = a.row();
        foot.setBackgroundColor(MainActivity.TOP);
        foot.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8));
        count = a.label("", 13, MainActivity.WHITE, true);
        foot.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(-2, a.dp(40));
        p1.leftMargin = a.dp(6);
        foot.addView(button("Select number", MainActivity.CARD, new Runnable() {
            public void run() {
                selectNumber();
            }
        }), p1);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(-2, a.dp(40));
        p2.leftMargin = a.dp(6);
        foot.addView(button("Clear", MainActivity.CARD, new Runnable() {
            public void run() {
                chosen.clear();
                for (CheckBox b : boxes) b.setChecked(false);
                tally();
            }
        }), p2);
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(-2, a.dp(40));
        p3.leftMargin = a.dp(6);
        download = button("Download", MainActivity.BUTTON, new Runnable() {
            public void run() {
                downloadChosen();
            }
        });
        foot.addView(download, p3);
        page.addView(foot);
        fill();
        return page;
    }

    private TextView button(String text, int color, Runnable action) {
        TextView b = a.label(text, 13, MainActivity.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(a.dp(10), 0, a.dp(10), 0);
        b.setBackground(a.shape(color, 9, color == MainActivity.CARD ? MainActivity.LINE : 0));
        a.click(b, action);
        return b;
    }

    private void fill() {
        if (list == null) return;
        list.removeAllViews();
        boxes.clear();
        for (Video v : videos) list.addView(row(v), a.margin(6, 0));
        if (message.length() > 0) {
            TextView t = a.label(message, 13, MainActivity.GREY, false);
            t.setGravity(Gravity.CENTER);
            list.addView(t, a.margin(20, 0));
        }
        if (more && !loading && !videos.isEmpty()) {
            TextView next = button("Load more results", MainActivity.CARD, new Runnable() {
                public void run() {
                    limit += PAGE;
                    load();
                }
            });
            next.setPadding(0, a.dp(12), 0, a.dp(12));
            list.addView(next, a.margin(10, 0));
        }
        tally();
    }

    private View row(final Video v) {
        LinearLayout card = a.row();
        card.setBackground(a.shape(MainActivity.CARD, 10, MainActivity.LINE));
        card.setPadding(a.dp(4), a.dp(8), a.dp(6), a.dp(8));
        final CheckBox box = new CheckBox(a);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(MainActivity.GREEN));
        box.setChecked(chosen.contains(v.id));
        box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) {
                if (on) chosen.add(v.id);
                else chosen.remove(v.id);
                tally();
            }
        });
        boxes.add(box);
        card.addView(box, new LinearLayout.LayoutParams(a.dp(40), -2));
        ImageView picture = new ImageView(a);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.setBackgroundColor(Color.BLACK);
        picture(v.id, picture);
        card.addView(picture, new LinearLayout.LayoutParams(a.dp(100), a.dp(58)));
        LinearLayout texts = a.column();
        texts.setPadding(a.dp(8), 0, a.dp(4), 0);
        TextView title = a.label(v.title, 13, MainActivity.WHITE, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        if (v.info.length() > 0) {
            TextView info = a.label(v.info, 11, MainActivity.GREY, false);
            info.setSingleLine(true);
            texts.addView(info);
        }
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView one = a.image(R.drawable.i_download, MainActivity.GREEN);
        one.setPadding(a.dp(7), a.dp(7), a.dp(7), a.dp(7));
        one.setBackground(a.shape(0x332FD39A, 9, 0));
        a.click(one, new Runnable() {
            public void run() {
                quality("Download this video", new Quality() {
                    public void on(boolean audio, int height) {
                        a.queueVideo(v.url(), v.title, audio, height);
                        a.toast("Added to Downloads");
                    }
                });
            }
        });
        card.addView(one, new LinearLayout.LayoutParams(a.dp(38), a.dp(38)));
        a.click(card, new Runnable() {
            public void run() {
                box.toggle();
            }
        });
        return card;
    }

    private void tally() {
        if (count == null) return;
        count.setText(chosen.size() + " selected");
        download.setText("Download (" + chosen.size() + ")");
        download.setAlpha(chosen.isEmpty() ? 0.5f : 1f);
    }

    /** Ticks the first N videos of the list, for any N the user types. */
    private void selectNumber() {
        if (videos.isEmpty()) return;
        final EditText field = new EditText(a);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setHint("1 - " + videos.size());
        new android.app.AlertDialog.Builder(a).setTitle("How many videos to select?").setView(field)
                .setPositiveButton("OK", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        int n;
                        try {
                            n = Integer.parseInt(field.getText().toString().trim());
                        } catch (NumberFormatException e) {
                            return;
                        }
                        chosen.clear();
                        for (int i = 0; i < boxes.size(); i++) {
                            boxes.get(i).setChecked(i < n);
                            if (i < n) chosen.add(videos.get(i).id);
                        }
                        tally();
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private interface Quality {
        void on(boolean audioOnly, int height);
    }

    private void quality(String title, final Quality then) {
        final int[] heights = {0, 1080, 720, 480, 360, -1};
        new android.app.AlertDialog.Builder(a).setTitle(title).setItems(
                new String[]{"Best quality", "1080p", "720p", "480p", "360p", "Audio only (MP3)"},
                new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        then.on(heights[w] < 0, Math.max(0, heights[w]));
                    }
                }).show();
    }

    private void downloadChosen() {
        if (chosen.isEmpty()) {
            a.toast("Tick the videos you want first");
            return;
        }
        quality("Download " + chosen.size() + " videos", new Quality() {
            public void on(boolean audio, int height) {
                int added = 0;
                for (Video v : videos) {
                    if (!chosen.contains(v.id)) continue;
                    a.queueVideo(v.url(), v.title, audio, height);
                    added++;
                }
                chosen.clear();
                a.toast(added + " downloads added");
                a.openDownloads();
            }
        });
    }

    private void picture(final String id, final ImageView into) {
        into.setTag(id);
        Bitmap ready = cache.get(id);
        if (ready != null) {
            into.setImageBitmap(ready);
            return;
        }
        pictures.execute(new Runnable() {
            public void run() {
                try {
                    HttpURLConnection c = DownloadService.net(a, null, null, null)
                            .open("https://i.ytimg.com/vi/" + Uri.encode(id) + "/mqdefault.jpg", null);
                    InputStream in = c.getInputStream();
                    final Bitmap b = BitmapFactory.decodeStream(in);
                    in.close();
                    if (b == null) return;
                    cache.put(id, b);
                    handler.post(new Runnable() {
                        public void run() {
                            if (id.equals(into.getTag())) into.setImageBitmap(b);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }
}
