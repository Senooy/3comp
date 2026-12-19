package io.github.zakuro.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.SpannableStringBuilder;
import android.util.Log;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

/**
 * The offer of a newer release with its changelog, then its download and install (ExaltUpdater). Made at each start of
 * the app (from the picker, or from the game when the app starts straight into one) and by "Check for updates".
 */
final class UpdatePrompt {
    /** The caller's window: where the messages and the question go. All called on the UI thread. */
    interface Window {
        void say(String message);
        AlertDialog.Builder question();
        void show(AlertDialog dialog);
        /** False while the window can't take a question nobody asked for (the check at start). */
        default boolean ready() { return true; }
        /** The downloaded update is about to be installed, which closes the app. */
        default void installing() {}
    }

    private static final int TEXT_PADDING_DP = 24;

    /** This start of the app (this process) has made its check, or handed it to the game. */
    private static boolean startChecked;
    private static Toast toast;

    private UpdatePrompt() { }

    /** True once for each start of the app, when the player hasn't turned the check off: the caller must then make it. */
    static boolean claimStartCheck(Context c) {
        if (startChecked || !ExaltUpdater.available(c) || !ExaltUpdater.checksAtStart(c)) return false;
        startChecked = true;
        return true;
    }

    /** A message that takes the place of the one before it, so download progress doesn't queue up behind itself. */
    static void toast(Context c, String message) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(c.getApplicationContext(), message, Toast.LENGTH_LONG);
        toast.show();
    }

    /** "Check for updates": every answer is said. */
    static void check(Activity activity, Window window) {
        window.say("Checking for updates…");
        ask(activity, window, false);
    }

    /** The check at start: silent unless there is an update to offer. */
    static void checkAtStart(Activity activity, Window window) { ask(activity, window, true); }

    private static void ask(Activity activity, Window window, boolean atStart) {
        new Thread(() -> {
            String error = null;
            ExaltUpdater.Release r = null;
            try { r = ExaltUpdater.latest(activity); } catch (Exception e) { error = e.getMessage(); }
            ExaltUpdater.Release release = r;
            String failed = error;
            activity.runOnUiThread(() -> {
                if (failed != null) {
                    // offline is an ordinary start: only a check the player asked for says so
                    if (atStart) Log.w("Zakuro", "Checking for updates at start: " + failed);
                    else if (!gone(activity)) window.say("Could not check: " + failed);
                    return;
                }
                boolean newer = ExaltUpdater.newer(release.tag, ExaltUpdater.currentVersion(activity));
                if (gone(activity) || atStart && !window.ready()) {
                    // the player moved on before the answer: the next time the picker is up asks again
                    if (atStart && newer) startChecked = false;
                    return;
                }
                if (newer) offer(activity, window, release, atStart);
                else if (!atStart) window.say(Glass.APP_NAME + " " + Glass.shownVersion(activity) + " is the latest version.");
            });
        }, "exalt-update-check").start();
    }

    private static void offer(Activity activity, Window window, ExaltUpdater.Release release, boolean atStart) {
        String text = String.format(Locale.ROOT,
                "Download %.0f MB and install it? The app closes to install, so save in a running game first. Games, saves and settings stay.",
                release.size / 1048576.0);
        AlertDialog.Builder question = window.question().setTitle(Glass.APP_NAME + " " + release.tag + " is available")
                .setPositiveButton("Update", (x, w) -> update(activity, window, release)).setNegativeButton("Not now", null);
        // one view, not a message beside it: with both, Android's dialog squeezes its buttons out under a long text
        AlertDialog dialog = question.setView(scrolling(question.getContext(), text, release.notes)).create();
        window.show(dialog);
        // it comes up by itself, under a player's thumbs: Not now is chosen, so a stray A doesn't start a download
        if (atStart && dialog.isShowing()) Palette.confirmKeys(dialog);
    }

    /** The question and the whole changelog; the D-pad scrolls them. */
    private static ScrollView scrolling(Context c, String question, String notes) {
        SpannableStringBuilder content = new SpannableStringBuilder(question);
        Changelog.append(c, content, notes);
        TextView text = new TextView(c);
        text.setText(content);
        text.setId(android.R.id.message); // Palette.dialog colours a question's message by this id, for 3comp's own look
        int pad = Math.round(TEXT_PADDING_DP * c.getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad / 2, pad, 0);
        ScrollView scroll = new ScrollView(c);
        scroll.addView(text);
        Glass.fadeEdges(scroll);
        scroll.setDefaultFocusHighlightEnabled(false); // it would grey the whole changelog while the D-pad scrolls
        scroll.setScrollbarFadingEnabled(false); // a long changelog shows that there is more below
        return scroll;
    }

    private static void update(Activity activity, Window window, ExaltUpdater.Release release) {
        if (!ExaltUpdater.canInstall(activity)) {
            window.say("Allow 3comp to install apps, then choose Check for updates again.");
            ExaltUpdater.openInstallSettings(activity);
            return;
        }
        new Thread(() -> {
            try {
                java.io.File apk = ExaltUpdater.download(activity, release, m -> activity.runOnUiThread(() -> window.say(m)));
                // the player went on to something else: installing now would close it under them
                if (gone(activity)) {
                    activity.runOnUiThread(() -> toast(activity, "Update not installed. Choose Check for updates again."));
                    return;
                }
                activity.runOnUiThread(() -> {
                    window.say("Installing " + release.tag + "… 3comp closes when it is done.");
                    window.installing();
                });
                ExaltUpdater.install(activity, apk, error -> activity.runOnUiThread(() -> { if (error != null) window.say("The update was not installed: " + error); }));
            } catch (Exception e) {
                activity.runOnUiThread(() -> window.say("The update failed: " + e.getMessage()));
            }
        }, "exalt-update").start();
    }

    private static boolean gone(Activity activity) { return activity.isFinishing() || activity.isDestroyed(); }
}
