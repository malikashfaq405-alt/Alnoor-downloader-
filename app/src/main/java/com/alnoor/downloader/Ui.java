package com.alnoor.downloader;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaMetadataRetriever;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/** Colours, small view builders and picture loading. GPL-3.0. */
final class Ui {
    // The colours of the theme in use; their values are in res/values/colors.xml.
    static int CARD, SURFACE, FIELD, TEXT, GREY, LINE, GREEN, ACCENT;
    static int FILL, RED, DANGER, ON, TINT, THUMB, RIPPLE;
    static boolean dark;

    /** "system" (the default), "light" or "dark". */
    static String mode(Context c) {
        return Task.prefs(c).getString("theme", "system");
    }

    /** Applies the chosen theme; call again whenever the choice or the phone's setting changes. */
    static void theme(Context c) {
        String mode = mode(c);
        int night = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        dark = mode.equals("dark") || mode.equals("system") && night == Configuration.UI_MODE_NIGHT_YES;
        c.setTheme(dark ? R.style.Dark : R.style.Light);
        CARD = c.getColor(dark ? R.color.dark_card : R.color.light_card);
        SURFACE = c.getColor(dark ? R.color.dark_surface : R.color.light_surface);
        FIELD = c.getColor(dark ? R.color.dark_field : R.color.light_field);
        TEXT = c.getColor(dark ? R.color.dark_text : R.color.light_text);
        GREY = c.getColor(dark ? R.color.dark_grey : R.color.light_grey);
        LINE = c.getColor(dark ? R.color.dark_line : R.color.light_line);
        GREEN = c.getColor(dark ? R.color.dark_green : R.color.light_green);
        ACCENT = c.getColor(dark ? R.color.dark_accent : R.color.light_accent);
        FILL = c.getColor(dark ? R.color.dark_fill : R.color.light_fill);
        RED = c.getColor(dark ? R.color.dark_danger_text : R.color.light_danger_text);
        DANGER = c.getColor(dark ? R.color.dark_danger : R.color.light_danger);
        ON = c.getColor(dark ? R.color.dark_on : R.color.light_on);
        TINT = c.getColor(dark ? R.color.dark_tint : R.color.light_tint);
        THUMB = c.getColor(dark ? R.color.dark_thumb : R.color.light_thumb);
        RIPPLE = c.getColor(dark ? R.color.dark_ripple : R.color.light_ripple);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3, new ThreadFactory() {
        public Thread newThread(final Runnable work) {
            return new Thread() {
                @Override
                public void run() {
                    stepBack();
                    work.run();
                }
            };
        }
    });
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(80);

    /** Called first by background work, so that it (and the programs it starts) gives way to the screen. */
    static void stepBack() {
        android.os.Process.setThreadPriority(5);
    }

    static int dp(Context c, int value) {
        return (int) (value * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** A list that only builds the rows on screen, however long it is. */
    static ListView list(Context c) {
        ListView list = new ListView(c);
        list.setDividerHeight(0);
        list.setSelector(new ColorDrawable(0));
        list.setCacheColorHint(0);
        list.setItemsCanFocus(true);        // the buttons inside the rows are pressed, not the row
        list.setClipToPadding(false);
        return list;
    }

    abstract static class Rows<T> extends BaseAdapter {
        List<T> items = new ArrayList<T>();

        void show(List<T> now) {
            items = new ArrayList<T>(now);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int i) {
            return items.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static GradientDrawable shape(Context c, int color, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radius));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    static TextView label(Context c, String value, int size, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    /** Stops a one-line label in a tight place from outgrowing it when the phone's font is set large. */
    static void cap(TextView v, int largestDp) {
        float largest = largestDp * v.getResources().getDisplayMetrics().density;
        if (v.getTextSize() > largest) v.setTextSize(0 /* pixels */, largest);
    }

    static TextView button(Context c, String text, boolean filled, Runnable action) {
        TextView b = label(c, text, 14, filled ? ON : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        b.setMinHeight(dp(c, 44));
        b.setBackground(shape(c, filled ? FILL : CARD, 10, filled ? 0 : LINE));
        click(b, action);
        return b;
    }

    /** A button without a box, for the actions on a card. */
    static TextView text(Context c, String value, int color, Runnable action) {
        TextView b = label(c, value, 13, color, true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(c, 72));
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        click(b, action);
        return b;
    }

    static TextView chip(Context c, String value, boolean on, Runnable action) {
        TextView b = label(c, value, 13, on ? ACCENT : GREY, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 40));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        b.setBackground(shape(c, on ? TINT : CARD, 10, on ? GREEN : LINE));
        b.setSelected(on);
        click(b, action);
        return b;
    }

    /** A section heading, optionally with an action at its right. */
    static LinearLayout section(Context c, String title, String action, Runnable then) {
        LinearLayout row = row(c);
        row.setMinimumHeight(dp(c, 48));
        row.addView(label(c, title, 15, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        if (action != null) row.addView(text(c, action, ACCENT, then));
        return row;
    }

    static ImageView icon(Context c, int resource, int color) {
        ImageView v = new ImageView(c);
        v.setImageResource(resource);
        v.setColorFilter(color);
        return v;
    }

    /** An icon button with a 48dp touch area and a name for screen readers. */
    static ImageView tap(Context c, int resource, int color, String name, Runnable action) {
        ImageView v = icon(c, resource, color);
        v.setPadding(dp(c, 13), dp(c, 13), dp(c, 13), dp(c, 13));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        v.setContentDescription(name);
        click(v, action);
        return v;
    }

    static void click(View v, final Runnable action) {
        // The same soft press feedback on everything that can be tapped.
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), null,
                shape(v.getContext(), 0xFFFFFFFF /* mask */, 10, 0)));
        v.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                action.run();
            }
        });
    }

    static LinearLayout.LayoutParams margin(Context c, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(c, left), dp(c, top), dp(c, right), dp(c, bottom));
        return p;
    }

    static LinearLayout.LayoutParams wrap(Context c, int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.leftMargin = dp(c, left);
        return p;
    }

    static boolean online(Context c) {
        NetworkInfo n = ((ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE)).getActiveNetworkInfo();
        return n != null && n.isConnected();
    }

    static boolean metered(Context c) {
        return ((ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE)).isActiveNetworkMetered();
    }

    static String size(long bytes) {
        return String.format(Locale.US, "%.1f MB", Math.max(bytes, 0) / 1048576.0);
    }

    static String time(long s) {
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** Loads a web picture, or a frame of a saved video, into the view. */
    static void picture(final Context c, final String source, final ImageView into) {
        into.setTag(source);
        into.setBackground(shape(c, THUMB, 8, 0));
        into.setClipToOutline(true);
        into.setScaleType(ImageView.ScaleType.CENTER_CROP);
        into.setImageDrawable(null);        // a row that is used again still has its old picture
        if (source == null || source.length() == 0) return;
        Bitmap ready = CACHE.get(source);
        if (ready != null) {
            into.setImageBitmap(ready);
            return;
        }
        final Context app = c.getApplicationContext();
        POOL.execute(new Runnable() {
            public void run() {
                try {
                    Bitmap b = null;
                    if (source.startsWith("content:")) {
                        MediaMetadataRetriever r = new MediaMetadataRetriever();
                        r.setDataSource(app, Uri.parse(source));
                        Bitmap frame = r.getFrameAtTime(1000000);
                        r.release();
                        if (frame != null) {
                            b = Bitmap.createScaledBitmap(frame, 320,
                                    Math.max(1, 320 * frame.getHeight() / frame.getWidth()), true);
                        }
                    } else {
                        HttpURLConnection h = (HttpURLConnection) new URL(source).openConnection();
                        h.setConnectTimeout(15000);
                        h.setReadTimeout(15000);
                        InputStream in = h.getInputStream();
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inSampleSize = source.contains("ytimg") ? 1 : 2;
                        b = BitmapFactory.decodeStream(in, null, o);
                        in.close();
                    }
                    if (b == null) return;
                    CACHE.put(source, b);
                    final Bitmap done = b;
                    MAIN.post(new Runnable() {
                        public void run() {
                            if (source.equals(into.getTag())) into.setImageBitmap(done);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }
}
