// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

/**
 * The battery optimization exemption that keeps a background session alive.
 *
 * <p>Android may freeze or kill an optimized app in the background, which
 * drops the connection even though the session has a foreground service. The
 * system exemption is the supported way to avoid that. Asking once on first
 * launch and offering a row in settings covers both the first install and a
 * user who declined then, without nagging on every start.
 */
final class BatteryOptimization {

    private static final String TAG = "BatteryOptimization";
    private static final String FILE = "app_state";
    private static final String KEY_ASKED = "batteryOptimizationAsked";

    private BatteryOptimization() {
    }

    static boolean isIgnoring(Context ctx) {
        final PowerManager pm = ctx.getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
    }

    /**
     * True once per install, on the first launch, when the exemption is not
     * already granted. The flag is marked before the dialog opens so a
     * declined or cancelled request is not repeated on the next launch.
     */
    static boolean claimFirstLaunchPrompt(Context ctx) {
        final SharedPreferences p = ctx.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
        if (p.getBoolean(KEY_ASKED, false)) {
            return false;
        }
        p.edit().putBoolean(KEY_ASKED, true).apply();
        return !isIgnoring(ctx);
    }

    /** Opens the system dialog, falling back to the battery optimization list. */
    static void request(Activity activity) {
        try {
            activity.startActivity(new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + activity.getPackageName())));
        } catch (ActivityNotFoundException e) {
            openSettings(activity);
        }
    }

    static void openSettings(Activity activity) {
        try {
            activity.startActivity(
                    new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "no battery optimization settings", e);
        }
    }
}
