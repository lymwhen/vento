// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;
import android.content.SharedPreferences;

import net.pgaskin.remotedesktop.control.input.Config;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * The input stack's tunables, as preferences.
 *
 * <p>{@link Config} has about ninety fields and nearly all of them are
 * reverse-engineered constants for comparison against RealVNC Viewer, not user
 * settings. Offered here are the ones that are a matter of preference.
 *
 * <p>The table is read twice: once to build the screen and once to build a
 * {@link Config}, so every preference shown has an effect. The same idea as
 * {@link net.pgaskin.remotedesktop.backend.BackendOption}, except that the app
 * owns both ends, so a tunable is a pair of lambdas on a field rather than a
 * string key into a map.
 *
 * <p>A preference that has never been touched is <em>absent</em>, and
 * {@link #defaults} answers for it.
 */
public final class InputSettings {

    public static final String FILE = "settings_input";
    public static final String KEY_JOYSTICK_VISIBILITY = "joystick.visibility";
    public static final String KEY_PAN_MODE = "pan.mode";
    public static final String KEY_KEYBOARD_INPUT_MODE = "keyboard.inputMode";

    /**
     * One field of {@link Config}, in both directions.
     *
     * @param read  its value in a given config, as a preference string; used
     *              for the default shown when nothing is stored
     * @param write parse a stored string back into the config
     */
    public record Tunable(String key, int labelRes, int summaryRes, Kind kind,
                          Function<Config, String> read, BiConsumer<Config, String> write) {
    }

    public enum Kind {
        BOOL,
        /** A number, in whatever unit the label says. Stored as text. */
        NUMBER
    }

    private static Tunable bool(String key, int labelRes, int summaryRes,
                                Function<Config, Boolean> get, BiConsumer<Config, Boolean> set) {
        return new Tunable(key, labelRes, summaryRes, Kind.BOOL,
                c -> Boolean.toString(get.apply(c)),
                (c, v) -> set.accept(c, Boolean.parseBoolean(v)));
    }

    private static Tunable number(String key, int labelRes, int summaryRes,
                                  Function<Config, Float> get, BiConsumer<Config, Float> set) {
        return new Tunable(key, labelRes, summaryRes, Kind.NUMBER,
                c -> trim(get.apply(c)),
                (c, v) -> {
                    try {
                        set.accept(c, Float.parseFloat(v.trim()));
                    } catch (NumberFormatException ignored) {
                        // A field left empty or full of nonsense keeps the default
                        // value; refusing to start over a typo would be worse.
                    }
                });
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** "3" rather than "3.0", since these are shown in an editable text box. */
    private static String trim(float v) {
        return v == Math.rint(v) ? Integer.toString((int) v) : Float.toString(v);
    }

    private static final List<Tunable> TUNABLES = List.of(
            bool("naturalScrolling", R.string.input_natural_scrolling,
                    R.string.input_natural_scrolling_summary,
                    c -> c.naturalScrolling, (c, v) -> c.naturalScrolling = v),
            bool("recentreCursorOnZoom", R.string.input_recentre_cursor_on_zoom,
                    R.string.input_recentre_cursor_on_zoom_summary,
                    c -> c.recentreCursorOnZoom, (c, v) -> c.recentreCursorOnZoom = v),
            bool("panMarginInsets", R.string.input_pan_margin_insets,
                    R.string.input_pan_margin_insets_summary,
                    c -> c.panMarginInsets, (c, v) -> c.panMarginInsets = v),
            number("panMarginPx", R.string.input_pan_margin_px,
                    R.string.input_pan_margin_px_summary,
                    c -> c.panMarginPx, (c, v) -> c.panMarginPx = v),
            bool("keyboardHaptics", R.string.input_keyboard_haptics,
                    R.string.input_keyboard_haptics_summary,
                    c -> c.keyboardHaptics, (c, v) -> c.keyboardHaptics = v),
            bool("mouseCapture", R.string.input_mouse_capture,
                    R.string.input_mouse_capture_summary,
                    c -> c.mouseCapture, (c, v) -> c.mouseCapture = v),
            number("mouseSpeed", R.string.input_mouse_speed,
                    R.string.input_mouse_speed_summary,
                    c -> c.mouseSpeed, (c, v) -> c.mouseSpeed = v),
            number("mouseWheelStep", R.string.input_mouse_wheel_step,
                    R.string.input_mouse_wheel_step_summary,
                    c -> c.mouseWheelStep, (c, v) -> c.mouseWheelStep = v),
            number("tp.pointerSpeed", R.string.input_tp_pointer_speed,
                    R.string.input_tp_pointer_speed_summary,
                    c -> c.padSpeed, (c, v) -> c.padSpeed = clamp(v, 0.25f, 3.0f)),
            number("tp.scrollSpeed", R.string.input_tp_scroll_speed,
                    R.string.input_tp_scroll_speed_summary,
                    c -> c.scrollSpeed, (c, v) -> c.scrollSpeed = clamp(v, 0.25f, 3.0f)),
            bool("tp.naturalScroll", R.string.input_tp_natural_scroll,
                    R.string.input_tp_natural_scroll_summary,
                    c -> c.twoFingerNatural, (c, v) -> c.twoFingerNatural = v),
            bool("tp.pointerAcceleration", R.string.input_tp_pointer_acceleration,
                    R.string.input_tp_pointer_acceleration_summary,
                    c -> c.accelEnabled, (c, v) -> c.accelEnabled = v),
            bool("tp.inertialScroll", R.string.input_tp_inertial_scroll,
                    R.string.input_tp_inertial_scroll_summary,
                    c -> c.inertiaEnabled, (c, v) -> c.inertiaEnabled = v),
            number("joystick.speed", R.string.input_joystick_speed,
                    R.string.input_joystick_speed_summary,
                    c -> c.joystickSpeed, (c, v) -> c.joystickSpeed = clamp(v, 0.25f, 3.0f)));

    private InputSettings() {
    }

    public static List<Tunable> tunables() {
        return TUNABLES;
    }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** What the stack runs on before any override. */
    public static Config defaults(float density) {
        return Config.improved(density);
    }

    /** The defaults with the stored overrides applied, as a session uses them. */
    public static Config config(Context ctx, float density) {
        final Config c = defaults(density);
        final SharedPreferences p = prefs(ctx);
        for (Tunable t : TUNABLES) {
            final String v = p.getString(t.key(), null);
            if (v != null && !v.isEmpty()) {
                t.write().accept(c, v);
            }
        }
        return c;
    }

    /** The joystick visibility preference, shared by the toolbar and settings. */
    public static net.pgaskin.remotedesktop.control.input.Joystick.Visibility
            joystickVisibility(Context ctx) {
        return net.pgaskin.remotedesktop.control.input.Joystick.Visibility.parse(
                prefs(ctx).getString(KEY_JOYSTICK_VISIBILITY, "auto"));
    }

    /** Whether the pan control is the joystick or the fixed origin point. */
    public static net.pgaskin.remotedesktop.control.input.Joystick.Mode
            panMode(Context ctx) {
        return net.pgaskin.remotedesktop.control.input.Joystick.Mode.parse(
                prefs(ctx).getString(KEY_PAN_MODE, "origin"));
    }

    public static void setPanMode(Context ctx, String value) {
        prefs(ctx).edit().putString(KEY_PAN_MODE, value).apply();
    }

    public static net.pgaskin.remotedesktop.control.input.KeyboardInputMode
            keyboardInputMode(Context ctx) {
        return net.pgaskin.remotedesktop.control.input.KeyboardInputMode.parse(
                prefs(ctx).getString(KEY_KEYBOARD_INPUT_MODE, "smart"));
    }

    public static void setKeyboardInputMode(Context ctx, String value) {
        prefs(ctx).edit().putString(KEY_KEYBOARD_INPUT_MODE, value).apply();
    }

    /** Removes every override, restoring the defaults. */
    public static void clearOverrides(Context ctx) {
        final SharedPreferences.Editor e = prefs(ctx).edit();
        for (Tunable t : TUNABLES) {
            e.remove(t.key());
        }
        e.remove(KEY_JOYSTICK_VISIBILITY);
        e.remove(KEY_PAN_MODE);
        e.remove(KEY_KEYBOARD_INPUT_MODE);
        e.apply();
    }
}
