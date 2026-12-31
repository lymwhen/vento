// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop.session;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import net.pgaskin.remotedesktop.control.input.ExtensionKeyboard;
import net.pgaskin.remotedesktop.control.input.Scheduler;

/**
 * The extension row and the system IME under it.
 *
 * <p>The row and the IME act as one keyboard, so dismissing either dismisses
 * both.
 *
 * <p>The IME is a window rather than a widget, so "showing" is a request and
 * "shown" is an inset that arrives later. Both are tracked, because the gap
 * between them causes errors: an inset saying the IME is down, read while a
 * request for it is outstanding, is stale rather than a dismissal.
 */
final class SoftInput {

    interface Listener {

        /**
         * The extension row was shown or hidden. The host updates the toolbar's
         * toggle buttons and the viewport insets.
         */
        void chromeChanged();

        /** The system IME went away, so any local text context is stale. */
        void imeHidden();

        /** The row's bottom offset changed while it animates above the navigation bar. */
        default void insetsChanged() {
        }
    }

    /** How long the row takes to slide above or back down from the navigation bar. */
    private static final long NAV_ANIM_MS = 180;

    private final View view;
    private final ExtensionKeyboard keyboard;
    private final Scheduler scheduler;
    private final Listener listener;

    private boolean keyboardShown;
    private int imeHeight;                    // the system IME's, from the window insets
    private boolean imeUp;                    // tracked separately from the height
    private boolean imeRequested;             // requested and not shown yet
    private boolean imeUserHidden;            // the user hid the IME while the bar stayed
    private int navigationBarHeight;          // the visible bottom navigation bar's height
    private float animatedNavHeight;          // the part of the row's offset from that bar
    private float navFrom, navTo;
    private long navStartMs;
    private boolean navAnimating;

    SoftInput(View view, ExtensionKeyboard keyboard, Scheduler scheduler, Listener listener) {
        this.view = view;
        this.keyboard = keyboard;
        this.scheduler = scheduler;
        this.listener = listener;
    }

    private final Runnable navFrame = new Runnable() {
        @Override
        public void run() {
            if (!navAnimating) {
                return;
            }
            final float t = Math.min(1f,
                    Math.max(0f, (SystemClock.uptimeMillis() - navStartMs) / (float) NAV_ANIM_MS));
            final float inv = 1f - t;
            animatedNavHeight = navFrom + (navTo - navFrom) * (1f - inv * inv * inv);
            if (t >= 1f) {
                animatedNavHeight = navTo;
                navAnimating = false;
            }
            applyBottomOffset();
            listener.insetsChanged();
            if (navAnimating) {
                scheduler.postFrame(this);
            }
        }
    };

    /**
     * How much of the bottom of this window the system IME covers. Needed on
     * its own, not only as part of the row's inset, because the IME can outlive
     * the row that requested it.
     */
    int imeHeight() {
        return imeHeight;
    }

    void setKeyboardVisible(boolean show) {
        if (show == keyboard.visible()) {
            return;
        }
        if (show) {
            imeUserHidden = false;
        }
        // Everything else happens in keyboardChanged(), because the model can
        // also hide itself from its own ✕.
        keyboard.setVisible(show);
    }

    void toggleKeyboard() {
        setKeyboardVisible(!keyboard.visible());
    }

    private WindowInsetsControllerCompat controller() {
        if (view.getContext() instanceof Activity a) {
            return WindowCompat.getInsetsController(a.getWindow(), view);
        }
        return null;
    }

    private void requestIme(boolean show) {
        final WindowInsetsControllerCompat c = controller();
        if (c != null) {
            if (show) {
                c.show(WindowInsetsCompat.Type.ime());
            } else {
                c.hide(WindowInsetsCompat.Type.ime());
            }
            return;
        }
        final InputMethodManager imm = view.getContext().getSystemService(InputMethodManager.class);
        if (imm == null) {
            return;
        }
        if (show) {
            imm.showSoftInput(view, 0);
        } else {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    /** The virtual key bar's IME button: toggle only the system keyboard. */
    void toggleIme() {
        if (!keyboard.visible()) {
            return;
        }
        if (imeUp || imeRequested) {
            imeUserHidden = true;
            imeRequested = false;
            requestIme(false);
        } else {
            imeUserHidden = false;
            imeRequested = true;
            view.requestFocus();
            requestIme(true);
        }
    }

    /** The virtual key bar's close button: hide the bar and release its keys. */
    void closeKeyboard() {
        imeUserHidden = false;
        setKeyboardVisible(false);
        keyboard.clearModifiers();
    }

    /**
     * Hide the row. For a session that has become view-only, where it is hidden
     * rather than disabled: a row of keys that types nothing looks like a
     * session that has stopped responding.
     */
    void hideAll() {
        setKeyboardVisible(false);
    }

    /** The extension row's model changed, from here or from its own ✕. */
    void keyboardChanged() {
        if (keyboardShown != keyboard.visible()) {
            keyboardShown = keyboard.visible();
            if (keyboardShown) {
                if (!navAnimating) {
                    animatedNavHeight = navigationBarHeight;
                }
                applyBottomOffset();
            } else {
                cancelNavAnimation();
                animatedNavHeight = navigationBarHeight;
                applyBottomOffset();
            }
            sync();
            listener.chromeChanged();
        }
    }

    private void applyBottomOffset() {
        keyboard.setBottomOffset(Math.max(imeHeight, animatedNavHeight));
    }

    private void cancelNavAnimation() {
        if (navAnimating) {
            navAnimating = false;
            scheduler.removeFrame(navFrame);
        }
    }

    private void animateNavigationBar(int target) {
        cancelNavAnimation();
        if (!keyboard.visible() || !view.isAttachedToWindow()) {
            animatedNavHeight = target;
            applyBottomOffset();
            return;
        }
        if (animatedNavHeight == target) {
            applyBottomOffset();
            return;
        }
        navFrom = animatedNavHeight;
        navTo = target;
        navStartMs = SystemClock.uptimeMillis();
        navAnimating = true;
        scheduler.postFrame(navFrame);
    }

    private static int navigationBarBottom(WindowInsetsCompat compat) {
        final int type = WindowInsetsCompat.Type.navigationBars();
        final int visible = compat.getInsets(type).bottom;
        if (visible > 0) {
            return visible;
        }
        if (!compat.isVisible(type)) {
            return 0;
        }
        return compat.getInsetsIgnoringVisibility(type).bottom;
    }

    /**
     * Show or hide the system keyboard to match the extension row.
     *
     * <p>Called on every focus gain as well as on every change, in both
     * directions and unconditionally. When shown: the IME closes on an app
     * switch and does not come back on its own, leaving the row with nothing
     * under it. When hidden: the row may have been hidden while another window
     * had the focus (turning on view-only from the connection panel), and an
     * IMM call made then is dropped, leaving the soft keyboard up without the
     * row.
     */
    void sync() {
        if (keyboard.visible() && !imeUserHidden) {
            view.requestFocus();
            // Only a request for an IME that is not already up is pending.
            // Marking an already visible IME as pending would leave the flag
            // stuck when no inset change follows, hiding the later dismissal
            // and making the first IME-button tap do nothing.
            imeRequested = !imeUp;
            requestIme(true);
        } else if (keyboard.visible()) {
            imeRequested = false;
            requestIme(false);
        } else {
            imeRequested = false;
            requestIme(false);
        }
    }

    /**
     * Track the IME's height, so the extension keyboard sits on top of it
     * rather than behind it and the desktop is inset by both. A soft keyboard
     * dismissed with the back gesture also hides the extension row.
     *
     * @return whether anything changed, so the caller can update the insets
     * once for this and its own changes together
     */
    boolean imeInsets(WindowInsets insets) {
        final WindowInsetsCompat compat = WindowInsetsCompat.toWindowInsetsCompat(insets);
        final int ime = compat.getInsets(WindowInsetsCompat.Type.ime()).bottom;
        // Whether it is up, checked separately from how much of this window it
        // covers. In multi-window the two differ: the window is resized around
        // the IME rather than overlapped by it, so the inset stays 0 while it
        // is showing and never drops on dismissal. Detecting the dismissal from
        // the height alone left the extension row up after a back gesture
        // closed the system keyboard.
        final boolean up = compat.isVisible(WindowInsetsCompat.Type.ime());
        final int nav = navigationBarBottom(compat);
        final boolean imeChanged = ime != imeHeight || up != imeUp;
        final boolean navChanged = nav != navigationBarHeight;
        if (!imeChanged && !navChanged) {
            return false;
        }
        final boolean wasUp = imeUp;
        boolean closed = false;
        if (imeChanged) {
            // Only while this window has focus and no IME request is outstanding.
            // An IME also closes on an app switch, and a sheet over this screen
            // takes the focus and the IME with it; treating either as a dismissal
            // would hide the extension row, and the second is a race between two
            // windows, so closing the connection panel would bring back the system
            // keyboard without the row. The back gesture this rule handles happens
            // with the session focused and no request outstanding.
            closed = imeUp && !up && view.hasWindowFocus() && !imeRequested
                    && !imeUserHidden;
            if (up) {
                imeRequested = false;
                imeUserHidden = false;
            } else if (closed) {
                imeUserHidden = true;
            }
            imeHeight = ime;
            imeUp = up;
            keyboard.setImeHeight(ime);
        }
        if (navChanged) {
            navigationBarHeight = nav;
            keyboard.setNavigationBarHeight(nav);
            animateNavigationBar(nav);
        }
        applyBottomOffset();
        if (imeChanged && wasUp && !up) {
            listener.imeHidden();
        }
        if (closed && keyboard.visible()) {
            setKeyboardVisible(false);
        }
        return true;
    }
}
