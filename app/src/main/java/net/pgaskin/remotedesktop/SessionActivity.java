// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.annotation.SuppressLint;
import android.app.Activity;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.radiobutton.MaterialRadioButton;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.window.OnBackInvokedDispatcher;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import net.pgaskin.remotedesktop.backend.Backend;
import net.pgaskin.remotedesktop.backend.Backends;
import net.pgaskin.remotedesktop.control.input.TapRegions;
import net.pgaskin.remotedesktop.control.input.TouchMode;
import net.pgaskin.remotedesktop.session.SessionView;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The screen for one connection.
 *
 * <p>Usually a saved connection, opened from the home screen by id. It can
 * also be an address from the command line, as {@code scripts/session.sh}
 * does, if the developer setting {@link AppSettings#externalLaunch} allows it:
 *
 * <pre>
 *   adb shell am start -n net.pgaskin.remotedesktop/.SessionActivity \
 *       --es address 10.0.0.1:5901 [--es user NAME] [--es password PASS]
 * </pre>
 *
 * <p>This screen owns the window: the desktop, the session status over it, and
 * the way out. Connection prompts are handled by {@link PromptDialogs}, and the
 * live connection belongs to {@link Session}, which this attaches to rather
 * than owns.
 */
public final class SessionActivity extends Activity
        implements SessionView.Host, ConnectionPanel.Host, PromptDialogs.Host {

    public static final String EXTRA_CONNECTION = "connection"; // else a bare address

    private static final String TAG = "SessionActivity";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppTheme.withAppNightMode(newBase));
    }

    /**
     * The intent that opens a saved connection, used by every caller: the home
     * screen, launcher shortcuts and pinned shortcuts.
     *
     * <p>One factory rather than one per caller, because this intent identifies
     * the window as well as requesting it. A session's window is a document, and
     * whether a launch reuses the open one is decided by
     * {@link Intent#filterEquals}: the component, the action <em>and</em> the
     * data together. Two callers with the same URI and different actions would
     * open the same machine in two windows, each with its own connection.
     *
     * <p>The data URI identifies the document, and the action is set because a
     * shortcut's intent must have one, so the home screen's must match.
     * {@code NEW_DOCUMENT} requests a window per session, together with
     * {@code intoExisting} in the manifest. The screen reads the extra; the URI
     * is for the system and for {@link SessionService}, which reads it from a
     * task that has been swiped away.
     */
    public static Intent intentFor(Context ctx, String connectionId) {
        return new Intent(Intent.ACTION_VIEW,
                Uri.fromParts("connection", connectionId, null), ctx, SessionActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                .putExtra(EXTRA_CONNECTION, connectionId);
    }

    /**
     * The connection id from the extra, or from the document URI when the
     * platform relaunched the task without extras. Internal launches always
     * carry both, so a missing extra must not turn a saved connection into a
     * missing-address error.
     */
    private static String connectionId(Intent intent) {
        final String id = intent.getStringExtra(EXTRA_CONNECTION);
        if (id != null && !id.isEmpty()) {
            return id;
        }
        final Uri data = intent.getData();
        if (data != null && "connection".equals(data.getScheme())) {
            final String part = data.getSchemeSpecificPart();
            if (part != null && !part.isEmpty()) {
                return part;
            }
        }
        return id;
    }

    /**
     * The live connection, which this screen <em>attaches</em> to rather than
     * owns: opening the activity again for the same target picks up the running
     * session.
     */
    private Session session;
    private SessionView view;
    private Connection connection; // non-null for a saved connection, which gets a preview
    private Map<String, String> chosenOptions;

    /** Every open dialog on this screen, and the connection's prompt dialogs. */
    private final Dialogs.Tracker dialogs = new Dialogs.Tracker();
    private PromptDialogs prompts;
    private NativeInputPanel nativeInput;

    /**
     * The input preferences the view's config was built from, so that returning
     * from the settings screen can tell whether they changed. Every return from
     * another activity checks this, and re-applying unchanged settings is not
     * free: it re-clamps the viewport, which can be visible.
     */
    private Map<String, ?> inputPrefs;

    // setDecorFitsSystemWindows is deprecated because apps targeting API 35 or
    // above are always edge to edge. This app still runs on 34, where it has to
    // be requested.
    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setDecorFitsSystemWindows(false);
        // The extension row draws its own background under the navigation bar;
        // the system's default contrast scrim would tint that strip differently
        // from the row above it.
        getWindow().setNavigationBarContrastEnforced(false);
        // Back always belongs to the app: on a live session it returns to the
        // home screen leaving the connection running, and on a message or ended
        // screen it returns to the connection list rather than finishing the
        // document task to the launcher. The flag also covers API 33-35 devices
        // where back still arrives through onBackPressed instead of the
        // dispatcher.
        backHandled = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::backRequested);
        }

        connection = Connections.byId(this, connectionId(getIntent()));
        if (connection == null && refused(getIntent())) {
            finish();
            return;
        }
        final String address = connection != null ? connection.address()
                : getIntent().getStringExtra("address");
        // A connection saved with a backend this build does not have (from an
        // add-on that has been uninstalled, for example) is an expected case, so
        // it gets a message rather than the exception Backends.create throws.
        final String backendId = backendId();
        final boolean haveBackend = Backends.ids().contains(backendId);
        if (address == null || address.isEmpty() || !haveBackend) {
            message(Backends.ids().isEmpty() ? getString(R.string.session_no_backend)
                    : !haveBackend ? getString(R.string.session_no_such_backend,
                            Backends.name(backendId))
                    : getString(R.string.session_no_address));
            return;
        }

        // A backend that is not set up offers its setup instead of connecting,
        // where its own code would otherwise throw. Only when no session is
        // running: a session that started before a plugin lost its library is
        // still usable, and this screen attaches to it.
        final Session running = Sessions.byKey(sessionKey(address));
        if (running != null && !running.isClosed()) {
            start(address, backendId);
            return;
        }
        final Intent asked = getIntent();
        Backends.isSetup(this, backendId, ready -> {
            if (isFinishing() || isDestroyed()) {
                return; // back already left for the connection list
            }
            if (getIntent() != asked) {
                recreate(); // a notification reopened this for another connection
            } else if (ready) {
                start(address, backendId);
            } else {
                setUpFirst(backendId);
            }
        });
    }

    /**
     * Set up the session window: everything from creating the backend to
     * attaching the view.
     *
     * <p>A separate method because it can run after {@code onCreate} has
     * returned (checking whether the backend is set up happens off the main
     * thread), so it also runs the two calls {@link #onStart} would have made.
     */
    private void start(String address, String backendId) {
        try {
            session = openOrAttach(address);
        } catch (Throwable t) {
            // Creating a backend runs plugin code, and a throw here would crash
            // the app. The screen shows the error, and the plugin gets a card on
            // the home screen.
            Plugins.failed(this, backendId, t);
            message(t.getMessage() == null ? String.valueOf(t) : t.getMessage());
            return;
        }
        // Report usage, which the launcher ranks its shortcut menu by. Here
        // rather than at each entry point, so every launch counts exactly once,
        // and only once there is a session: a window showing that the backend
        // is missing is not a use of the connection.
        if (connection != null) {
            Shortcuts.used(this, connection.id());
        }
        // No TaskDescription naming the machine: the launcher ignores it (the
        // recents card shows the app's name whatever the label), and the card's
        // screenshot is what tells two sessions apart.
        inputPrefs = InputSettings.prefs(this).getAll();
        view = new SessionView(this, session.backend(), this,
                InputSettings.config(this, getResources().getDisplayMetrics().density));
        // The connection's own options rather than the backend's: an app option
        // is not part of a backend's schema, so `Options.forConnection` drops
        // it. A session from the command line reads it from the same --es
        // options as every other setting.
        // vento: the same map holds the two settings this window answers to as well,
        // and the screen shape is read here rather than from a key of `AppOptions`
        // because it is the backend's own row — the desktop's shape is decided in
        // the backend, and this is the other half of the same answer.
        final Map<String, String> chosen = connection != null
                ? connection.options() : optionsFromIntent();
        chosenOptions = chosen;
        view.setFollowWindow(AppOptions.followWindow(chosen));
        view.setTouchMode(AppOptions.touchMode(chosen));
        applyOrientation();
        // The setting, or --ez hud true for a session started from the command
        // line.
        view.setHudVisible(hudWanted());
        // --ei tile 512, for testing tile sizes from the command line. There is
        // no setting; other sessions use the default.
        view.setTileSize(AppSettings.externalLaunch(this)
                ? getIntent().getIntExtra("tile", 0) : 0);
        // Before the desktop arrives the window is black in both light and dark
        // themes: the loading animation and its label are drawn over it.
        view.setEmptyColor(0xff000000);
        setContentView(R.layout.activity_session);
        // Below everything in the layout. Added in code because the view takes
        // its host and backend as constructor arguments.
        final FrameLayout root = findViewById(android.R.id.content);
        root.addView(view, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        bindStatusPanel();
        prompts = new PromptDialogs(this, dialogs, this, connection != null);
        session.attach(view, prompts);
        askAboutNotifications();
        if (started) {
            session.backend().focus(true);
            session.onScreen(true);
        }
    }

    /**
     * Ask for the connection's orientation again. Called when the session starts
     * and whenever the system auto-rotate setting changes while it is visible,
     * since a landscape session follows system auto-rotate between the two
     * landscape directions.
     */
    private void applyOrientation() {
        if (chosenOptions == null) {
            return;
        }
        setRequestedOrientation(SessionOrientation.requestedFrom(this, chosenOptions));
    }

    /** Whether back is routed through onBackPressed rather than the dispatcher. */
    private boolean backHandled;

    private final ContentObserver rotationObserver =
            new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    applyOrientation();
                }
            };

    // Legacy path where the platform still calls onBackPressed.
    @Override
    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (backHandled) {
            backRequested();
        } else {
            super.onBackPressed();
        }
    }

    /** The backend this window is waiting for setup of, or null. */
    private String awaitingSetup;

    /**
     * The window for a connection whose backend is not set up: a message, and a
     * button that starts the plugin's setup.
     *
     * <p>Nothing waits for the result. The setup screen is in another process,
     * and this one can be killed meanwhile, so success is detected by this
     * window checking again when it resumes.
     */
    private void setUpFirst(String backendId) {
        awaitingSetup = backendId;
        message(getString(R.string.session_backend_setup, Backends.name(backendId)),
                R.string.plugin_set_up, () -> Plugins.setup(this, backendId));
    }

    /** A window showing only a message. */
    private void message(CharSequence text) {
        message(text, 0, null);
    }

    /** A window showing a message and an optional action button. */
    private void message(CharSequence text, int action, Runnable onAction) {
        setContentView(R.layout.activity_session_message);
        ((TextView) findViewById(R.id.message)).setText(text);
        if (action != 0) {
            final MaterialButton button = findViewById(R.id.action);
            button.setText(action);
            button.setOnClickListener(v -> onAction.run());
            button.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (AppTheme.themeMismatch(this)) {
            recreate();
            return;
        }
        refreshSettings();
        if (awaitingSetup != null) {
            // The window was set up in onCreate, from an answer that may have
            // changed while the plugin's setup screen was open.
            Backends.isSetup(this, awaitingSetup, ready -> {
                if (ready) {
                    recreate();
                }
            });
        }
    }

    /**
     * Apply settings changed on another screen to the running session when
     * this screen returns, rather than at the next connection.
     *
     * <p>The HUD setting is applied every time, since it is a field and a
     * redraw. The input settings are applied only when they changed, since
     * applying them re-clamps the viewport, and moving a session panned into a
     * corner every time the user switches apps is worse than a stale setting.
     *
     * <p>The private-IME flag is the exception: an editor declares it when a
     * keyboard connects, so an IME already open keeps the old value until it
     * restarts.
     */
    private void refreshSettings() {
        if (view == null) {
            return;
        }
        view.setHudVisible(hudWanted());
        // An app preference, not an input one, so it is applied before the
        // input preference comparison below.
        view.applyKeyList();
        final Map<String, ?> stored = InputSettings.prefs(this).getAll();
        if (stored.equals(inputPrefs)) {
            return;
        }
        inputPrefs = stored;
        view.applySettings(InputSettings.config(this,
                getResources().getDisplayMetrics().density));
    }

    /** The HUD setting, or {@code --ez hud true} for one session. */
    private boolean hudWanted() {
        return AppSettings.hud(this) || (AppSettings.externalLaunch(this)
                && getIntent().getBooleanExtra("hud", false));
    }

    /**
     * Whether a launch with an address rather than a saved connection is
     * refused, because {@link AppSettings#externalLaunch} is off. Says so in
     * the log and in a toast, since the window closes without showing anything.
     *
     * <p>Not for a session from such a launch that is still running: the
     * notification reopens it with the same intent, and the setting is about
     * starting connections.
     */
    private boolean refused(Intent intent) {
        final String address = intent.getStringExtra("address");
        if (address == null || AppSettings.externalLaunch(this)) {
            return false;
        }
        final Session live = Sessions.byKey(Sessions.keyForAddress(address));
        if (live != null && !live.isClosed()) {
            return false;
        }
        Log.i(TAG, "not connecting to " + address + " from the launch intent:"
                + " external launches need developer mode and the setting allowing them");
        Toast.makeText(this, R.string.session_external_launch_off, Toast.LENGTH_SHORT).show();
        return true;
    }

    // ---- connecting indicator ---------------------------------------------

    /** The backend's status line, shown in the credentials prompt while connecting. */
    private String statusLineText;
    private View loading;
    private AlertDialog disconnectDialog;
    private String disconnectedText;

    /** Find the connecting indicator. */
    private void bindStatusPanel() {
        loading = findViewById(R.id.loading);
    }

    /**
     * Show the connecting indicator, computed by {@link Session.Status}: only
     * the Material 3 loading animation while connecting, and a native dialog
     * when the session ends.
     */
    @Override
    public void status(Backend.State state, String detail) {
        if (loading == null) {
            return;
        }
        final Session.Status s = Session.Status.of(this, state, detail);
        // Only while connecting: an ended session's message is the reason it
        // ended, and the wait it was in no longer matters.
        if ((s.ended() || !s.working()) && statusLineText != null) {
            statusLineText = null;
            prompts.status(null);
        }
        loading.setVisibility(s.working() ? View.VISIBLE : View.GONE);
        if (s.ended()) {
            if (!declined && (session == null || !session.leaving())) {
                showDisconnectedDialog(s.text());
            }
        } else {
            dismissDisconnectedDialog();
        }
    }

    /** The native dialog for a session that ended on its own. */
    private void showDisconnectedDialog(String text) {
        if (disconnectDialog != null && disconnectDialog.isShowing()
                && text.equals(disconnectedText)) {
            return;
        }
        dismissDisconnectedDialog();
        disconnectedText = text;
        final String title = getString(R.string.session_disconnected);
        final String message = title.equals(text) ? null : text;
        final MaterialAlertDialogBuilder builder = Dialogs.builder(this)
                .setTitle(title)
                .setCancelable(false)
                .setNegativeButton(R.string.panel_close, (d, w) -> leave())
                .setNeutralButton(R.string.panel_log, (d, w) -> showDisconnectedLog())
                .setPositiveButton(R.string.panel_reconnect, (d, w) -> panelReconnect());
        if (message != null) {
            builder.setMessage(message);
        }
        final AlertDialog dialog = builder.show();
        disconnectDialog = dialogs.track(dialog, d -> {
            if (disconnectDialog == dialog) {
                disconnectDialog = null;
            }
        });
    }

    private void dismissDisconnectedDialog() {
        final AlertDialog dialog = disconnectDialog;
        disconnectDialog = null;
        if (dialog != null) {
            dialog.dismiss();
        }
    }

    /** Open the log over the ended session, then bring the dialog back. */
    private void showDisconnectedLog() {
        final String text = disconnectedText;
        final AlertDialog log = SessionLog.show(this);
        dialogs.track(log, d -> {
            if (!isFinishing() && !isDestroyed() && disconnectDialog == null
                    && text != null && session != null
                    && session.state() == Backend.State.CLOSED
                    && !session.leaving() && !declined) {
                showDisconnectedDialog(text);
            }
        });
    }

    @Override
    public void statusLine(String text) {
        statusLineText = text == null || text.isEmpty() ? null : text;
        // The prompt covers the connecting indicator, so it shows the line too.
        if (prompts != null) {
            prompts.status(statusLineText);
        }
    }

    /** The session key, so a second screen for the same target re-attaches. */
    private String sessionKey(String address) {
        return connection != null ? Sessions.keyFor(connection.id())
                : Sessions.keyForAddress(address);
    }

    private Session openOrAttach(String address) {
        final Session live = Sessions.byKey(sessionKey(address));
        if (live != null && !live.isClosed()) {
            return live;
        }
        // A saved connection's options are layered over its backend's; an
        // address from the command line gets the backend's settings plus the
        // options extra. The application context, because the backend outlives
        // this activity.
        final Map<String, String> options = connection != null
                ? Options.forConnection(this, connection) : optionsFromIntent();
        final String intentPassword = getIntent().getStringExtra("password");
        final Backend backend = Backends.create(getApplicationContext(), backendId(), address,
                connection != null ? connection.userName() : getIntent().getStringExtra("user"),
                connection != null ? connection.savedPassword()
                        : (intentPassword == null || intentPassword.isEmpty()
                                ? null : intentPassword),
                options);
        return Session.open(this, sessionKey(address),
                connection != null && !connection.name().isEmpty() ? connection.name() : address,
                address, new Intent(getIntent()), backend, options);
    }

    /**
     * Tapping the notification arrives here when the activity is already open.
     * Only a different connection needs handling: the screen is recreated for
     * the session it is not attached to.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        final Connection c = Connections.byId(this, connectionId(intent));
        if (c == null && refused(intent)) {
            return; // this window keeps its own intent and session
        }
        setIntent(intent);
        final String address = c != null ? c.address() : intent.getStringExtra("address");
        if (session != null && address != null && !session.matches(
                c != null ? Sessions.keyFor(c.id()) : Sessions.keyForAddress(address))) {
            recreate();
        }
    }

    /**
     * The notification belongs to the service that keeps the connection alive,
     * so the permission is requested once. If denied, the service still runs;
     * only seeing or stopping it from the notification shade is lost.
     */
    private void askAboutNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    /**
     * Only focus gains are sent from here ({@link #onStop} sends the loss). They
     * are sent here as well as from {@link #onStart} because of the clipboard:
     * the core responds to a focus gain by requesting the local clipboard, the
     * answer comes from a cache only the main thread fills
     * ({@code SessionClipboard}), and Android lets only a focused window read
     * the clipboard. So the cache is refreshed here, before the backend gets
     * the focus. Repeating it on every focus gain is what picks up a copy made
     * in another app.
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            return;
        }
        final WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) {
            if (AppSettings.immersive(this)) {
                // Sticky immersive: a swipe shows the bars briefly and they hide
                // again on their own, so a gesture at the edge of the desktop
                // does not leave them shown.
                bars.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.systemBars());
            } else {
                // For the setting being turned off during a session: this
                // window hid the bars, so it has to show them again.
                bars.show(WindowInsets.Type.systemBars());
            }
        }
        if (view != null) {
            view.refreshClipboard();
        }
        if (session != null) {
            session.backend().focus(true);
        }
    }

    /** Whether this window is visible, for a session that starts after it is. */
    private boolean started;

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false, rotationObserver);
        applyOrientation();
        // Here rather than in onCreate, so that changing the setting applies to
        // the running session, as the immersive setting does in
        // onWindowFocusChanged.
        if (AppSettings.keepAwake(this)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        // The session is paused while not visible: resumed here, paused in
        // onStop. The backend does the pausing: the RealVNC core stops
        // requesting framebuffer updates, an RFB server sends nothing
        // unrequested, and RDP is told to suppress output. Visibility rather
        // than window focus, because a dialog over the session takes the focus
        // without hiding it.
        // The focus gain is sent here as well as in onWindowFocusChanged for
        // split screen, where this window is visible and interactive while the
        // other app has the focus. Sending it twice costs nothing, since the
        // core compares the flag.
        if (session != null) {
            session.backend().focus(true);
            // The same signal drives the session timeout.
            session.onScreen(true);
        }
        if (panel != null && panel.isShowing()) {
            panel.resume();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        getContentResolver().unregisterContentObserver(rotationObserver);
        if (view != null) {
            view.suspendInput();
        }
        if (session != null) {
            // After suspendInput, which releases each key it holds by id. This
            // releases any key the far end still has down that this side no
            // longer tracks.
            if (AppSettings.releaseKeys(this)) {
                session.backend().releaseAllKeys();
            }
            session.backend().focus(false);
            session.onScreen(false);
        }
        // The panel polls the connection once a second while it is open; stop
        // polling while the screen is not visible.
        if (panel != null) {
            panel.pause();
        }
    }

    /**
     * Save the home card preview: the desktop as it last looked, captured when
     * leaving rather than on a timer, since a preview is a reminder rather than
     * a live view. The backend downscales it, in whole integer steps for
     * RealVNC, whose scaler supports nothing else.
     */
    @Override
    protected void onPause() {
        super.onPause();
        savePreview();
    }

    /**
     * Capture the desktop for the home card, if there is one. Called from two
     * places: {@link #onPause} covers a session that is left running, and the
     * disconnect covers one being ended, which is CLOSED with no framebuffer
     * by the time onPause runs.
     */
    private void savePreview() {
        if (connection != null && session != null && !session.isClosed()
                && session.backend().state() == Backend.State.CONNECTED) {
            Connections.saveThumbnail(this, connection.id(),
                    session.backend().thumbnail(THUMBNAIL_MAX, THUMBNAIL_MAX));
        }
    }

    private static final int THUMBNAIL_MAX = 640; // a tablet card, quick to decode on scroll

    /**
     * The screen closes but the session stays. Only what this activity created
     * is released: the mirror bitmap, and the session's reference to the view.
     */
    @Override
    protected void onDestroy() {
        super.onDestroy();
        // A dialog still open when its activity is destroyed leaks its window.
        if (nativeInput != null) {
            nativeInput.dispose();
            nativeInput = null;
        }
        if (panel != null) {
            panel.dismiss();
            panel = null;
        }
        dialogs.dismissAll();
        if (session != null && view != null) {
            session.detach(view);
        }
        if (view != null) {
            view.release();
        }
        // A session that ended on its own (a refused password, an unreachable
        // address) stays registered so the screen can keep showing why it
        // stopped. Once the screen is finishing, the next screen for the same
        // target would re-attach and show "Disconnected" instead of connecting.
        // This is not a rule in Session.matches because of rotation: a
        // recreated activity needs the ended session, so a failure survives a
        // rotation rather than silently reconnecting.
        if (isFinishing() && session != null && session.state() == Backend.State.CLOSED) {
            session.close();
            session = null;
        }
    }


    // ---- SessionView.Host ---------------------------------------------------

    @Override
    public void touchModeChanged(TouchMode mode) {
        updateConnectionOption(AppOptions.TOUCH_MODE, mode.value());
    }

    private void updateConnectionOption(String key, String value) {
        if (connection == null) {
            return;
        }
        final Map<String, String> opts = new LinkedHashMap<>(connection.options());
        if (value.equals(opts.get(key))) {
            return;
        }
        opts.put(key, value);
        connection = connection.withOptions(opts);
        Connections.save(this, connection);
    }

    /**
     * The system back gesture and the back button: return to the home screen
     * while leaving a live session running. Disconnecting is explicit now (the
     * toolbar, the connection panel or the home card's disconnect button), so a
     * back gesture cannot end a connection by accident. A message or an ended
     * session closes its window as before.
     */
    private void backRequested() {
        if (nativeInput != null && nativeInput.isShowing()) {
            nativeInput.dismiss();
            return;
        }
        if (leaving != null && leaving.isShowing()) {
            return;
        }
        if (session == null || session.isClosed()
                || session.backend().state() == Backend.State.CLOSED) {
            leave();
            return;
        }
        returnHome();
    }

    /** Disconnect and return to the connection list without asking. */
    private void disconnectNow() {
        savePreview();
        session.disconnect();
        leave();
    }

    /**
     * The tap region and the connection panel's disconnect button, which ask
     * through the confirmation dialog however many times they are used: back
     * is easy to repeat, and stacked copies of the dialog would each need
     * answering.
     */
    @Override
    public void disconnectRequested() {
        if (leaving != null && leaving.isShowing()) {
            return;
        }
        // Nothing to disconnect: the connection has ended or never started, so
        // there is nothing to confirm.
        if (session == null || session.isClosed()
                || session.backend().state() == Backend.State.CLOSED) {
            leave();
            return;
        }
        // While connecting there is no desktop yet to protect with a dialog.
        final Backend.State state = session.backend().state();
        if (state == Backend.State.IDLE || state == Backend.State.CONNECTING) {
            disconnectNow();
            return;
        }
        if (!AppSettings.confirmDisconnect(this)) {
            savePreview();
            session.disconnect();
            leave();
            return;
        }
        leaving = dialogs.track(Dialogs.builder(this)
                .setMessage(getString(R.string.session_disconnect_confirm))
                .setNegativeButton(android.R.string.cancel, null)
                // Opens the connection list in its own task, leaving this window
                // and its session running. A card whose session is running
                // returns to its window, so this opens a second connection
                // rather than leaving this one.
                .setNeutralButton(R.string.session_new_window, (d, w) -> returnHome())
                .setPositiveButton(R.string.session_disconnect, (d, w) -> {
                    // Before the disconnect: onPause normally takes the
                    // preview, but by the time it runs this session is CLOSED
                    // and its framebuffer is gone.
                    savePreview();
                    session.disconnect();
                    leave();
                })
                .show());
    }

    /**
     * Close this window and show the connection list.
     *
     * <p>A session is its own document task ({@code documentLaunchMode}), so
     * finishing it returns to wherever that task was opened from: the launcher,
     * if the session was opened from a notification or the home screen's task
     * has since closed. Leaving a desktop should stay in this app, and the list
     * also leads to the other sessions, since a card whose session is running
     * returns to its window.
     */
    private void leave() {
        // CLEAR_TOP with SINGLE_TOP rather than a plain start: the home screen
        // is usually already the root of its own task, and this brings that task
        // forward instead of creating a second copy.
        startActivity(new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    /**
     * Show the connection list while leaving this window and its session
     * running. The activity is deliberately not finished: finishing a document
     * task removes it from recents, and {@link SessionService#onTaskRemoved}
     * would then disconnect the session. Keeping the window lets its card and
     * notification return to it, and swiping the window from recents remains
     * the way to dismiss a session window.
     */
    private void returnHome() {
        startActivity(new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private AlertDialog leaving;

    /**
     * Show the connection panel: the session's information and the options
     * that can be changed while connected, in one sheet over the live desktop
     * ({@link ConnectionPanel}).
     */
    @Override
    public void informationRequested() {
        if (panel != null && panel.isShowing()) {
            return;
        }
        panel = ConnectionPanel.show(this, session, backendId(), this);
    }

    private ConnectionPanel panel;

    /**
     * The sound switch is on the panel, and the session reports when it is
     * offered, withdrawn or toggled (including by the far end, as when a
     * channel fails to open), so an open panel updates at once rather than at
     * its next poll a second later.
     */
    @Override
    public void soundChanged() {
        if (panel != null && panel.isShowing()) {
            panel.refreshSound();
        }
    }

    /**
     * The backend for this session: the connection's, the one named on the
     * command line, or the first this build has. The extra makes it easy to
     * test the same server with two backends from the command line.
     */
    private String backendId() {
        if (connection != null && !connection.backendId().isEmpty()) {
            return connection.backendId();
        }
        final String named = getIntent().getStringExtra("backend");
        if (named != null && Backends.ids().contains(named)) {
            return named;
        }
        // A build with no backends is possible, and this is called before that
        // case has been reported.
        return Backends.ids().isEmpty() ? "" : Backends.ids().get(0);
    }

    /**
     * Backend options from the command line, {@code Key=value,Key=value}, for
     * the same reason as the backend extra: testing a list of encodings through
     * the editor would mean tapping through each one. Saved connections use
     * their own options.
     *
     * <p>Layered over the backend's settings, so every option resolves the same
     * way as for a saved connection, with the command line taking the place of
     * the connection's own options.
     */
    private Map<String, String> optionsFromIntent() {
        final Map<String, String> out = Options.forBackend(this, backendId());
        final String spec = getIntent().getStringExtra("options");
        if (spec == null || spec.isEmpty()) {
            return out;
        }
        for (String pair : spec.split(",")) {
            final int eq = pair.indexOf('=');
            if (eq > 0) {
                out.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        return out;
    }

    // ---- ConnectionPanel.Host -----------------------------------------------

    /** A live option changed on the panel; the screen shows one of them. */
    @Override
    public void panelOptionChanged() {
        if (view != null) {
            view.optionsChanged();
        }
    }

    /**
     * Reconnect. The session has ended and its backend is freed, so the screen
     * is recreated from the same intent, and {@link #openOrAttach} finds no live
     * session and opens a new one. The old one is closed first because a
     * session that ended on its own stays registered until it is closed.
     */
    @Override
    public void panelReconnect() {
        dismissDisconnectedDialog();
        if (session != null) {
            if (view != null) {
                session.detach(view);
            }
            session.close();
            session = null;
        }
        recreate();
    }

    /** The panel's disconnect button, which goes through the same dialog. */
    @Override
    public void panelDisconnect() {
        disconnectRequested();
    }

    // ---- PromptDialogs.Host -------------------------------------------------

    private String pendingUser;
    private String pendingPassword;

    @Override
    public void rememberCredentials(String userName, String password) {
        pendingUser = userName;
        pendingPassword = password;
    }

    /** @see PromptDialogs.Host#promptDeclined() */
    private boolean declined;

    @Override
    public void promptDeclined() {
        declined = true;
    }

    @Override
    public void disconnected() {
        if (nativeInput != null && nativeInput.isShowing()) {
            nativeInput.dismiss();
        }
        // Declined at a prompt, or disconnected by the user from the region,
        // the back gesture, or the notification's button.
        if (declined || (session != null && session.leaving())) {
            leave();
        }
    }

    // ---- native input -------------------------------------------------------

    @Override
    public void nativeInputRequested() {
        if (nativeInput != null && nativeInput.isShowing()) {
            return;
        }
        nativeInput = NativeInputPanel.show(this, new NativeInputPanel.Host() {
            @Override
            public void nativeInputConfirmed(String text) {
                onNativeInputConfirmed(text);
            }

            @Override
            public void nativeInputDismissed() {
                nativeInput = null;
                if (view != null && !isFinishing() && !isDestroyed()) {
                    view.restoreInputFocus();
                }
            }
        }, session == null ? null : session.key());
    }

    private void onNativeInputConfirmed(String text) {
        if (view == null) {
            return;
        }
        if (!view.nativeInput(text)) {
            Toast.makeText(this, R.string.native_input_clipboard_failed, Toast.LENGTH_SHORT).show();
        }
    }

    // ---- the paste key -----------------------------------------------------

    @Override
    public void confirmPaste(int characters, String heldModifiers, Runnable proceed) {
        final StringBuilder msg = new StringBuilder();
        if (!heldModifiers.isEmpty()) {
            msg.append(getString(R.string.paste_modifiers, heldModifiers)).append("\n\n");
        }
        msg.append(getResources().getQuantityString(R.plurals.paste_confirm,
                characters, characters));
        dialogs.track(Dialogs.builder(this)
                .setTitle(R.string.paste_title)
                .setMessage(msg.toString())
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.paste_confirm_yes, (d, w) -> proceed.run())
                .show());
    }

    @Override
    public void nothingToPaste() {
        Toast.makeText(this, R.string.paste_empty, Toast.LENGTH_SHORT).show();
    }

    /**
     * vento: something the session's touch channel had to say: it was never
     * offered, it closed, the far end paused it, or its table is full.
     *
     * <p>A toast rather than the status panel, because the panel is a thing the user
     * has to be looking at, and this arrives while their hands are on the desktop
     * trying to use a finger that did not go anywhere. Nothing is offered alongside
     * it: the strict path has no substitute to switch to, which is the point of it,
     * so a server that takes no touch is reported rather than worked around.
     */
    @Override
    public void touchProblem(String text) {
        if (session == null || session.state() == Backend.State.CLOSED
                || session.leaving()) {
            return;
        }
        Log.i(TAG, text);
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    /**
     * Save credentials entered at a prompt with "remember" ticked, only once the
     * far end has accepted them. An empty password is saved like any other.
     */
    @Override
    public void connected() {
        if (connection == null || pendingPassword == null) {
            return;
        }
        connection = connection.withCredentials(
                pendingUser != null && !pendingUser.isEmpty() ? pendingUser
                        : connection.userName(),
                pendingPassword);
        Connections.save(this, connection);
        pendingUser = null;
        pendingPassword = null;
    }
}
