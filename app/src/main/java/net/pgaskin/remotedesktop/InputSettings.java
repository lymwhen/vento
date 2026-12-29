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
 * settings. Offered here are the ones that are a matter of preference, plus
 * the four scroll bar numbers, which can only be judged against a document
 * that really scrolls.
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
    public record Tunable(String key, String label, String summary, Kind kind,
                          Function<Config, String> read, BiConsumer<Config, String> write) {
    }

    public enum Kind {
        BOOL,
        /** A number, in whatever unit the label says. Stored as text. */
        NUMBER
    }

    private static Tunable bool(String key, String label, String summary,
                                Function<Config, Boolean> get, BiConsumer<Config, Boolean> set) {
        return new Tunable(key, label, summary, Kind.BOOL,
                c -> Boolean.toString(get.apply(c)),
                (c, v) -> set.accept(c, Boolean.parseBoolean(v)));
    }

    private static Tunable number(String key, String label, String summary,
                                  Function<Config, Float> get, BiConsumer<Config, Float> set) {
        return new Tunable(key, label, summary, Kind.NUMBER,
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
            bool("naturalScrolling", "Natural scrolling",
                    "Invert the scroll direction of the mouse wheel.",
                    c -> c.naturalScrolling, (c, v) -> c.naturalScrolling = v),
            bool("recentreCursorOnZoom", "Recenter cursor when zooming",
                    "Move the cursor to the center of the view when the zoom changes.",
                    c -> c.recentreCursorOnZoom, (c, v) -> c.recentreCursorOnZoom = v),
            bool("panMarginInsets", "Pan margin (display)",
                    "Additional panning space so the edges stay away from the rounded corners, camera cutout, and system bars.",
                    c -> c.panMarginInsets, (c, v) -> c.panMarginInsets = v),
            number("panMarginPx", "Pan margin (px)",
                    "Additional panning space to add to desktop edges, whether or not anything is over them.",
                    c -> c.panMarginPx, (c, v) -> c.panMarginPx = v),
            bool("keyboardHaptics", "Extension keyboard haptics",
                    "Vibrate when pressing extension keyboard keys.",
                    c -> c.keyboardHaptics, (c, v) -> c.keyboardHaptics = v),
            bool("mouseCapture", "Capture physical mouse",
                    "Capture the pointer while connected to send relative motion instead of using the local cursor.",
                    c -> c.mouseCapture, (c, v) -> c.mouseCapture = v),
            number("mouseSpeed", "Physical mouse speed",
                    "Multiplier for captured mouse motion.",
                    c -> c.mouseSpeed, (c, v) -> c.mouseSpeed = v),
            number("mouseWheelStep", "Physical mouse wheel step",
                    "Wheel detents per scroll event sent. Increase for high-resolution wheels.",
                    c -> c.mouseWheelStep, (c, v) -> c.mouseWheelStep = v),
            number("overlayWheelTicksPerClick", "Scroll bar gearing (ticks per click)",
                    "Ticks between scroll events at rate 1, scaling down towards the ends of the bar.",
                    c -> c.overlayWheelTicksPerClick, (c, v) -> c.overlayWheelTicksPerClick = v),
            number("overlayWheelMaxRate", "Scroll bar maximum rate (clicks per tick)",
                    "Scroll rate at the ends of the bar, scaling to zero at the middle.",
                    c -> c.overlayWheelMaxRate, (c, v) -> c.overlayWheelMaxRate = v),
            number("overlayWheelTickMs", "Scroll bar tick (ms)",
                    "Interval the two settings above are counted in.",
                    c -> (float) c.overlayWheelTickMs,
                    (c, v) -> c.overlayWheelTickMs = (long) (float) v),
            number("overlayWheelStartDelayTicks", "Scroll bar repeat delay (ticks)",
                    "Ticks before the first scroll event repeats, so a tap is a single scroll.",
                    c -> (float) c.overlayWheelStartDelayTicks,
                    (c, v) -> c.overlayWheelStartDelayTicks = (int) (float) v),
            number("tp.pointerSpeed", "Touchpad pointer speed",
                    "Multiplier for touchpad pointer movement (0.25 to 3.00).",
                    c -> c.padSpeed, (c, v) -> c.padSpeed = clamp(v, 0.25f, 3.0f)),
            number("tp.scrollSpeed", "Touchpad scroll speed",
                    "Multiplier for two-finger touchpad scrolling (0.25 to 3.00).",
                    c -> c.scrollSpeed, (c, v) -> c.scrollSpeed = clamp(v, 0.25f, 3.0f)),
            bool("tp.naturalScroll", "Touchpad natural scrolling",
                    "Invert the two-finger scroll direction on the touchpad.",
                    c -> c.twoFingerNatural, (c, v) -> c.twoFingerNatural = v),
            bool("tp.pointerAcceleration", "Touchpad pointer acceleration",
                    "Scale touchpad pointer movement with speed.",
                    c -> c.accelEnabled, (c, v) -> c.accelEnabled = v),
            bool("tp.inertialScroll", "Touchpad inertial scrolling",
                    "Keep scrolling briefly after a two-finger flick.",
                    c -> c.inertiaEnabled, (c, v) -> c.inertiaEnabled = v),
            number("joystick.speed", "Joystick speed",
                    "Multiplier for the on-screen joystick pan speed (0.25 to 3.00).",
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
                prefs(ctx).getString(KEY_PAN_MODE, "joystick"));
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
