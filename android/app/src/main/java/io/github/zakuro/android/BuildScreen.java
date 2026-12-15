package io.github.zakuro.android;

import android.app.Activity;
import android.app.Dialog;
import android.app.Presentation;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Random;

/**
 * Black screens for a long build, which keep an OLED panel dark: only the game's name, a progress bar and the time left
 * show, on the page's own screen. They fade in and out, and move to another place while they can't be seen, so no pixel
 * stays lit. A touch or a button on either screen ends it, and does nothing else.
 */
final class BuildScreen {
    static final String LABEL = "Black screen";
    /** A build left alone this long goes black by itself. */
    static final long IDLE_MS = 15_000;

    private static final long FADE_MS = 3_000, HOLD_MS = 6_000, DARK_MS = 500, CYCLE_MS = 2 * FADE_MS + HOLD_MS + DARK_MS;
    /** How often it is redrawn while it fades: few frames, as the processor is busy compiling. */
    private static final long FADE_TICK_MS = 50;
    /** The text is white at most this much: bright enough to read in the dark. */
    private static final float BRIGHTEST = 0.65f;
    private static final int WIDTH_DP = 320, MARGIN_DP = 16, ICON_DP = 20;

    private final Dialog main;
    private Dialog other;
    private final Runnable closed;
    private boolean open = true;

    /** Shows it over activity's screen and the second one; closed runs once it is gone. */
    static BuildScreen show(Activity activity, String game, BuildProgress progress, Runnable closed) {
        return new BuildScreen(activity, game, progress, closed);
    }

    private BuildScreen(Activity activity, String game, BuildProgress progress, Runnable closed) {
        this.closed = closed;
        main = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            /** Whether a press began here: it ends this on its release, so that none of it reaches the page's Stop. */
            private boolean pressed;

            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                // the volume keys keep working
                if (e.isSystem() && e.getKeyCode() != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) pressed = true;
                else if (e.getAction() == KeyEvent.ACTION_UP && pressed) close();
                return true;
            }
            @Override public boolean dispatchTouchEvent(MotionEvent e) { return touched(e); }
        };
        black(main, new Drift(activity, game, progress));
        Display second = GamePicker.secondDisplay(activity);
        if (second == null) return;
        try {
            other = new Presentation(activity, second, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
                @Override public boolean dispatchTouchEvent(MotionEvent e) { return touched(e); }
            };
            other.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            black(other, new FrameLayout(other.getContext()));
        } catch (WindowManager.InvalidDisplayException | WindowManager.BadTokenException e) {
            Log.w("EmblemDS", "Could not turn display " + second.getDisplayId() + " black", e);
            other = null;
        }
    }

    private static void black(Dialog dialog, View content) {
        Window window = dialog.getWindow();
        window.setWindowAnimations(0);
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        content.setBackgroundColor(Color.BLACK);
        dialog.setContentView(content);
        GamePicker.fullscreen(window, content);
        dialog.show();
    }

    /** Ends on the finger's release, so that no part of the touch reaches what is below. */
    private boolean touched(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) close();
        return true;
    }

    void close() {
        if (!open) return;
        open = false;
        main.dismiss();
        if (other != null) other.dismiss();
        closed.run();
    }

    /** The moon ahead of a button's label. */
    static void icon(Context c, Glass.Look look, Button button) {
        Drawable moon = Glass.drawable(c, "exalt_moon").mutate();
        moon.setTint(look.ink);
        int size = Glass.dp(c, ICON_DP);
        moon.setBounds(0, 0, size, size);
        button.setCompoundDrawablesRelative(moon, null, null, null);
        button.setCompoundDrawablePadding(Glass.dp(c, 8));
    }

    /** How visible the progress is, 0 to 1, this long after it began. */
    static float shown(long ms) {
        long at = ms % CYCLE_MS;
        if (at < FADE_MS) return smooth((float) at / FADE_MS);
        if (at < FADE_MS + HOLD_MS) return 1;
        return smooth(Math.max(0, 1 - (float) (at - FADE_MS - HOLD_MS) / FADE_MS));
    }

    private static float smooth(float t) { return t * t * (3 - 2 * t); }

    /** Which fade this is: it has a place of its own. */
    static long cycle(long ms) { return ms / CYCLE_MS; }

    /** Where size long fits in room with at, 0 to 1, of the way along it; at the start when it doesn't fit. */
    static float place(float at, int room, int size) { return at * Math.max(0, room - size); }

    /** The game's name, bar and time left, in a place that changes with each fade. */
    private static final class Drift extends FrameLayout {
        private final BuildProgress progress;
        private final LinearLayout block;
        private final TextView step, left;
        private final Bar bar;
        private final Random random = new Random();
        private final long startedMs = BuildProgress.now();
        private final Runnable tick = this::tick;
        private long cycle = -1;
        private float atX, atY;

        Drift(Context c, String game, BuildProgress progress) {
            super(c);
            this.progress = progress;
            block = new LinearLayout(c);
            block.setOrientation(LinearLayout.VERTICAL);
            int margin = Glass.dp(c, MARGIN_DP);
            block.setPadding(margin, margin, margin, margin);
            block.setAlpha(0);
            block.addView(line(c, game, 20, Glass.SEMIBOLD));
            // ahead of the bar and the time, which are this step's, not the whole build's
            step = line(c, "", 13, Glass.REGULAR);
            block.addView(step);
            bar = new Bar(c);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, Glass.dp(c, 4));
            size.topMargin = size.bottomMargin = Glass.dp(c, 12);
            block.addView(bar, size);
            left = line(c, "", 16, Glass.MEDIUM);
            block.addView(left);
            addView(block, new LayoutParams(Glass.dp(c, WIDTH_DP), -2, Gravity.TOP | Gravity.LEFT));
        }

        private static TextView line(Context c, String text, float sp, int weight) {
            TextView t = Glass.label(c, Glass.DARK, text, sp, weight, Color.WHITE);
            t.setPadding(0, Glass.dp(c, 3), 0, Glass.dp(c, 3));
            return t;
        }

        private void tick() {
            long now = BuildProgress.now(), ms = now - startedMs;
            if (cycle(ms) != cycle) { cycle = cycle(ms); atX = random.nextFloat(); atY = random.nextFloat(); }
            String time = progress.timeLeft(now);
            if (!time.contentEquals(left.getText())) left.setText(time);
            left.setVisibility(time.isEmpty() ? GONE : VISIBLE);
            if (!progress.step().contentEquals(step.getText())) step.setText(progress.step());
            bar.show(progress.fraction());
            place();
            block.setAlpha(BRIGHTEST * shown(ms));
            postDelayed(tick, FADE_TICK_MS);
        }

        private void place() {
            block.setTranslationX(BuildScreen.place(atX, getWidth() - getPaddingLeft() - getPaddingRight(), block.getWidth()));
            block.setTranslationY(BuildScreen.place(atY, getHeight() - getPaddingTop() - getPaddingBottom(), block.getHeight()));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) { super.onLayout(changed, l, t, r, b); place(); }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); tick(); }

        @Override protected void onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow(); }
    }

    private static final class Bar extends View {
        private static final int TRACK = 0x40FFFFFF;
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private double fraction = BuildProgress.UNKNOWN;

        Bar(Context c) { super(c); }

        void show(double fraction) {
            if (fraction == this.fraction) return;
            this.fraction = fraction;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = h / 2;
            pen.setColor(TRACK);
            canvas.drawRoundRect(0, 0, w, h, r, r, pen);
            if (fraction <= 0) return;
            pen.setColor(Glass.DARK.cursor);
            canvas.drawRoundRect(0, 0, Math.max(h, (float) (w * Math.min(1, fraction))), h, r, r, pen);
        }
    }
}
