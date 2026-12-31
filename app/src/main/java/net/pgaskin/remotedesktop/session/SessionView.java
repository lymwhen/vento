// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop.session;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.RoundedCorner;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import net.pgaskin.remotedesktop.AppSettings;
import net.pgaskin.remotedesktop.InputSettings;
import net.pgaskin.remotedesktop.backend.Backend;
import net.pgaskin.remotedesktop.backend.Monitor;
import net.pgaskin.remotedesktop.control.CursorController;
import net.pgaskin.remotedesktop.control.Viewport;
import net.pgaskin.remotedesktop.control.input.AndroidScheduler;
import net.pgaskin.remotedesktop.control.input.Config;
import net.pgaskin.remotedesktop.control.input.ExtensionKeyboard;
import net.pgaskin.remotedesktop.control.input.GestureRecognizer;
import net.pgaskin.remotedesktop.control.input.Joystick;
import net.pgaskin.remotedesktop.control.input.KeySink;
import net.pgaskin.remotedesktop.control.input.Keysym;
import net.pgaskin.remotedesktop.control.input.PhysicalKeyboard;
import net.pgaskin.remotedesktop.control.input.PhysicalMouse;
import net.pgaskin.remotedesktop.control.input.StrictTouch;
import net.pgaskin.remotedesktop.control.input.TapRegions;
import net.pgaskin.remotedesktop.control.input.Toolbar;
import net.pgaskin.remotedesktop.control.input.TouchMode;
import net.pgaskin.remotedesktop.control.input.TouchModes;
import net.pgaskin.remotedesktop.control.input.TouchRouter;
import net.pgaskin.remotedesktop.control.input.ZoomSink;
import net.pgaskin.remotedesktop.control.ui.Chrome;
import net.pgaskin.remotedesktop.control.ui.TextInput;
import net.pgaskin.remotedesktop.control.ui.TextInputV33;
import net.pgaskin.remotedesktop.control.ui.TextInputV34;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * The input stack with a real desktop at the far end:
 *
 * <pre>
 *   MotionEvent → TouchRouter → TouchModes → StrictTouch → Backend (RDPEI)
 * </pre>
 *
 * <p>The framebuffer is mirrored into a grid of tiles ({@link Mirror}), of
 * which only changed tiles are re-read and only visible ones are read at all,
 * and drawn through the viewport transform. It is a grid rather than one
 * desktop-sized bitmap because of a measurement: hwui re-uploads a whole bitmap
 * whenever any of it changes, which made the cost of every frame depend on the
 * desktop size.
 */
// No (Context, AttributeSet) constructor: the view takes its host and backend,
// which an XML attribute cannot provide.
@SuppressLint("ViewConstructor")
public final class SessionView extends View implements ZoomSink, CursorController.Listener,
        CursorController.PointerSink, Backend.Listener, KeySink,
        ExtensionKeyboard.Listener, Toolbar.Listener,
        PhysicalMouse.Listener, PhysicalKeyboard.Listener {

    public interface Host {
        /** A tap in the {@code disconnect} region. */
        void disconnectRequested();

        /** A tap in the {@code information} region. */
        void informationRequested();

        /**
         * The connection is established. The activity needs this for itself:
         * credentials entered at a prompt are only known to be correct now,
         * and can be saved.
         */
        void connected();

        /** The connection ended, for any reason. Terminal. */
        void disconnected();

        /**
         * The paste key was pressed and needs confirmation. Run
         * {@code proceed} if confirmed; {@link PasteTyper} decides when to
         * ask.
         *
         * @param heldModifiers the locked ones, "Ctrl + Shift", or empty
         */
        void confirmPaste(int characters, String heldModifiers, Runnable proceed);

        /** The paste key was pressed with an empty clipboard. */
        void nothingToPaste();

        /** The native input key was pressed; the screen shows its text panel. */
        default void nativeInputRequested() {
        }

        /**
         * The backend's state and detail, as reported: how a session's status
         * is shown is decided by the app, not this view.
         *
         * <p>Reported rather than drawn here because the user may need to
         * <em>act</em> on it (read a failure, reconnect, open the log), which
         * needs real buttons with real touch targets that a canvas lacks.
         */
        void status(Backend.State state, String detail);

        /**
         * What the connection is waiting for while it connects, a line under
         * the status, or null for none: {@link Backend.Listener#status}.
         */
        void statusLine(String text);

        /**
         * vento: something about the session's touch channel the user has to be
         * told: it was never offered, it closed, the far end paused it, or its
         * table is full. One line, in the app's words, because how a session's
         * status is shown is the activity's rather than this view's — and because
         * a screen drawn on a canvas has no buttons to explain themselves with.
         */
        default void touchProblem(String text) {
        }

        /** The effective touch mode changed; persist it for this connection. */
        default void touchModeChanged(TouchMode mode) {
        }

        /**
         * The session's sound switch changed: offered, withdrawn, toggled, or
         * its sound started or stopped. The switch is on the connection panel,
         * which belongs to the activity and may be open at the time; this view
         * only shows it in the HUD line, which is redrawn every frame anyway.
         */
        void soundChanged();
    }

    /**
     * How often the session is polled for the two things it cannot announce:
     * its monitor layout, and (if this connection follows the window size)
     * whether it accepts a resize.
     */
    private static final long SESSION_POLL_MS = 1000;

    /** How long a newline-bearing paste waits for the remote clipboard offer to be accepted. */
    private static final long CLIPBOARD_PASTE_TIMEOUT_MS = 800;

    /** A short settle after the remote accepts the offer, before the paste shortcut. */
    private static final long CLIPBOARD_ACK_SETTLE_MS = 60;

    /**
     * Logs pointer moves and cursor shape changes with timestamps, which give
     * the round trip between them: how late a cursor change arrives, and so how
     * far past a boundary the pointer already is when the far end reports it.
     * Silent unless {@code setprop log.tag.HoverLag VERBOSE}. The hover assist
     * threshold was set from these measurements.
     */
    private static final String LAG_TAG = "HoverLag";

    private final AndroidScheduler scheduler = new AndroidScheduler();
    private final Config cfg;
    private final Viewport viewport;
    private final CursorController cursor;
    private final TouchRouter router;

    /** vento: the strict RDPEI path: the mode, its desktop, and its report. */
    private final TouchChannel touch;
    private final GestureRecognizer gestures;
    private final Joystick joystick;
    private final TouchModes modes;
    private final ExtensionKeyboard keyboard;
    private TextInput textInput;
    private final Toolbar toolbar;

    private final PhysicalMouse mouse;
    private final PhysicalKeyboard keys;
    private final Chrome chrome;
    private final Backend backend;
    private final SessionClipboard clipboard;
    private final Host host;

    // Helpers for the parts of this screen that are not input routing, backend
    // event forwarding or drawing. The fourth, the HUD, is below with its
    // visibility flag.
    private final SoftInput softInput;
    private final PasteTyper paste;
    private final WindowFollower follower;
    /** Text waiting for the remote clipboard acknowledgement before Ctrl+V. */
    private String pendingClipboardPaste;
    private final Runnable clipboardPasteTimeout;
    private final Runnable clipboardPasteSend;

    private final boolean subtleHaptics;      // whether the vibrator supports tick primitives

    /**
     * How much of each edge of this window (left, top, right, bottom) is covered
     * by the system bars, the display cutout and the rounded corners. The pan
     * margin is measured from this.
     *
     * <p>Not an inset: the desktop is still drawn there, edge to edge. It is how
     * far in from each edge the picture is unobstructed and clickable, and is
     * only used when the pan margin setting is on.
     *
     * <p>Starts at -1 ("not measured") rather than 0, so that a window whose
     * edges really are all 0 still differs from it, and the first insets are
     * applied.
     */
    private int[] windowEdges = {-1, -1, -1, -1};
    /** The toolbar's box, handed back to the system: see {@link #applyGestureExclusion}. */
    private final android.graphics.Rect exclusion = new android.graphics.Rect();
    private final android.graphics.Rect second = new android.graphics.Rect();
    private final List<android.graphics.Rect> exclusions = new ArrayList<>(2);

    // Volatile because damaged() is called on the protocol thread; the mirror
    // is only replaced on the main thread, which is also where onDraw runs.
    private volatile Mirror mirror;
    private int tileSize; // 0 is Mirror.DEFAULT_TILE

    private Bitmap cursorShape;
    private int cursorHotX, cursorHotY;

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint cursorPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);

    private float baseScale = 1.0f;
    private float zoomAnchorX, zoomAnchorY;
    private boolean placed;
    // Whether the far end has reported its size. Not the same as
    // viewport.desktopWidth() == 0, which is never true: Viewport starts at 1×1
    // so that nothing divides by zero, and placing against that opened every
    // session at maxScale on the desktop's top-left corner.
    private boolean desktopKnown;
    private Backend.State backendState = Backend.State.IDLE;

    /**
     * The far end's monitor layout as of the last poll. Polled rather than
     * announced, as {@link Backend.Facts} explains; kept so the zoom ladder is
     * not rebuilt every second for an unchanged layout.
     */
    private List<Monitor> monitors = List.of();

    // The HUD, off unless enabled in the settings or, for one session, by an
    // intent extra (SessionActivity).
    private final SessionHud hud;
    private boolean hudVisible;

    /**
     * The background before the desktop arrives. Once it has, the letterbox
     * around it is black, but an empty window while connecting is an app screen
     * rather than the edges of the remote picture. Black unless the app sets
     * another color.
     */
    private int emptyColor = 0xff000000;
    private String lastRegion = "-";

    /**
     * @param cfg the input stack's settings, which the app builds from its
     *            preferences ({@link InputSettings})
     */
    public SessionView(Context ctx, Backend backend, Host host, Config cfg) {
        super(ctx);
        this.backend = backend;
        this.host = host;
        this.cfg = cfg;
        viewport = new Viewport(cfg.density);
        cursor = new CursorController(cfg, viewport, this, scheduler);
        cursor.setListener(this);
        gestures = new GestureRecognizer(cfg, cursor, this, scheduler);
        // vento: the strict touch mode, aimed through the same viewport the picture
        // is drawn with and sending to the session's touch channel and nowhere else.
        touch = new TouchChannel(getContext(), viewport, backend, new TouchChannel.Host() {
            @Override
            public void repaint() {
                invalidate();
            }

            @Override
            public boolean bandClaims(float screenX, float screenY) {
                return false;
            }

            @Override
            public void bandActivate(float screenX, float screenY) {
            }

            @Override
            public void touchNotice(String text) {
                host.touchProblem(text);
            }

            @Override
            public void externalTouch() {
                resetTextInput();
            }
        });
        modes = new TouchModes(gestures, touch.mode());
        modes.setListener(mode -> host.touchModeChanged(mode));
        joystick = new Joystick(cfg,
                (dx, dy) -> {
                    viewport.panBy(dx, dy);
                    invalidate();
                },
                scheduler, SystemClock::uptimeMillis);
        joystick.setMode(InputSettings.panMode(ctx));
        joystick.setVisibility(InputSettings.joystickVisibility(ctx));
        router = new TouchRouter(modes);
        keyboard = new ExtensionKeyboard(cfg, this, scheduler, keyList(ctx));
        keyboard.setFixedKeys(ExtensionKeyboard.virtualFixedKeys());
        router.addClaim(keyboard);
        // The helpers the callbacks below delegate to, built before the keyboard
        // listener is set: measuring the row counts as a change to it, and Chrome
        // measures it when attached, so a change notification arrives during this
        // constructor.
        softInput = new SoftInput(this, keyboard, new SoftInput.Listener() {
            @Override
            public void chromeChanged() {
                syncToolbarState();
                applyInsets();
            }

            @Override
            public void imeHidden() {
                resetTextInput();
            }
        });
        paste = new PasteTyper(this, scheduler, host::confirmPaste, host::nothingToPaste);
        clipboardPasteSend = () -> {
            final String text = pendingClipboardPaste;
            pendingClipboardPaste = null;
            if (text != null) {
                sendClipboardShortcut(Keysym.fromKeyChar('v'));
            }
        };
        clipboardPasteTimeout = () -> {
            final String text = pendingClipboardPaste;
            pendingClipboardPaste = null;
            scheduler.removeCallbacks(clipboardPasteSend);
            if (text != null) {
                paste.paste(text, PasteTyper.lockedModifiers(keyboard));
            }
        };
        follower = new WindowFollower(backend);
        keyboard.setListener(this);
        toolbar = new Toolbar(cfg);
        toolbar.setItems(Toolbar.session());
        toolbar.setCollapsed(true);
        toolbar.setEdge(AppSettings.toolbarEdge(ctx));
        toolbar.setPosition(AppSettings.toolbarPosition(ctx));
        router.addClaim(toolbar);
        joystick.setListener(new Joystick.Listener() {
            @Override
            public void joystickChanged() {
                if (joystick.panning()) {
                    gestures.stopEdgePan();
                }
                syncToolbarState();
                applyGestureExclusion();
                invalidate();
            }
        });
        router.addClaim(joystick);

        // vento: last of the claims, and self-limiting: it only takes a finger
        // while its own mode is the one in force, and only one that landed on a
        // band. See StrictTouch#claimTouch for why a band is claimed rather than
        // dropped, and StrictTouch#setActive for why the mode has to say so.
        router.addClaim(touch.mode());
        // Its own button source: a mouse holding LEFT while a finger taps the
        // touchpad must not have its button released by the tap's 250 ms click
        // window.
        mouse = new PhysicalMouse(cfg, cursor.newButtonSource());
        mouse.setListener(this);
        keys = new PhysicalKeyboard(this);
        keys.setListener(this);
        chrome = new Chrome(cfg);
        chrome.attach(keyboard);
        // Only now: a change notification asks the chrome for a ripple, and the
        // chrome is created just above.
        toolbar.setListener(this);
        toolbar.setVisible(true);
        syncToolbarState();
        clipboard = new SessionClipboard(ctx, backend::clipboardToRemote);
        hud = new SessionHud(cfg, backend, clipboard, cursor, viewport,
                keyboard, mouse, keys);
        // vento: the channel's state on the debug line, from the same place the
        // screen reads it, so what a user sees and what the mode sends cannot differ.
        hud.setTouch(touch::state, touch::notice);
        subtleHaptics = canTick(ctx);
        setFocusable(true);
        setFocusableInTouchMode(true);
    }

    public Config config() {
        return cfg;
    }

    /**
     * vento: which touch mode this connection wants, from its own option. ToRDP
     * currently ships only the strict RDPEI channel; the setter is kept so future
     * modes can be selected per connection.
     */
    public void setTouchMode(TouchMode mode) {
        modes.setMode(mode);
        if (mode == TouchMode.TOUCH) {
            touch.prime();
        }
        syncToolbarState();
        invalidate();
    }

    /** The mode in force, which is not always the one that was asked for. */
    public TouchMode touchMode() {
        return modes.mode();
    }

    /**
     * Apply the current input settings. They are edited on another screen, and
     * a session still connected would otherwise keep the ones it opened with
     * until it reconnected.
     *
     * <p>Copied into the live config rather than replacing it, because every
     * part of the input stack holds <em>this</em> object and reads its fields
     * as needed, so copying the values does nearly all of the work. The rest
     * does not follow from reading a field later: pointer capture is a request
     * to the system rather than a value, and the insets are computed from
     * several settings and cached in the viewport. Both are redone
     * unconditionally rather than based on which settings changed, since such a
     * mapping would be easy to forget to update and nothing would fail.
     *
     * <p>Called between gestures: the settings screen is another activity, so
     * {@code onStop} has already released every touch, key and button this
     * session was holding.
     */
    public void applySettings(Config now) {
        cfg.copyFrom(now);
        joystick.setMode(InputSettings.panMode(getContext()));
        joystick.setVisibility(InputSettings.joystickVisibility(getContext()));
        syncPointerCapture();
        applyInsets();
        syncToolbarState();
    }

    /**
     * The extension row's keys, from the preferences: the single scrolling line
     * or the two-line grouping, either optionally without the two Mac-only
     * modifiers.
     *
     * <p>The filter is here rather than in {@code control}, which knows nothing
     * about platforms: the labels are that package's, but what they mean on the
     * far end is the app's concern.
     */
    private static List<ExtensionKeyboard.Key> keyList(Context ctx) {
        final List<ExtensionKeyboard.Key> keys = new ArrayList<>(ExtensionKeyboard.virtualKeys());
        keys.addAll(ExtensionKeyboard.virtualClipboardKeys(AppSettings.clipboardOut(ctx)));
        return keys;
    }

    /**
     * Apply the key list from the current preferences. Separate from
     * {@link #applySettings}, which covers the input stack's own preferences.
     *
     * <p>Only when it differs: replacing the keys releases every modifier held
     * at the far end, so doing it after merely opening and closing the settings
     * would drop a chord the user had armed.
     */
    public void applyKeyList() {
        final List<ExtensionKeyboard.Key> want = keyList(getContext());
        final List<ExtensionKeyboard.Key> fixed = ExtensionKeyboard.virtualFixedKeys();
        boolean changed = false;
        if (!want.equals(keyboard.allKeys())) {
            keyboard.setKeys(want);
            changed = true;
        }
        if (!fixed.equals(keyboard.fixedKeys())) {
            keyboard.setFixedKeys(fixed);
            changed = true;
        }
        if (changed) {
            applyInsets();
            invalidate();
        }
    }

    public void setHudVisible(boolean show) {
        hudVisible = show;
        invalidate();
    }

    /** @see #emptyColor */
    public void setEmptyColor(int argb) {
        emptyColor = argb;
        invalidate();
    }

    /**
     * Override {@link Mirror#DEFAULT_TILE} for this session, so tile sizes can
     * be tested from the command line without rebuilding.
     */
    public void setTileSize(int px) {
        tileSize = px;
    }

    // ---- Backend.Listener --------------------------------------------------

    @Override
    public void state(Backend.State state, String detail) {
        if (state == Backend.State.CONNECTED && backendState != Backend.State.CONNECTED) {
            host.connected();
            // vento: and ask where the touch channel stands. Its reports come as it
            // opens and closes, and a view that attaches to a session already
            // running — or one that has reconnected — would otherwise take fingers
            // against a state it never heard the end of.
            touch.prime();
        }
        final boolean wasClosed = backendState == Backend.State.CLOSED;
        backendState = state;
        if (state == Backend.State.CLOSED && !wasClosed) {
            touch.sessionEnded();
        }
        host.status(state, detail);
        if (state == Backend.State.CLOSED && !wasClosed) {
            host.disconnected();
        }
        // A connection saved as view-only starts that way rather than being
        // switched to it, and a screen re-attaching to one has to catch up.
        if (state == Backend.State.CONNECTED) {
            optionsChanged();
        }
        invalidate();
    }

    @Override
    public void desktopSize(int width, int height) {
        if (mirror != null && mirror.desktopWidth() == width && mirror.desktopHeight() == height) {
            return;
        }
        if (mirror != null) {
            mirror.release();
        }
        // Every tile starts dirty, so damage sent before the size was known
        // does not need to be replayed.
        mirror = new Mirror(width, height,
                tileSize > 0 ? tileSize : Mirror.DEFAULT_TILE);
        viewport.setDesktopSize(width, height);
        desktopKnown = true;
        place();
        frameEnd();
    }

    @Override
    public void damaged(int x, int y, int width, int height) {
        final Mirror m = mirror;
        if (m != null) {
            m.damaged(x, y, width, height);
        }
    }

    @Override
    public void frameEnd() {
        postInvalidateOnAnimation();
    }

    @Override
    public void cursor(Bitmap shape, int hotX, int hotY) {
        if (shape != cursorShape) {
            modes.remoteCursorChanged(SystemClock.uptimeMillis());
        }
        cursorShape = shape;
        cursorHotX = hotX;
        cursorHotY = hotY;
        invalidate();
    }

    /**
     * vento: the session's touch channel changed state. Forwarded whole: what a
     * pause or a loss means for the fingers this end was sending is the channel
     * bridge's decision ({@link TouchChannel}), and no mouse event follows from
     * any of it.
     */
    @Override
    public void touchStateChanged(int state, int why) {
        if (backendState == Backend.State.CLOSED) {
            return;
        }
        touch.stateChanged(state, why);
    }

    /**
     * vento: where the strict touch channel stands, as a {@code Contacts} state.
     * Asked by the activity for its status line, and by nothing in this view: the
     * screen shows a notice rather than a gauge, because a channel that is not
     * ready is a thing to be told about once rather than a number to watch.
     */
    public int touchState() {
        return touch.state();
    }

    /** The notice the channel last had to give, or null: {@link #touchStateChanged}. */
    public String touchNotice() {
        return touch.notice();
    }

    /**
     * The far end has taken over the cursor, or given it back. In relative
     * mode the controller stops integrating deltas into a position, and no
     * cursor is drawn here, since its position is unknown and the far end draws
     * it into the picture.
     */
    @Override
    public void pointerMode(boolean relative) {
        cursor.setRelative(relative);
        modes.setRelative(relative);
        invalidate();
    }

    @Override
    public void bell() {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    @Override
    public void status(String text) {
        host.statusLine(text);
    }

    @Override
    public void soundSwitch(int soundSwitch, boolean enabled, boolean playing) {
        host.soundChanged();
    }

    @Override
    public void clipboardFromRemote(String text) {
        clipboard.fromRemote(text);
    }

    @Override
    public void clipboardAcknowledged() {
        if (pendingClipboardPaste == null) {
            return;
        }
        scheduler.removeCallbacks(clipboardPasteTimeout);
        scheduler.removeCallbacks(clipboardPasteSend);
        scheduler.postDelayed(clipboardPasteSend, CLIPBOARD_ACK_SETTLE_MS);
    }

    private static boolean hasNewline(String text) {
        return text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
    }

    private void waitForClipboardPaste(String text) {
        pendingClipboardPaste = text;
        scheduler.removeCallbacks(clipboardPasteTimeout);
        scheduler.removeCallbacks(clipboardPasteSend);
        scheduler.postDelayed(clipboardPasteTimeout, CLIPBOARD_PASTE_TIMEOUT_MS);
    }

    private void cancelClipboardPaste() {
        pendingClipboardPaste = null;
        scheduler.removeCallbacks(clipboardPasteTimeout);
        scheduler.removeCallbacks(clipboardPasteSend);
    }

    /**
     * Called inline on the protocol thread, so it answers from the cache the
     * main thread keeps filled (see {@link SessionClipboard}).
     */
    @Override
    public String clipboardForRemote() {
        return clipboard.forRemote();
    }

    // ---- CursorController.PointerSink --------------------------------------

    @Override
    public void pointerEvent(float x, float y, int buttons) {
        if (Log.isLoggable(LAG_TAG, Log.VERBOSE)) {
            Log.v(LAG_TAG, "pointer " + Math.round(x) + " " + Math.round(y)
                    + " " + SystemClock.uptimeMillis());
        }
        if (buttons != 0) {
            resetTextInput();
        }
        backend.pointer(Math.round(x), Math.round(y), buttons);
    }

    @Override
    public void pointerEventRelative(int dx, int dy, int buttons) {
        if (buttons != 0) {
            resetTextInput();
        }
        backend.pointerRelative(dx, dy, buttons);
    }

    // ---- View -------------------------------------------------------------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        clipboard.start();
        scheduler.postDelayed(sessionTick, 0);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelClipboardPaste();
        clipboard.stop();
        scheduler.removeCallbacks(sessionTick);
    }

    /**
     * Polls the two things this screen cannot be notified of, on one timer. A
     * monitor layout arrives in a rectangle that may not change the desktop
     * size, so there is no callback for it; and the far end may only accept a
     * resize some time after connecting, so a one-shot request sent too early
     * would never be retried. The connection panel polls the same facts at the
     * same rate.
     */
    private final Runnable sessionTick = new Runnable() {
        @Override
        public void run() {
            // One backend call for both, so they come from the same snapshot.
            final Backend.Facts facts = backend.facts();
            // Compare the layout alone, not the whole snapshot: rebuilding the
            // zoom ladder every second for an unchanged layout would snap the
            // scale during a pinch, and canResize changing does not change the
            // layout.
            if (!facts.monitors().equals(monitors)) {
                monitors = facts.monitors();
                viewport.setFitSizes(fitSizes(monitors));
            }
            follower.tick(activity(), facts.canResize());
            scheduler.postDelayed(this, SESSION_POLL_MS);
        }
    };

    /**
     * One zoom step per distinct monitor <em>size</em>, so two identical
     * monitors give one step rather than two at the same scale. None for a
     * single-monitor desktop.
     */
    private static int[] fitSizes(List<Monitor> monitors) {
        if (monitors.size() < 2) {
            return new int[0];
        }
        final List<Integer> flat = new ArrayList<>();
        for (Monitor m : monitors) {
            boolean seen = false;
            for (int i = 0; i + 1 < flat.size(); i += 2) {
                seen |= flat.get(i) == m.width() && flat.get(i + 1) == m.height();
            }
            if (!seen) {
                flat.add(m.width());
                flat.add(m.height());
            }
        }
        final int[] sizes = new int[flat.size()];
        for (int i = 0; i < sizes.length; i++) {
            sizes[i] = flat.get(i);
        }
        return sizes;
    }

    /**
     * The clipboard is only readable while this window has focus, so a copy
     * made in another app is picked up on return rather than when it happened.
     * The core requests the local clipboard as soon as it gets the focus, so
     * this has to run <em>before</em> {@code Backend.focus(true)}, which is why
     * the activity calls it rather than this view's
     * {@code onWindowFocusChanged}.
     */
    public void refreshClipboard() {
        clipboard.read();
    }

    /**
     * The session has left the screen. Everything held is released first,
     * because it is held at the far end: a finger down when the app is switched
     * away never gets an up event, the click window's button and a locked Ctrl
     * are real state at the far end, and a glide would keep moving the cursor
     * on a desktop that is not being viewed. The original does none of this,
     * which is why switching away from it mid-drag leaves the button down.
     */
    public void suspendInput() {
        cancelClipboardPaste();
        paste.cancel();
        final long now = SystemClock.uptimeMillis();
        router.cancel(now);
        modes.cancelAll(now);
        joystick.claimCancelled(now);
        keyboard.clearModifiers();
        // Not touches, but the same problem: a mouse button or key held when
        // the session leaves the screen never gets its release either.
        mouse.cancel();
        keys.releaseAll();
        if (textInput != null) {
            textInput.resetExternal();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        viewport.setViewSize(w, h);
        modes.setViewSize(w, h);
        joystick.setViewSize(w, h);
        keyboard.setViewSize(w, h);
        toolbar.setViewSize(w, h);
        place();
        updateJoystickPannable();
        // On any window size change rather than only orientation changes: a
        // split screen being resized needs the same, and this activity handles
        // its own configuration changes, so it is not recreated.
        // Rescheduling the existing tick rather than starting a second timer,
        // so the request is made in one place.
        if (follower.enabled()) {
            scheduler.removeCallbacks(sessionTick);
            scheduler.postDelayed(sessionTick, WindowFollower.DEBOUNCE_MS);
        }
    }

    /** @see WindowFollower */
    public void setFollowWindow(boolean follow) {
        follower.setEnabled(follow);
    }

    private Activity activity() {
        return getContext() instanceof Activity a ? a : null;
    }

    /**
     * First fit, or a re-fit after a rotation. The remote desktop does not
     * rotate with the phone, so the cursor keeps its desktop position and only
     * the view onto the desktop changes; but the fit-the-desktop minimum scale
     * depends on the aspect ratio, so the scale is re-snapped either way.
     */
    private void place() {
        if (getWidth() == 0 || !desktopKnown) {
            return;
        }
        if (!placed) {
            placed = true;
            final float w = viewport.desktopWidth(), h = viewport.desktopHeight();
            viewport.setFocus(w / 2, h / 2);
            viewport.centreOn(w / 2, h / 2, viewport.snapScale(1.0f));
            cursor.setPosition(w / 2, h / 2);
        } else {
            viewport.centreOn(cursor.x(), cursor.y(), viewport.snapScale(viewport.getScale()));
        }
        baseScale = viewport.getScale();
        updateJoystickPannable();
        invalidate();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        // An uncaptured mouse with a button down arrives as touch, and must not
        // reach the gesture layer: its buttons are already unambiguous.
        if (PhysicalMouse.isMouse(ev) && mouse.onTouchEvent(ev)) {
            return true;
        }
        // Tapping outside the expanded menu closes it without sending the tap
        // to the desktop. A tap on the pan control still reaches it, so the
        // first tap of a double-tap is not swallowed by the collapsing menu.
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && toolbar.expanded()
                && !toolbar.contains(ev.getX(), ev.getY())) {
            toolbar.collapse();
            if (!joystick.contains(ev.getX(), ev.getY())) {
                return true;
            }
        }
        return router.onTouchEvent(ev);
    }

    // ---- physical mouse -----------------------------------------------------

    /** An uncaptured mouse: hovering, and its wheel. */
    @Override
    public boolean onGenericMotionEvent(MotionEvent ev) {
        return mouse.onGenericMotionEvent(ev) || super.onGenericMotionEvent(ev);
    }

    /** A captured mouse, where the coordinates are already deltas. */
    @Override
    public boolean onCapturedPointerEvent(MotionEvent ev) {
        return mouse.onCapturedPointerEvent(ev) || super.onCapturedPointerEvent(ev);
    }

    @Override
    public void onPointerCaptureChange(boolean hasCapture) {
        super.onPointerCaptureChange(hasCapture);
        if (!hasCapture) {
            // The pointer may have returned to the system with a button down,
            // which the far end would keep holding.
            mouse.cancel();
        }
        invalidate();
    }

    /**
     * Pointer capture on focus gain, and releasing held input on focus loss.
     *
     * <p>Capture is requested on every focus gain rather than once: it ends
     * whenever the window loses focus (a sheet, a dialog, the notification
     * shade), and nothing signals that it can be requested again. Requesting it
     * without a mouse costs nothing.
     */
    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) {
            requestFocus();
            syncPointerCapture();
            softInput.sync();
        } else {
            // Held at the far end, as in suspendInput(): a window that loses
            // focus may never deliver the matching UP/CANCEL.
            suspendInput();
        }
    }

    private void syncPointerCapture() {
        if (cfg.mouseCapture && hasWindowFocus() && isFocused()) {
            requestPointerCapture();
        } else if (hasPointerCapture()) {
            releasePointerCapture();
        }
    }

    @Override
    public void mouseActivity() {
        invalidate();
    }

    // ---- physical keyboard --------------------------------------------------

    /**
     * Every key event the focused session gets. {@link PhysicalKeyboard} refuses
     * the ones this client handles itself (mainly Back, which leaves the
     * session), and those fall through to Android. Here rather than in the
     * activity, which is dispatched first and would also take the keys meant
     * for a sheet open over this screen.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        if (keys.onKeyEvent(ev, this::externalKeyTyped)) {
            resetTextInput();
            return true;
        }
        return super.dispatchKeyEvent(ev);
    }

    @Override
    public void keyboardActivity() {
        invalidate();
    }

    /**
     * A key from somewhere other than the extension row (the system IME or a
     * physical keyboard). The row is notified so that a one-shot modifier armed
     * on it is consumed and its modifier state is updated.
     */
    private void externalKeyTyped(int keysym) {
        keyboard.externalKey(keysym);
        invalidate();
    }

    // ---- ZoomSink ----------------------------------------------------------

    @Override
    public void zoomBegan() {
        baseScale = viewport.getScale();
    }

    @Override
    public void zoomChanged(float factor) {
        viewport.zoomAbout(zoomAnchorX, zoomAnchorY, baseScale * factor);
        if (cfg.recentreCursorOnZoom) {
            cursor.centreCursor(true);
        }
        updateJoystickPannable();
        invalidate();
    }

    /**
     * A pinch also pans, but only when the far end owns the cursor: there is no
     * centre-follow then, so a desktop bigger than the window could not
     * otherwise be navigated. When the cursor is local the view already follows
     * it, and a pan would drag the pointer across the desktop during a gesture
     * meant only for viewing.
     */
    @Override
    public void zoomPanned(float screenDx, float screenDy) {
        if (cursor.isRelative()) {
            viewport.panBy(screenDx, screenDy);
            invalidate();
        }
    }

    @Override
    public void zoomEnded() {
        baseScale = viewport.getScale();
    }

    @Override
    public void scaleCentre(float screenX, float screenY) {
        zoomAnchorX = screenX;
        zoomAnchorY = screenY;
    }

    @Override
    public void onCursorChanged() {
        invalidate();
    }

    /**
     * The extension row treats a click like a key: a one-shot modifier armed on
     * it makes Ctrl+click, and has to be released afterwards or the next click
     * would carry it too.
     */
    @Override
    public void onButtonsReleased() {
        keyboard.externalClick();
    }

    // ---- KeySink -----------------------------------------------------------

    /**
     * Passed straight through: {@link KeySink} and {@link Backend} use the same
     * key event model, where a release is tied to its press by the id rather
     * than the keysym ({@code KeySink} §"The key id").
     */
    @Override
    public void keyDown(int keysym, int keyId) {
        if (keyId >= KeySink.ID_EXTENSION_KEYBOARD && keyId < KeySink.ID_SYSTEM_KEYBOARD) {
            resetTextInput();
        }
        backend.keyDown(keysym, keyId);
    }

    private void resetTextInput() {
        if (textInput != null) {
            textInput.resetExternal();
        }
    }

    @Override
    public void keyUp(int keyId) {
        backend.keyUp(keyId);
    }

    // ---- system IME ---------------------------------------------------------

    @Override
    public boolean onCheckIsTextEditor() {
        return true;
    }

    /**
     * A normal text field with no extract UI, so a word-predicting IME keeps
     * its composing region and suggestions, and sends revisions the connection
     * can translate into a difference for the remote ({@link TextInput}).
     * {@code TYPE_NULL} makes some IMEs fall back to per-key or per-prefix
     * commits, which append the composing word instead of replacing it.
     *
     * <p>With the private IME preference on, a password field instead, which
     * turns off suggestions, correction and learning for the whole remote
     * machine.
     */
    @Override
    public InputConnection onCreateInputConnection(EditorInfo out) {
        final boolean privateIme = AppSettings.privateIme(getContext());
        out.inputType = privateIme
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_NORMAL;
        out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_ACTION_NONE
                | (privateIme ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0);
        if (textInput == null) {
            final TextInput.Watcher watcher = new TextInput.Watcher() {
                @Override
                public void sent(int keysym) {
                    externalKeyTyped(keysym);
                }

                @Override
                public void pasteRequested() {
                    pasteClipboard();
                }

                @Override
                public Set<Integer> heldModifiers() {
                    return keyboard.heldModifiers();
                }
            };
            if (Build.VERSION.SDK_INT >= 34) {
                textInput = new TextInputV34(this, this, watcher,
                        InputSettings.keyboardInputMode(getContext()));
            } else if (Build.VERSION.SDK_INT >= 33) {
                textInput = new TextInputV33(this, this, watcher,
                        InputSettings.keyboardInputMode(getContext()));
            } else {
                textInput = new TextInput(this, this, watcher,
                        InputSettings.keyboardInputMode(getContext()));
            }
        } else {
            textInput.newConnection();
        }
        out.initialSelStart = textInput.selectionStart();
        out.initialSelEnd = textInput.selectionEnd();
        out.initialCapsMode = textInput.getCursorCapsMode(TextUtils.CAP_MODE_CHARACTERS
                | TextUtils.CAP_MODE_WORDS | TextUtils.CAP_MODE_SENTENCES);
        out.setInitialSurroundingText(textInput.text());
        return textInput;
    }

    /**
     * The window's edges, which change on a rotation or a split screen resize,
     * and the system keyboard under the extension row ({@link SoftInput}). Both
     * are checked, then the insets are applied once: checking only the edges
     * would miss IME changes, since neither a rotation nor a split screen
     * moves the IME.
     */
    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        final int[] edges = windowEdges(insets);
        boolean changed = !Arrays.equals(edges, windowEdges);
        windowEdges = edges;
        // Not short-circuiting: the IME is checked whatever the edges did.
        changed |= softInput.imeInsets(insets);
        if (changed) {
            applyInsets();
            invalidate();
        }
        return super.onApplyWindowInsets(insets);
    }

    /**
     * How much of each edge of this window is obstructed. The bars and the
     * cutout are insets; the rounded corners are a radius per corner, and each
     * side takes the larger of its two corners, since a picture that far in
     * from the edge clears the arc at both ends.
     *
     * <p>Ignoring visibility, for the reason
     * {@link WindowFollower#deviceSize} gives: a hidden bar comes back, and
     * limits that changed every time sticky immersive showed one would move the
     * picture with them.
     */
    private static int[] windowEdges(WindowInsets insets) {
        final android.graphics.Insets bars = insets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        final int tl = cornerRadius(insets, RoundedCorner.POSITION_TOP_LEFT);
        final int tr = cornerRadius(insets, RoundedCorner.POSITION_TOP_RIGHT);
        final int br = cornerRadius(insets, RoundedCorner.POSITION_BOTTOM_RIGHT);
        final int bl = cornerRadius(insets, RoundedCorner.POSITION_BOTTOM_LEFT);
        return new int[]{
                Math.max(bars.left, Math.max(tl, bl)),
                Math.max(bars.top, Math.max(tl, tr)),
                Math.max(bars.right, Math.max(tr, br)),
                Math.max(bars.bottom, Math.max(bl, br)),
        };
    }

    /**
     * Zero for a corner this window does not have (a square display, or a
     * split screen half that does not reach it).
     */
    private static int cornerRadius(WindowInsets insets, int position) {
        final RoundedCorner corner = insets.getRoundedCorner(position);
        return corner == null ? 0 : corner.getRadius();
    }

    // ---- ExtensionKeyboard.Listener ----------------------------------------

    @Override
    public void keyboardChanged() {
        softInput.keyboardChanged();
        chrome.keyboardChanged(keyboard);
        invalidate();
    }

    /**
     * Return the soft keyboard to its letters, as the original does, which
     * makes the two rows feel like one keyboard: a chord is a modifier on the
     * row plus a letter on the IME, and pressing Ctrl while the IME shows
     * symbols would otherwise mean switching back to letters by hand.
     *
     * <p>{@code restartInput} is the only way: there is no API to show the
     * alphabetic page, only one to tell the IME its target has changed, which
     * every IME handles by returning to its default page.
     */
    @Override
    public void modifierPressed(ExtensionKeyboard.Key key) {
        if (!AppSettings.modifierResetsIme(getContext())) {
            return;
        }
        final InputMethodManager imm = getContext().getSystemService(InputMethodManager.class);
        if (imm != null && imm.isActive(this)) {
            imm.restartInput(this);
        }
    }

    @Override
    public void keyFeedback(ExtensionKeyboard.Feedback what) {
        if (what == ExtensionKeyboard.Feedback.REPEAT && !subtleHaptics) {
            return;
        }
        performHapticFeedback(switch (what) {
            case LOCK -> HapticFeedbackConstants.LONG_PRESS;
            case PRESS -> HapticFeedbackConstants.KEYBOARD_TAP;
            // TEXT_HANDLE_MOVE is the same tick before API 34.
            case REPEAT -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    ? HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                    : HapticFeedbackConstants.TEXT_HANDLE_MOVE;
        });
    }

    @Override
    public void keyAction(String name) {
        if (ExtensionKeyboard.ACTION_NATIVE_INPUT.equals(name)) {
            host.nativeInputRequested();
        } else if (ExtensionKeyboard.ACTION_COPY.equals(name)) {
            sendClipboardShortcut(Keysym.fromKeyChar('c'));
        } else if (ExtensionKeyboard.ACTION_PASTE_REMOTE.equals(name)) {
            sendClipboardShortcut(Keysym.fromKeyChar('v'));
        } else if (ExtensionKeyboard.ACTION_PASTE.equals(name)) {
            pasteClipboard();
        } else if (ExtensionKeyboard.ACTION_IME.equals(name)) {
            softInput.toggleIme();
        } else if (ExtensionKeyboard.ACTION_CLOSE.equals(name)) {
            softInput.closeKeyboard();
        }
    }

    /**
     * Send Ctrl+C or Ctrl+V on the remote. This works on the remote's own
     * clipboard, so it still supports copying and pasting files or images inside
     * the remote session when local clipboard sharing is off.
     *
     * <p>An armed one-shot modifier is released first so the chord is not
     * altered by it. A Ctrl already held by the extension row or a physical
     * keyboard is reused rather than pressed and released again, which would
     * let go of the user's still-held Ctrl.
     */
    private void sendClipboardShortcut(int keysym) {
        keyboard.releaseOneShotModifiers();
        final boolean paste = keysym == Keysym.fromKeyChar('v');
        if (paste) {
            // Ctrl+V changes the remote document in ways the shadow cannot see.
            resetTextInput();
        }
        final Set<Integer> held = keyboard.heldModifiers();
        final boolean ctrlHeld = held.contains(Keysym.CONTROL_L) || held.contains(Keysym.CONTROL_R)
                || keys.holds(Keysym.CONTROL_L) || keys.holds(Keysym.CONTROL_R);
        if (!ctrlHeld) {
            keyDown(Keysym.CONTROL_L, KeySink.ID_CLIPBOARD_MODIFIER);
        }
        keyDown(keysym, KeySink.ID_CLIPBOARD_KEY);
        keyUp(KeySink.ID_CLIPBOARD_KEY);
        if (!ctrlHeld) {
            keyUp(KeySink.ID_CLIPBOARD_MODIFIER);
        }
    }

    /**
     * Put text from the native input panel on the local clipboard, sync it to
     * the remote clipboard, and enter it at the remote's current focus. Text
     * with a line break is pasted through the remote clipboard once the far end
     * accepts the offer, so chat apps receive the line breaks without a bare
     * Enter sending the message; other text is still typed directly. Returns
     * whether the local clipboard write succeeded.
     */
    public boolean nativeInput(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        final boolean throughClipboard = hasNewline(text)
                && AppSettings.clipboardOut(getContext())
                && PasteTyper.lockedModifiers(keyboard).isEmpty();
        if (throughClipboard) {
            waitForClipboardPaste(text);
        }
        final boolean copied = clipboard.setLocal(text);
        if (throughClipboard && !copied) {
            cancelClipboardPaste();
        }
        resetTextInput();
        if (copied && throughClipboard) {
            return true;
        }
        paste.paste(text, PasteTyper.lockedModifiers(keyboard));
        return copied;
    }

    /** Return focus and the session IME after the native input panel closes. */
    public void restoreInputFocus() {
        requestFocus();
        softInput.sync();
    }

    /**
     * Type the clipboard. Called for the row's Paste key, and for an IME's own
     * clipboard key, which asks the editor to paste rather than committing text
     * ({@link TextInput#performContextMenuAction}).
     */
    private void pasteClipboard() {
        resetTextInput();
        clipboard.read();
        final String text = clipboard.current();
        final boolean throughClipboard = text != null && hasNewline(text)
                && AppSettings.clipboardOut(getContext())
                && PasteTyper.lockedModifiers(keyboard).isEmpty();
        if (throughClipboard) {
            waitForClipboardPaste(text);
            if (!clipboard.setLocal(text)) {
                cancelClipboardPaste();
                paste.paste(text, PasteTyper.lockedModifiers(keyboard));
            }
            return;
        }
        paste.paste(text, PasteTyper.lockedModifiers(keyboard));
    }

    private static boolean canTick(Context ctx) {
        final VibratorManager vm = ctx.getSystemService(VibratorManager.class);
        if (vm == null) {
            return false;
        }
        final Vibrator v = vm.getDefaultVibrator();
        return v != null && v.hasVibrator()
                && v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK);
    }

    /**
     * Set the area the viewport clamps to, excluding whatever the keyboard
     * covers. Through the cursor rather than the viewport directly, because the
     * desktop must not jump when a widget appears over it (see
     * {@link CursorController#setInsets}).
     */
    private void applyInsets() {
        final int edgeLeft = Math.max(0, windowEdges[0]);
        final int edgeTop = Math.max(0, windowEdges[1]);
        final int edgeRight = Math.max(0, windowEdges[2]);
        final int edgeBottom = Math.max(0, windowEdges[3]);
        int bottom = (int) keyboard.insetBottomPx();
        // The IME on its own, in case it outlives the row that requested it.
        bottom = Math.max(bottom, softInput.imeHeight());
        // Nothing insets the left or the top, so those margins are the full
        // edge size. Set before the insets so that the re-clamp setInsets ends
        // with comes last; a margin that changed alone re-clamps by itself.
        viewport.setPanMargins(panMargin(edgeLeft, 0), panMargin(edgeTop, 0),
                panMargin(edgeRight, 0), panMargin(edgeBottom, bottom));
        cursor.setInsets(0, 0, 0, bottom);
        // The toolbar floats over the picture and sits flush against the screen
        // edge on every side. Only the keyboard or IME takes the bottom of its
        // band.
        toolbar.setInsets(0, 0, 0, (int) Math.max(keyboard.heightPx(), softInput.imeHeight()));
        joystick.setInsets(0, edgeTop, 0,
                Math.max(edgeBottom, keyboard.heightPx()));
        updateJoystickPannable();
        baseScale = viewport.getScale();
        invalidate();
    }

    /**
     * How far in from one window edge a pan may bring the desktop's edge: the
     * two settings added together, so either alone gives a margin.
     *
     * <p>The edge's obstructed size, if that setting is on, minus the inset
     * already clearing it, since the extension keyboard sits on the navigation
     * bar and the desktop above the keyboard is already clear of the bar. Plus
     * the fixed margin, if set, which is for comfort rather than obstruction and
     * so is not reduced by an inset.
     */
    private int panMargin(int edge, int inset) {
        return (cfg.panMarginInsets ? Math.max(edge - inset, 0) : 0) + (int) cfg.panMarginPx;
    }

    /**
     * The action for a tap region or toolbar button, in one place so that both
     * do the same thing.
     *
     * @return whether it was handled. The two input actions do not exist on a
     * view-only session: they are refused rather than consumed, so a tap in
     * their region is passed on as a click and visibly does nothing, like a tap
     * anywhere else on a view-only desktop ({@code TapRegions} §"the handler
     * decides"). The toolbar ignores the result, since it does not offer those
     * two.
     */
    private boolean controlAction(String name) {
        switch (name) {
            case TapRegions.DISCONNECT -> host.disconnectRequested();
            case TapRegions.INFORMATION -> host.informationRequested();
            case TapRegions.KEYBOARD -> {
                if (backend.viewOnly()) {
                    return false;
                }
                softInput.toggleKeyboard();
            }
            case TapRegions.MODE -> {
                if (backend.viewOnly()) {
                    return false;
                }
                final TouchMode next = modes.requested() == TouchMode.TOUCHPAD
                        ? TouchMode.TOUCH : TouchMode.TOUCHPAD;
                setTouchMode(next);
            }
            case TapRegions.PAN_MODE -> {
                final Joystick.Mode next = joystick.mode() == Joystick.Mode.ORIGIN
                        ? Joystick.Mode.JOYSTICK : Joystick.Mode.ORIGIN;
                joystick.setMode(next);
                InputSettings.setPanMode(getContext(), next.value());
                syncToolbarState();
                invalidate();
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // ---- Toolbar.Listener --------------------------------------------------

    @Override
    public void toolbarChanged() {
        chrome.toolbarChanged(toolbar);
        applyGestureExclusion();
        invalidate();
    }

    @Override
    public void toolbarAction(String name) {
        lastRegion = name;
        controlAction(name);
    }

    @Override
    public void toolbarMoved(float fraction) {
        AppSettings.setToolbarPosition(getContext(), fraction);
    }

    @Override
    public void toolbarEdgeChanged(Toolbar.Edge edge) {
        AppSettings.setToolbarEdge(getContext(), edge);
    }

    /**
     * The left edge has the system back gesture, and claiming the pointer does
     * not prevent it: the platform decides before this view gets the events. So
     * the toolbar's box is excluded from system gestures, and updated every time
     * it moves, which is why this runs on the change notification rather than
     * on layout.
     */
    private void applyGestureExclusion() {
        exclusions.clear();
        if (toolbar.visible()) {
            exclusion.set((int) toolbar.left(), (int) toolbar.top(),
                    (int) toolbar.right(), (int) toolbar.bottom());
            exclusions.add(exclusion);
        }
        if (joystick.visible()) {
            final float r = joystick.touchRadius();
            second.set((int) (joystick.baseX() - r), (int) (joystick.baseY() - r),
                    (int) (joystick.baseX() + r), (int) (joystick.baseY() + r));
            exclusions.add(second);
        }
        setSystemGestureExclusionRects(exclusions);
    }

    /**
     * A view-only session gets a shorter toolbar rather than disabled buttons,
     * since the keyboard is not available. The keyboard button shows whether its
     * widget is visible, as the key row shows an armed modifier.
     */
    private void syncToolbarState() {
        if (backend.viewOnly()) {
            toolbar.setItems(List.of(Toolbar.standard().get(0), Toolbar.standard().get(1)));
        } else {
            final String modeIcon = modes.requested() == TouchMode.TOUCHPAD
                    ? "pointer" : "finger";
            final List<Toolbar.Item> items = new ArrayList<>(Toolbar.session());
            items.replaceAll(i -> {
                if (TapRegions.PAN_MODE.equals(i.name())
                        && joystick.mode() == Joystick.Mode.ORIGIN) {
                    return new Toolbar.Item(i.name(), "origin");
                }
                if (TapRegions.MODE.equals(i.name())) {
                    return new Toolbar.Item(i.name(), modeIcon);
                }
                return i;
            });
            toolbar.setItems(items);
        }
        toolbar.setActive(TapRegions.KEYBOARD, keyboard.visible());
    }

    /**
     * A connection option this screen depends on changed. Currently only
     * view-only, which is a control on the connection panel and so can be
     * turned on with the keyboard open; it is then hidden
     * ({@link SoftInput#hideAll}).
     */
    public void optionsChanged() {
        if (backend.viewOnly()) {
            softInput.hideAll();
        }
        syncToolbarState();
        invalidate();
    }

    // ---- drawing -----------------------------------------------------------

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(mirror != null ? 0xff000000 : emptyColor);

        if (mirror != null) {
            // Read the visible changed tiles on the drawing thread, because a
            // fetch must never queue behind connection work. Off-screen tiles
            // stay dirty until they are visible.
            mirror.update(backend,
                    viewport.toDesktopX(0), viewport.toDesktopY(0),
                    viewport.toDesktopX(getWidth()), viewport.toDesktopY(getHeight()));
            final int save = c.save();
            c.translate(viewport.originX(), viewport.originY());
            c.scale(viewport.getScale(), viewport.getScale());
            mirror.draw(c, bitmapPaint);
            c.restoreToCount(save);
            drawCursor(c);
        }

        if (keyboard.visible() && chrome.drawKeyboard(c, keyboard, getWidth())) {
            postInvalidateOnAnimation();
        }
        chrome.drawJoystick(c, joystick);
        if (chrome.drawToolbar(c, toolbar, getWidth(), getHeight(),
                cursor.screenX(), cursor.screenY())) {
            postInvalidateOnAnimation();
        }

        if (hudVisible) {
            hud.draw(c, getWidth(), getHeight(), mirror, backendState, lastRegion,
                    softInput.imeHeight(), hasPointerCapture());
            // The rates need a next frame to compare against, and a still
            // desktop produces none.
            postInvalidateOnAnimation();
        }
    }

    /**
     * The remote cursor, capped at 32 logical pixels as in the original, with
     * the hotspot already un-negated by the backend. Only the touchpad mode
     * draws a local pointer: RT's finger is the pointer, and a relative cursor
     * is already drawn by the far end into the picture.
     */
    private void drawCursor(Canvas c) {
        if (modes.mode() != TouchMode.TOUCHPAD || cursor.isRelative()) {
            return;
        }
        chrome.drawCursor(c, cursorShape, cursorHotX, cursorHotY,
                cursor.screenX(), cursor.screenY(), cursorPaint);
    }

    private boolean canPan() {
        final float sw = viewport.desktopWidth() * viewport.getScale();
        final float sh = viewport.desktopHeight() * viewport.getScale();
        return sw > viewport.contentWidth() + 0.5f
                || sh > viewport.contentHeight() + 0.5f;
    }

    private void updateJoystickPannable() {
        joystick.setPannable(canPan());
    }

    /**
     * vento: the strict mode has no timer to run down and no button of its own to
     * let go, but it does have contacts on the far end's channel, and a view going
     * away mid-press leaves a finger held at the desktop by nobody. {@link
     * #suspendInput} closes them through the router; this is the same promise made
     * again for a path that outlives the session it was opened with.
     */
    public void release() {
        suspendInput();
        textInput = null;
        touch.sessionGone();
        joystick.claimCancelled(SystemClock.uptimeMillis());
        if (mirror != null) {
            mirror.release();
            mirror = null;
        }
    }
}
