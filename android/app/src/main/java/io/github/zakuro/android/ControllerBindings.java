package io.github.zakuro.android;

import android.app.AlertDialog;
import android.content.Context;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A game's own controller bindings (GameSettings.controllerBindings, key code to action), for the menus that edit them:
 * what an action has, and the question that binds a physical button to it.
 */
final class ControllerBindings {
    /** The highest key code a binding can hold (GameSettings.from, settings.rs validate). */
    private static final int MAX_KEY_CODE = 1024;
    /** The actions that have no button until one is bound to them (settings.rs Advanced::binding). */
    private static final List<String> UNBOUND = Arrays.asList("quick_save", "quick_load", "none");
    /** The actions whose default button depends on the layout and the sticks' settings, so they may have none. */
    private static final List<String> MAYBE_UNBOUND = Arrays.asList("fast_forward", "fast_forward_down", "touch_screen", "zl", "zr");

    /** A change to a game's bindings, which the menu makes to the settings it keeps, and saves. */
    interface Change { void to(Map<String, String> bindings); }

    /** The actions a menu lists; the motion gate only for a game that has stick motion on. */
    static List<String> targets(GameSettings s) {
        List<String> out = new ArrayList<>();
        for (String target : GameSettings.BINDING_TARGETS)
            if (!target.equals("motion_gate") || s.flag("stick_motion")) out.add(target);
        return out;
    }

    /** The names of the buttons bound to the action; what it has without one when it has none of its own. */
    static String keys(Map<String, String> bindings, String target) {
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, String> entry : bindings.entrySet())
            if (entry.getValue().equals(target)) keys.add(KeyEvent.keyCodeToString(Integer.parseInt(entry.getKey()))
                    .replace("KEYCODE_", "").replaceFirst("^BUTTON_", "").replace('_', ' '));
        if (!keys.isEmpty()) return String.join(", ", keys);
        if (UNBOUND.contains(target)) return "Not set";
        return MAYBE_UNBOUND.contains(target) ? "Default / unassigned" : "Default";
    }

    /** Takes away the buttons bound to the action, which leaves it any default ones. */
    static Change clear(String target) { return bindings -> bindings.values().removeIf(target::equals); }

    /**
     * Asks for a physical button and binds it to the action. Its window has to take input focus, so make it from the
     * activity rather than from a menu on the second display. {@code show} shows the dialog it is given; the keys are
     * listened to from then on, over whatever listener showing it set.
     */
    static void capture(Context context, int theme, String target, Consumer<Change> apply, Consumer<AlertDialog> show) {
        AlertDialog dialog = new AlertDialog.Builder(context, theme).setTitle("Bind " + SettingsDialog.label(target))
                .setMessage("Press a controller button. Back cancels.").setNegativeButton("Cancel", null)
                .setNeutralButton("Clear binding", (d, w) -> apply.accept(clear(target))).create();
        show.accept(dialog);
        int[] pressed = {-1};
        dialog.setOnKeyListener((d, code, event) -> {
            // any key: a handheld's extra buttons (back paddles, M-keys) often do not report as a gamepad
            if (code == KeyEvent.KEYCODE_BACK || code < 0 || code > MAX_KEY_CODE) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) pressed[0] = code;
            if (!event.isCanceled() && event.getAction() == KeyEvent.ACTION_UP && pressed[0] == code) {
                apply.accept(bindings -> bindings.put(Integer.toString(code), target));
                d.dismiss();
            }
            return true;
        });
    }
}
