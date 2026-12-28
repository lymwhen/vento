// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;

import net.pgaskin.remotedesktop.backend.BackendOption;
import net.pgaskin.remotedesktop.control.input.TouchMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Per-connection settings the <em>app</em> owns.
 *
 * <p>A {@link BackendOption} normally describes a backend's own setting. These
 * are settings of this app that need a different value per machine, which the
 * app's settings tree cannot express. They are stored in the same map as a
 * backend's own options and shown by the same editor rows, so the user sees
 * one kind of setting rather than two. The keys carry a prefix no backend uses,
 * and {@link Options#forConnection} passes a backend only its own keys.
 *
 * <p>Nothing goes here that a backend could decide for itself. Whether the far
 * end <em>can</em> resize is a fact about a live session; whether it may be
 * <em>asked</em> to is a setting of this app, and only the second one is here.
 */
public final class AppOptions {

    /** Namespaced, because these share a map with every backend's own keys. */
    public static final String FOLLOW_WINDOW = "app.FollowWindow";

    /**
     * vento: how a finger on the session's surface becomes input at the far end.
     * Per connection rather than a global preference, so future modes can be
     * chosen per machine. ToRDP currently ships only the strict RDPEI channel.
     */
    public static final String TOUCH_MODE = "app.TouchMode";

    /** RT remote multitouch: forward every finger to the RDPEI channel. */
    public static final String REMOTE_MULTITOUCH = "app.RemoteMultitouch";

    private AppOptions() {
    }

    /**
     * The app's per-connection rows. What a backend can act on itself — the screen
     * shape among them — is that backend's own row instead, so that one setting is
     * one row in the editor rather than two that have to be kept in step: see
     * {@link SessionOrientation#BACKEND_KEY}.
     */
    public static List<BackendOption> options(Context ctx) {
        final List<BackendOption> out = new ArrayList<>(List.of(
                BackendOption.bool(FOLLOW_WINDOW,
                        ctx.getString(R.string.option_follow_window),
                        ctx.getString(R.string.option_follow_window_summary),
                        false, BackendOption.Scope.CONNECTION, false),
                BackendOption.choice(TOUCH_MODE,
                        ctx.getString(R.string.option_touch_mode),
                        ctx.getString(R.string.option_touch_mode_summary),
                        TouchMode.TOUCH.value(), BackendOption.Scope.CONNECTION, false,
                        // vento: the strict touch channel, which needs a far end that takes
                        // touch and says so when it does not.
                        new BackendOption.Choice(TouchMode.TOUCH.value(),
                                ctx.getString(R.string.touch_mode_touch), null, null),
                        new BackendOption.Choice(TouchMode.TOUCHPAD.value(),
                                ctx.getString(R.string.touch_mode_touchpad), null, null)),
                BackendOption.bool(REMOTE_MULTITOUCH,
                        ctx.getString(R.string.option_remote_multitouch),
                        ctx.getString(R.string.option_remote_multitouch_summary),
                        false, BackendOption.Scope.CONNECTION, false)));
        return List.copyOf(out);
    }

    public static boolean followWindow(Map<String, String> options) {
        return Boolean.parseBoolean(options.getOrDefault(FOLLOW_WINDOW, "false"));
    }

    /** The touch mode, defaulting to the strict RDPEI channel. */
    public static TouchMode touchMode(Map<String, String> options) {
        return TouchMode.parse(options.get(TOUCH_MODE));
    }

    public static boolean remoteMultitouch(Map<String, String> options) {
        return Boolean.parseBoolean(options.getOrDefault(REMOTE_MULTITOUCH, "false"));
    }
}
