package com.alnoor.downloader;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** The Library tab: saved videos, saved audio and playlists. GPL-3.0. */
final class Library {
    private static final class Item {
        String uri, name, mime;
        long size, duration;
    }

    private final MainActivity a;
    private int tab;
    private String playlist;            // the open playlist, or null
    private boolean expanded;           // the "Downloading" drop-down
    private LinearLayout running;       // the "Downloading" section
    private LinearLayout saved;         // tabs and finished files
    private Ui.Rows<Object> rows;       // saved files, or every download when the drop-down is open
    private final List<Object> files = new ArrayList<Object>();
    private ListView scroller;
    private String shown = "";
    private int finishedCount, keepRow, keepTop;

    Library(MainActivity activity) {
        a = activity;
    }

    /** Opens the drop-down (or refreshes it) while downloads are being chosen. */
    void open() {
        expanded = true;
        tick(true);
    }

    void close() {
        expanded = false;
    }

    boolean back() {
        if (expanded) {
            expanded = false;
            a.stopMarking();
            tick(true);
            return true;
        }
        if (tab == 2 && playlist != null) {
            playlist = null;
            a.redraw();
            return true;
        }
        return false;
    }

    private List<Item> query(boolean audio) {
        List<Item> list = new ArrayList<Item>();
        Uri base = audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        try {
            Cursor c = a.getContentResolver().query(base,
                    new String[]{"_id", "_display_name", "_size", "duration", "mime_type"},
                    "relative_path LIKE ?", new String[]{"%/" + Task.folder(a) + "/%"}, "date_added DESC");
            if (c == null) return list;
            while (c.moveToNext()) {
                Item i = new Item();
                i.uri = Uri.withAppendedPath(base, c.getString(0)).toString();
                i.name = c.getString(1);
                i.size = c.getLong(2);
                i.duration = c.getLong(3) / 1000;
                i.mime = c.getString(4);
                list.add(i);
            }
            c.close();
        } catch (SecurityException e) {
            a.storageDenied();
        }
        return list;
    }

    View view() {
        final List<Item> videos = query(false), audios = query(true);
        LinearLayout page = Ui.column(a);
        page.addView(a.header("Library"));
        scroller = Ui.list(a);
        LinearLayout body = Ui.column(a);
        scroller.addHeaderView(body, null, false);
        rows = new Ui.Rows<Object>() {
            @Override
            public View getView(int i, View old, ViewGroup parent) {
                FrameLayout space = new FrameLayout(a);
                Object item = items.get(i);
                if (item instanceof Task) {
                    space.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 12), 0);
                    space.addView(a.taskCard((Task) item));
                } else {
                    space.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 12), 0);
                    space.addView(row((Item) item));
                }
                return space;
            }
        };
        scroller.setAdapter(rows);
        scroller.setPadding(0, 0, 0, Ui.dp(a, 12));
        page.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
        running = Ui.column(a);
        body.addView(running);
        saved = Ui.column(a);
        body.addView(saved);
        files.clear();
        LinearLayout tabs = Ui.row(a);
        tabs.setBackgroundColor(Ui.CARD);
        String[] names = {"Videos (" + videos.size() + ")", "Audio (" + audios.size() + ")", "Playlists"};
        for (int i = 0; i < 3; i++) {
            final int index = i;
            LinearLayout cell = Ui.column(a);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView t = Ui.label(a, names[i], 13, i == tab ? Ui.ACCENT : Ui.GREY, i == tab);
            t.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 8));
            t.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.addView(t, new LinearLayout.LayoutParams(-1, -2));
            View mark = new View(a);
            mark.setBackgroundColor(i == tab ? Ui.ACCENT : 0);
            cell.addView(mark, new LinearLayout.LayoutParams(Ui.dp(a, 92), Ui.dp(a, 2)));
            Ui.click(cell, new Runnable() {
                public void run() {
                    tab = index;
                    playlist = null;
                    expanded = false;
                    a.stopMarking();
                    a.redraw();
                }
            });
            tabs.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        saved.addView(tabs);
        LinearLayout list = Ui.column(a);
        list.setPadding(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 12));
        saved.addView(list);

        if (tab == 2) {
            List<Item> all = new ArrayList<Item>(videos);
            all.addAll(audios);
            playlists(list, all);
        } else {
            List<Item> items = tab == 0 ? videos : audios;
            files.addAll(items);
            if (items.isEmpty()) {
                a.empty(list, R.drawable.i_playbox, "No saved media", "Go to Downloads", new Runnable() {
                    public void run() {
                        a.openDownloads();
                    }
                });
            }
        }
        finishedCount = finished();
        tick(true);
        scroller.setSelectionFromTop(keepRow, keepTop);
        keepRow = keepTop = 0;
        return page;
    }

    private int finished() {
        int n = 0;
        for (Task t : Task.snapshot(a)) if (t.state == Task.DONE) n++;
        return n;
    }

    /** Updates the "Downloading" section; rebuilds the file list only when a download has finished. */
    void tick(boolean force) {
        if (running == null) return;
        if (!force && finished() != finishedCount) {
            keepRow = scroller.getFirstVisiblePosition();
            View first = scroller.getChildAt(0);
            keepTop = first == null ? 0 : first.getTop();
            a.redraw();
            return;
        }
        String now = a.taskState() + expanded;
        if (!force && now.equals(shown)) return;
        shown = now;
        running.removeAllViews();
        List<Task> open = new ArrayList<Task>();
        for (Task t : Task.snapshot(a)) if (t.state != Task.DONE) open.add(t);
        if (open.isEmpty()) expanded = false;
        saved.setVisibility(expanded ? View.GONE : View.VISIBLE);
        if (open.isEmpty()) {
            rows.show(files);
            return;
        }
        LinearLayout head = Ui.row(a);
        head.setBackgroundColor(Ui.CARD);
        head.setPadding(Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 8));
        TextView title = Ui.label(a, "Downloading (" + open.size() + ")  " + (expanded ? "\u25B4" : "\u25BE"),
                15, Ui.TEXT, true);
        title.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        title.setSingleLine(true);
        Ui.cap(title, 15);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(a.pauseButton());
        Ui.click(head, new Runnable() {
            public void run() {
                expanded = !expanded;
                tick(true);
                scroller.setSelection(0);
            }
        });
        if (a.marking) running.addView(a.markBar());
        else running.addView(head);
        // Closed, only one is shown (a running one if there is one); open, all of them.
        for (Task t : open) {
            if (!expanded && t.state == Task.RUNNING) {
                open.remove(t);
                open.add(0, t);
                break;
            }
        }
        if (expanded) {
            rows.show(new ArrayList<Object>(open));
        } else {
            running.addView(a.taskCard(open.get(0)), Ui.margin(a, 12, 8, 12, 0));
            rows.show(files);
        }
        View gap = new View(a);
        running.addView(gap, new LinearLayout.LayoutParams(-1, Ui.dp(a, 10)));
    }

    private View row(final Item item) {
        LinearLayout card = a.card();
        FrameLayout frame = new FrameLayout(a);
        ImageView picture = new ImageView(a);
        boolean video = item.mime != null && item.mime.startsWith("video");
        Ui.picture(a, video ? item.uri : "", picture);
        frame.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        ImageView play = Ui.icon(a, video ? R.drawable.i_play : R.drawable.i_music, Ui.ON);
        play.setBackground(Ui.shape(a, 0x99000000, 16, 0));
        play.setPadding(Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6));
        frame.addView(play, new FrameLayout.LayoutParams(Ui.dp(a, 30), Ui.dp(a, 30), Gravity.CENTER));
        if (item.duration > 0) {
            frame.addView(a.durationBadge(Ui.time(item.duration)),
                    new FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT | Gravity.BOTTOM));
        }
        card.addView(frame, new LinearLayout.LayoutParams(Ui.dp(a, 100), Ui.dp(a, 60)));
        LinearLayout texts = Ui.column(a);
        texts.setPadding(Ui.dp(a, 10), 0, Ui.dp(a, 4), 0);
        TextView title = Ui.label(a, item.name, 13, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        texts.addView(Ui.label(a, Ui.size(item.size), 11, Ui.GREY, false));
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(Ui.tap(a, R.drawable.i_more, Ui.GREY, "More options", new Runnable() {
            public void run() {
                menu(item);
            }
        }));
        Ui.click(card, new Runnable() {
            public void run() {
                a.open(item.uri, item.mime);
            }
        });
        return card;
    }

    private void menu(final Item item) {
        final List<String> options = new ArrayList<String>();
        options.add("Play");
        options.add("Share");
        options.add("Rename");
        options.add("Delete");
        options.add(playlist == null ? "Add to playlist" : "Remove from playlist");
        a.choose(item.name, options.toArray(new String[0]), new MainActivity.Pick() {
            public void on(int which) {
                if (which == 0) a.open(item.uri, item.mime);
                else if (which == 1) share(item);
                else if (which == 2) rename(item);
                else if (which == 3) delete(item);
                else if (playlist == null) addTo(item);
                else removeFrom(item);
            }
        });
    }

    private void share(Item item) {
        a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(item.mime)
                .putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uri))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"));
    }

    private void rename(final Item item) {
        int dot = item.name.lastIndexOf('.');
        final String extension = dot > 0 ? item.name.substring(dot) : "";
        a.ask("Rename", dot > 0 ? item.name.substring(0, dot) : item.name, new MainActivity.Text() {
            public void on(String value) {
                value = value.replaceAll("[\\\\/:*?\"<>|]", "_");
                if (value.length() == 0) return;
                try {
                    ContentValues v = new ContentValues();
                    v.put("_display_name", value + extension);
                    a.getContentResolver().update(Uri.parse(item.uri), v, null, null);
                } catch (Exception e) {
                    a.toast("This file cannot be renamed");
                }
                a.redraw();
            }
        });
    }

    private void delete(final Item item) {
        a.confirm("Delete file?", item.name, new Runnable() {
            public void run() {
                try {
                    a.getContentResolver().delete(Uri.parse(item.uri), null, null);
                } catch (Exception e) {
                    a.toast("This file cannot be deleted here");
                }
                a.redraw();
            }
        });
    }

    // ------------------------------------------------------------------ playlists

    private JSONObject lists() {
        try {
            return new JSONObject(Task.prefs(a).getString("playlists", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void store(JSONObject o) {
        Task.prefs(a).edit().putString("playlists", o.toString()).apply();
    }

    private List<String> names() {
        List<String> names = new ArrayList<String>();
        for (Iterator<String> i = lists().keys(); i.hasNext(); ) names.add(i.next());
        return names;
    }

    private void create(final Item item) {
        a.ask("New playlist", "", new MainActivity.Text() {
            public void on(String value) {
                if (value.length() == 0) return;
                try {
                    JSONObject o = lists();
                    if (!o.has(value)) o.put(value, new JSONArray());
                    if (item != null) o.getJSONArray(value).put(item.uri);
                    store(o);
                } catch (Exception ignored) {
                }
                a.redraw();
            }
        });
    }

    private void addTo(final Item item) {
        final List<String> names = names();
        names.add("+ New playlist");
        a.choose("Add to playlist", names.toArray(new String[0]), new MainActivity.Pick() {
            public void on(int which) {
                if (which == names.size() - 1) {
                    create(item);
                    return;
                }
                try {
                    JSONObject o = lists();
                    o.getJSONArray(names.get(which)).put(item.uri);
                    store(o);
                    a.toast("Added");
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void removeFrom(Item item) {
        try {
            JSONObject o = lists();
            JSONArray old = o.getJSONArray(playlist), kept = new JSONArray();
            for (int i = 0; i < old.length(); i++) if (!old.getString(i).equals(item.uri)) kept.put(old.getString(i));
            store(o.put(playlist, kept));
        } catch (Exception ignored) {
        }
        a.redraw();
    }

    private void playlists(LinearLayout list, List<Item> all) {
        if (playlist != null) {
            list.addView(Ui.label(a, playlist, 16, Ui.TEXT, true), Ui.margin(a, 0, 8, 0, 0));
            JSONArray uris = lists().optJSONArray(playlist);
            if (uris != null) for (int i = 0; i < uris.length(); i++) {
                for (Item item : all) {
                    if (item.uri.equals(uris.optString(i))) list.addView(row(item), Ui.margin(a, 0, 8, 0, 0));
                }
            }
            return;
        }
        list.addView(Ui.button(a, "+ New playlist", false, new Runnable() {
            public void run() {
                create(null);
            }
        }), Ui.margin(a, 0, 8, 0, 0));
        for (final String name : names()) {
            LinearLayout card = a.card();
            card.addView(Ui.label(a, name + "  (" + lists().optJSONArray(name).length() + ")", 14, Ui.TEXT, true),
                    new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(Ui.tap(a, R.drawable.i_trash, Ui.GREY, "Delete playlist", new Runnable() {
                public void run() {
                    a.confirm("Delete playlist?", "The files stay on your phone.", new Runnable() {
                        public void run() {
                            JSONObject o = lists();
                            o.remove(name);
                            store(o);
                            a.redraw();
                        }
                    });
                }
            }));
            Ui.click(card, new Runnable() {
                public void run() {
                    playlist = name;
                    a.redraw();
                }
            });
            list.addView(card, Ui.margin(a, 0, 8, 0, 0));
        }
    }
}
