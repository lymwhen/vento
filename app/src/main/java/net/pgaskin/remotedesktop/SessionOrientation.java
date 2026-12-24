// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.pm.ActivityInfo;

/**
 * What a connection says about the shape of the screen it is drawn on.
 *
 * <p>One setting for two effects, because they are one request: a machine whose
 * desktop is tall wants a tall window to draw it in, and a window that turns
 * sideways under a phone that did not mean to turn defeats the choice. The names
 * are therefore one vocabulary, shared by {@link AppOptions#SCREEN_ORIENTATION}
 * here and the {@code Orientation} row of the FreeRDP backend's catalog — the last
 * of which is where the desktop's own size is decided, in the crate beside it.
 *
 * <p>Locked, not preferred. What the user picked is what the screen stays: an
 * orientation the accelerometer may overrule is a setting nobody can rely on, and
 * a session is the one place where a picture that reflows by itself is a picture
 * that moves out from under a finger that was aimed at it. The two fixed values
 * are therefore the plain pair rather than the <em>sensor</em> pair, which is the
 * one that still turns the desktop upside down when the phone is.
 *
 * <p>The activity's manifest entry already declares {@code orientation} among its
 * handled configuration changes, so locking costs no recreated session: the window
 * is resized, the backend is not reconnecting, and the desktop the far end has is
 * whatever the connection asked for.
 */
public final class SessionOrientation {

    public static final String AUTO = "auto";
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
     * What to ask the activity for, from a connection's option map. Absent, empty or
     * unrecognised is auto, which is what every connection written before this row
     * existed means.
     */
    public static int requestedFrom(java.util.Map<String, String> options) {
        return toRequested(options.get(BACKEND_KEY));
    }

    /** A stored value; anything unrecognised, or absent, means auto. */
    public static String parse(String value) {
        final String v = value == null ? "" : value.trim();
        if (PORTRAIT.equalsIgnoreCase(v)) {
            return PORTRAIT;
        }
        if (LANDSCAPE.equalsIgnoreCase(v)) {
            return LANDSCAPE;
        }
        return AUTO;
    }

    /**
     * The argument for {@code Activity.setRequestedOrientation}. Auto gives the
     * platform's own behaviour back, which is what a session with no opinion of its
     * own — or one that has lost the activity it was set on — is supposed to get.
     */
    public static int toRequested(String value) {
        return switch (parse(value)) {
            case PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            case LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            default -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        };
    }
}