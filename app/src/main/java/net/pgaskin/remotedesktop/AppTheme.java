// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;
import android.view.ContextThemeWrapper;

import com.google.android.material.color.DynamicColors;

/**
 * Theme helpers for contexts that do not inherit the activity's palette on
 * their own, such as full-screen dialogs and bottom sheets.
 *
 * <p>When dynamic color is off, the theme's complete coral fallback palette
 * applies. When it is on, the overlay is applied after any dialog theme so a
 * dialog's explicit style cannot replace the generated colors with the
 * fallback ones.
 */
final class AppTheme {

    private AppTheme() {
    }

    /** The context with dynamic colors applied when the setting is on. */
    static Context dynamic(Context ctx) {
        return AppSettings.dynamicColor(ctx) ? DynamicColors.wrapContextIfAvailable(ctx) : ctx;
    }

    /**
     * A dialog context whose theme is {@code themeResId} and then, if enabled,
     * the dynamic color overlay on top. Pass 0 as the dialog's theme resource
     * after this so the dialog keeps the wrapped theme.
     */
    static Context dialog(Context base, int themeResId) {
        return dynamic(new ContextThemeWrapper(base, themeResId));
    }
}
