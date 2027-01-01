package com.alnoor.downloader;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The card of one download, its "More options" menu and its wording. GPL-3.0. */
final class Cards {
    private final MainActivity a;

    Cards(MainActivity activity) {
        a = activity;
    }

    private int dp(int v) {
        return Ui.dp(a, v);
    }

    /** What went wrong, in words a person can act on. The raw text stays under "Details". */
    static String friendly(String error) {
        String e = error.toLowerCase(Locale.US);
        if (e.contains("not a bot")) return "YouTube has stopped requests for now (bot check). Waiting YouTube downloads are paused. Try again after a few hours.";
        if (e.contains("403") || e.contains("forbidden")) return "This website does not allow downloading this file.";
        if (e.contains("404") || e.contains("no longer on the server")) return "The file is no longer on the server.";
        if (e.contains("storage") || e.contains("no space")) return "Not enough storage space on your phone.";
        if (e.contains("unsupported file")) return "This is not a video or audio file, so it was not saved.";
        if (e.contains("unsafe redirect")) return "The website redirected to an unsafe address.";
        if (e.contains("unsupported url")) return "This link is not supported.";
        if (e.contains("drm")) return "This video is protected and cannot be downloaded.";
        if (e.contains("private") || e.contains("sign in") || e.contains("log in")) {
            return "This video is private or needs a sign-in.";
        }
        if (e.contains("timed out") || e.contains("connection") || e.contains("resolve") || e.contains("network")) {
            return "Connection problem. Check your internet and retry.";
        }
        return "The download could not be completed. See Details.";
    }

    private static String meta(Task t) {
        String s = t.quality;
        if (t.startMs > 0) s += String.format(Locale.US, " \u2022 started in %.1fs", t.startMs / 1000.0);
        return s;
    }

    View card(final Task t) {
        LinearLayout card = Ui.column(a);
        card.setBackground(Ui.shape(a, Ui.CARD, 12, Ui.LINE));
        card.setPadding(dp(12), dp(12), dp(8), dp(t.state == Task.DONE ? 12 : 6));
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                a.mark(t);
                return true;
            }
        });

        LinearLayout top = Ui.row(a);
        if (a.marking) {
            CheckBox box = new CheckBox(a);
            box.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
            box.setChecked(a.isMarked(t));
            box.setClickable(false);                    // the whole card is the button
            box.setFocusable(false);
            top.addView(box);
        }
        ImageView picture = new ImageView(a);
        Ui.picture(a, t.image.length() > 0 ? t.image : t.mime.startsWith("video") ? t.uri : "", picture);
        picture.setContentDescription("Thumbnail");
        if (t.image.length() == 0 && !t.mime.startsWith("video")) {
            picture.setImageResource(t.audioOnly ? R.drawable.i_music : R.drawable.i_playbox);
            picture.setColorFilter(Ui.GREY);
            picture.setScaleType(ImageView.ScaleType.CENTER);
        }
        top.addView(picture, new LinearLayout.LayoutParams(dp(76), dp(52)));
        LinearLayout info = Ui.column(a);
        info.setPadding(dp(12), 0, dp(4), 0);
        TextView title = Ui.label(a, t.title, 14, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);
        TextView sub = Ui.label(a, t.state == Task.DONE
                ? Ui.size(t.size) + " \u2022 " + t.quality + "\nCompleted" + meta(t).substring(t.quality.length())
                : meta(t), 12, Ui.GREY, false);
        sub.setMaxLines(2);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sub);
        top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(top);

        if (a.marking) {
            Ui.click(card, new Runnable() {
                public void run() {
                    a.mark(t);
                }
            });
        }
        if (!a.marking) {
            if (t.state == Task.DONE) {
                top.addView(Ui.tap(a, R.drawable.i_play, Ui.ACCENT, "Play", new Runnable() {
                    public void run() {
                        a.open(t.uri, t.mime);
                    }
                }));
                Ui.click(card, new Runnable() {
                    public void run() {
                        a.open(t.uri, t.mime);
                    }
                });
            }
            top.addView(Ui.tap(a, R.drawable.i_more, Ui.GREY, "More options", new Runnable() {
                public void run() {
                    menu(t);
                }
            }));
        }
        if (t.state == Task.DONE) return card;

        final boolean active = t.control != null && !t.control.stop;
        ProgressBar progress = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgress(t.percent);
        progress.setIndeterminate(t.state == Task.SAVING || t.live && t.state == Task.RUNNING);
        ColorStateList color = ColorStateList.valueOf(t.state == Task.FAILED ? Ui.RED
                : t.state == Task.RUNNING || t.state == Task.SAVING ? Ui.GREEN : Ui.GREY);
        progress.setProgressTintList(color);
        progress.setIndeterminateTintList(color);
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, dp(12));
        bar.topMargin = dp(6);
        bar.rightMargin = dp(4);
        card.addView(progress, bar);

        LinearLayout numbers = Ui.row(a);
        numbers.setPadding(0, 0, dp(4), 0);
        String amount = t.got > 0 ? Ui.size(t.got) + (t.total > 0 ? " of " + Ui.size(t.total) : "") : t.amount;
        String left = t.live ? "Live" : t.percent + "%";
        numbers.addView(Ui.label(a, left + (amount.length() > 0 ? " \u2022 " + amount : ""), 12, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, -2, 1));
        String status = t.state == Task.SAVING ? "Saving..."
                : t.state == Task.QUEUED ? (t.speed.length() > 0 ? t.speed : "Waiting in queue")
                : t.state == Task.RUNNING ? (t.speed.length() > 0 ? t.speed : "Starting...")
                : t.state == Task.PAUSED ? "Paused" : "Failed";
        if (t.state == Task.RUNNING && t.eta >= 0 && !t.live) status += " \u2022 " + Ui.time(t.eta) + " left";
        TextView right = Ui.label(a, status, 12, t.state == Task.FAILED ? Ui.RED : Ui.GREY, false);
        right.setGravity(Gravity.RIGHT);
        right.setSingleLine(true);
        numbers.addView(right);
        card.addView(numbers);
        if (t.state == Task.FAILED) {
            card.addView(Ui.label(a, friendly(t.error), 12, Ui.RED, false), Ui.margin(a, 0, 4, 4, 0));
        }
        if (a.marking) return card;

        LinearLayout actions = Ui.row(a);
        actions.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        if (t.state != Task.SAVING) {
            String word = t.state == Task.FAILED ? "Retry" : active ? (t.live ? "Stop & Save" : "Pause") : "Resume";
            actions.addView(Ui.text(a, word, Ui.ACCENT, new Runnable() {
                public void run() {
                    if (active) DownloadService.pause(t);
                    else DownloadService.start(a, t);
                    a.refreshTasks();
                }
            }));
        }
        actions.addView(Ui.text(a, "Cancel", Ui.GREY, new Runnable() {
            public void run() {
                a.cancel(t);
            }
        }));
        card.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private void menu(final Task t) {
        final List<String> items = new ArrayList<String>();
        final List<Runnable> actions = new ArrayList<Runnable>();
        final boolean active = t.control != null && !t.control.stop;
        if (t.state == Task.DONE) {
            add(items, actions, "Play", new Runnable() {
                public void run() {
                    a.open(t.uri, t.mime);
                }
            });
            add(items, actions, "Share", new Runnable() {
                public void run() {
                    a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(t.mime)
                            .putExtra(Intent.EXTRA_STREAM, Uri.parse(t.uri))
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"));
                }
            });
        } else if (t.state != Task.SAVING) {
            add(items, actions, t.state == Task.FAILED ? "Retry" : active ? "Pause" : "Resume", new Runnable() {
                public void run() {
                    if (active) DownloadService.pause(t);
                    else DownloadService.start(a, t);
                    a.refreshTasks();
                }
            });
        }
        add(items, actions, "Copy link", new Runnable() {
            public void run() {
                ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
                        .setPrimaryClip(ClipData.newPlainText("link", t.url));
                a.toast("Link copied");
            }
        });
        add(items, actions, "Details", new Runnable() {
            public void run() {
                a.message("Details", t.title + "\n\nQuality: " + meta(t)
                        + (t.size > 0 ? "\nSize: " + Ui.size(t.size) : "") + "\n\nLink: " + t.url
                        + (t.error.length() > 0 ? "\n\nError: " + t.error : ""));
            }
        });
        add(items, actions, "Select to delete", new Runnable() {
            public void run() {
                a.mark(t);
            }
        });
        add(items, actions, t.state == Task.DONE ? "Remove from list" : "Cancel download", new Runnable() {
            public void run() {
                a.cancel(t);
            }
        });
        a.choose(t.title, items.toArray(new String[0]), new MainActivity.Pick() {
            public void on(int which) {
                actions.get(which).run();
            }
        });
    }

    private static void add(List<String> items, List<Runnable> actions, String name, Runnable action) {
        items.add(name);
        actions.add(action);
    }
}
