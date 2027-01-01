// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;
import android.content.res.Configuration;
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

    /** Whether the resources are in night mode. */
    static boolean isNight(Context ctx) {
        return (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * Wraps a base context with the app's explicit light or dark theme. A plain
     * activity such as the session does not get AppCompat's night mode, while
     * dialogs created from it do; without this, opening a dialog could switch
     * the activity's resources to the app's night mode while its theme still
     * held the opposite palette, leaving dark text on dark surfaces.
     */
    static Context withAppNightMode(Context base) {
        final String theme = AppSettings.theme(base);
        if ("system".equals(theme)) {
            return base;
        }
        final int want = "dark".equals(theme)
                ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        final Configuration config = new Configuration(base.getResources().getConfiguration());
        if ((config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == want) {
            return base;
        }
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | want;
        return base.createConfigurationContext(config);
    }

    /** Whether this context's night mode disagrees with the app theme setting. */
    static boolean themeMismatch(Context ctx) {
        final String theme = AppSettings.theme(ctx);
        final boolean wantDark = switch (theme) {
            case "dark" -> true;
            case "light" -> false;
            default -> (ctx.getApplicationContext().getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        };
        return isNight(ctx) != wantDark;
    }

    /**
     * Applies the AMOLED pure-black surface roles after any dynamic color
     * overlay, so dark mode keeps its black background, cards and dialogs while
     * dynamic color still tints the accents.
     */
    static void applyAmoled(Context ctx) {
        ctx.getTheme().applyStyle(R.style.ThemeOverlay_RemoteDesktop_Amoled, true);
    }

    /** A context whose theme has the AMOLED surface roles in night mode. */
    static Context amoled(Context ctx) {
        return isNight(ctx)
                ? new ContextThemeWrapper(ctx, R.style.ThemeOverlay_RemoteDesktop_Amoled)
                : ctx;
    }

    /** The context with dynamic colors applied when the setting is on. */
    static Context dynamic(Context ctx) {
        final Context themed = AppSettings.dynamicColor(ctx)
                ? DynamicColors.wrapContextIfAvailable(ctx) : ctx;
        return amoled(themed);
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
