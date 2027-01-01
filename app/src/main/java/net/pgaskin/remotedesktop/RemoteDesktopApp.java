// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.color.DynamicColors;

import net.pgaskin.remotedesktop.backend.Backends;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Applies Material You: every activity gets the system palette.
 *
 * <p>minSdk 31 is the API 31 minimum for
 * {@code android.R.color.system_accent1_*}, so there is no fallback path. The
 * session screen does not use the palette: it draws over a remote desktop,
 * where the phone's accent colour does not belong.
 */
public final class RemoteDesktopApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        AppSettings.clearLegacyJoystickPositions(this);
        AppSettings.migrateDisplayDefaults(this);
        Connections.migrateDisplayOptions(this);
        final String theme = AppSettings.theme(this);
        AppCompatDelegate.setDefaultNightMode(switch (theme) {
            case "light" -> AppCompatDelegate.MODE_NIGHT_NO;
            case "dark" -> AppCompatDelegate.MODE_NIGHT_YES;
            default -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        });
        registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            private final Map<Activity, Boolean> dynamicApplied = new WeakHashMap<>();

            @Override
            public void onActivityPreCreated(Activity activity, Bundle savedInstanceState) {
                final boolean dynamic = AppSettings.dynamicColor(RemoteDesktopApp.this);
                if (dynamic) {
                    DynamicColors.applyToActivityIfAvailable(activity);
                }
                AppTheme.applyAmoled(activity);
                dynamicApplied.put(activity, dynamic);
            }

            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
            }

            @Override
            public void onActivityStarted(Activity activity) {
            }

            @Override
            public void onActivityResumed(Activity activity) {
                final Boolean applied = dynamicApplied.get(activity);
                if (applied != null
                        && applied != AppSettings.dynamicColor(RemoteDesktopApp.this)
                        && !activity.isFinishing()) {
                    activity.recreate();
                }
            }

            @Override
            public void onActivityPaused(Activity activity) {
            }

            @Override
            public void onActivityStopped(Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
            }
        });

        // Before anything queries the available backends, and here rather than
        // in an activity because the service is an entry point too.
        Backends.discover(this);

        // The launcher's copy of the connection list, which is otherwise only
        // rewritten when the list is. It can also go stale while this app is
        // not running: a restored backup, or an upgrade from a version that
        // published none. Off the main thread, and cheap enough to do on every
        // start rather than tracking whether it is needed.
        Shortcuts.publish(this);
    }
}
