// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.provider.Settings;

/**
 * What a connection says about the shape of the screen it is drawn on.
 *
 * <p>One setting for two effects, because they are one request: a machine whose
 * desktop is tall wants a tall window to draw it in, and a window that turns
 * sideways under a phone that did not mean to turn defeats the choice. The names
 * are therefore one vocabulary, shared by {@code SessionOrientation} here and the
 * {@code Orientation} row of the FreeRDP backend's catalog — the last of which
 * is where the desktop's own size is decided, in the crate beside it.
 *
 * <p>Locked, not preferred, except when the user has turned system auto-rotate
 * on: a landscape session then requests sensor landscape so the phone can be
 * held either way round while still never turning portrait. With auto-rotate off
 * the plain fixed orientation is used, because an orientation the accelerometer
 * may overrule is a setting nobody can rely on, and a session is the one place
 * where a picture that reflows by itself is a picture that moves out from under
 * a finger that was aimed at it.
 *
 * <p>The activity's manifest entry already declares {@code orientation} among its
 * handled configuration changes, so locking costs no recreated session: the window
 * is resized, the backend is not reconnecting, and the desktop the far end has is
 * whatever the connection asked for.
 */
public final class SessionOrientation {

    public static final String PORTRAIT = "portrait";
    public static final String LANDSCAPE = "landscape";

    /**
     * The key this is stored under, which is {@code Orientation} in the FreeRDP
     * backend's catalog ({@code backends/modules/freerdp/catalog.rs}) rather than an
     * {@code app.} key of this module's. One row for one setting, because the
     * backend is what has to turn the desktop and this activity is what has to hold
     * the phone: split across two keys, the two could be made to disagree.
     *
     * <p>Coupling a preference to a backend's own option name is deliberate and is
     * the reason the catalog's test pins its keys: a renamed key loses the setting,
     * and a lost setting here silently means a desktop in the wrong shape.
     */
    public static final String BACKEND_KEY = "Orientation";

    private SessionOrientation() {
    }

    /**
     * What to ask the activity for, from a connection's option map. Absent, empty
     * or a legacy {@code auto} means landscape, the default orientation.
     */
    public static int requestedFrom(Context ctx, java.util.Map<String, String> options) {
        return toRequested(options.get(BACKEND_KEY), autoRotate(ctx));
    }

    /** Whether the system's auto-rotate setting is on. */
    public static boolean autoRotate(Context ctx) {
        return Settings.System.getInt(ctx.getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
    }

    /** A stored value; portrait is portrait, and anything else is landscape. */
    public static String parse(String value) {
        final String v = value == null ? "" : value.trim();
        return PORTRAIT.equalsIgnoreCase(v) ? PORTRAIT : LANDSCAPE;
    }

    /** The argument for {@code Activity.setRequestedOrientation}. */
    public static int toRequested(String value, boolean autoRotate) {
        if (PORTRAIT.equals(parse(value))) {
            return ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        }
        return autoRotate
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
    }
}