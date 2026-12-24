// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * Which of the two touch modes the screen is in, and the one {@link
 * TouchRouter.Listener} the router is built on.
 *
 * <p>The reason this exists as its own object rather than a branch in the host's
 * {@code onTouchEvent} is {@link TouchRouter}'s shape: it is built on a single
 * listener, which is what lets it keep one pointer table and hand the same
 * per-pointer stream to whoever is listening. Two listeners side by side would
 * each have to count fingers for themselves and would disagree about the
 * gestures that span a mode change. So both live behind here and exactly one of
 * them is fed.
 *
 * <p><b>One at a time, and that is the whole answer to whether the modes can
 * coexist.</b> A single finger cannot simultaneously be a relative displacement
 * and an absolute position: whichever the mode decided, the far end gets one
 * pointer, so the two have to take turns. What <em>does</em> combine with either
 * mode is everything above the choice, because it never reaches it:
 *
 * <ul>
 *   <li>the toolbar and the mouse overlay and the extension keyboard claim their
 *       pointers in {@link TouchRouter} itself, so a mode never sees them;
 *   <li>a physical mouse and a physical keyboard are separate producers of the
 *       same buttons, on their own {@link CursorController} button sources;
 *   <li>tap regions are decided by whichever mode is running, since a tap is one
 *       of its gestures: {@link GestureRecognizer} asks on release, and {@link
 *       DirectTouch} asks before it presses.
 * </ul>
 *
 * <p>Switching mid-gesture is not offered as a fall-through: everything a mode
 * holds is let go first, because a button pressed by the mode being left behind
 * would otherwise be held by nobody at the far end.
 */
public final class TouchModes implements TouchRouter.Listener {

    private final GestureRecognizer touchpad;
    private final DirectTouch direct;
    /** vento: the strict touch channel, which wants nothing to do with the cursor. */
    private final StrictTouch touch;

    private TouchMode mode = TouchMode.TOUCHPAD;
    /**
     * Whether the far end lets this end place the pointer, which the host learns
     * from it ({@code CursorController.setRelative}). Where it does not, {@link
     * #DIRECT} is kept off whatever the setting asks: a mode that aims at a
     * screen point has to know where the pointer is, and here it cannot.
     */
    private boolean absolute = true;

    public TouchModes(GestureRecognizer touchpad, DirectTouch direct, StrictTouch touch) {
        this.touchpad = touchpad;
        this.direct = direct;
        this.touch = touch;
        // The strict mode claims the bands only while it is the one running, and
        // no mode is running until the host says so.
        touch.setActive(false);
    }

    /** The mode the host asked for, which is not always the one in force. */
    private TouchMode wanted = TouchMode.TOUCHPAD;

    /**
     * The last time seen on the touch stream, which is the clock both modes are
     * timed on. Nothing else, since a mode being switched out of is cancelled
     * against its own timers.
     */
    private long lastT;

    public TouchMode mode() {
        return mode;
    }

    /** The mode the host asked for, whether or not it is the one in force. */
    public TouchMode requested() {
        return wanted;
    }

    /**
     * The mode to use, as soon as nothing is being dragged into it.
     *
     * @return the mode now in force, which is {@code wanted} unless the far end
     *         owns the cursor
     */
    public TouchMode setMode(TouchMode wanted) {
        // vento: the strict mode is not gated on the cursor. A contact is a place
        // on the desktop rather than a claim on where the pointer happens to be, so
        // a far end that owns its cursor takes touch just the same — which is the
        // reverse of DIRECT, whose whole method is aiming an absolute pointer.
        final TouchMode next = wanted == TouchMode.TOUCH ? TouchMode.TOUCH
                : wanted == TouchMode.DIRECT && absolute ? TouchMode.DIRECT
                : TouchMode.TOUCHPAD;
        this.wanted = wanted;
        if (next == mode) {
            return mode;
        }
        // Both, not only the one being left: a mode that never saw a gesture
        // holds nothing, and asking is cheaper than knowing.
        touchpad.cancelAll(lastT);
        direct.cancelAll(lastT);
        touch.cancelAll();
        mode = next;
        touch.setActive(mode == TouchMode.TOUCH);
        return mode;
    }

    /**
     * Which end owns the pointer, from the same place the host learns it. Takes
     * the mode back to the touchpad where the answer was "theirs", and restores
     * the requested mode when it is handed back.
     */
    public TouchMode setAbsolute(boolean absolute) {
        this.absolute = absolute;
        return setMode(wanted);
    }

    /** The size of the surface, for both modes' slop, bands and edges. */
    public void setViewSize(int w, int h) {
        touchpad.setViewSize(w, h);
    }

    /** The far end changed its cursor's shape: only the touchpad listens. */
    public void remoteCursorChanged(long t) {
        touchpad.remoteCursorChanged(t);
    }

    /** Something outside the modes is holding a button: the touchpad's bump scroll. */
    public void setExternalButtonHeld(boolean held) {
        touchpad.setExternalButtonHeld(held);
    }

    /** Stop everything both modes can still be doing with no finger on the glass. */
    public void cancelAll(long t) {
        touchpad.cancelAll(t);
        direct.cancelAll(t);
        touch.cancelAll();
    }

    /**
     * vento: the session's touch channel changed state, as a {@code Contacts}
     * constant. Given to the strict mode, which closes what the channel can no
     * longer hold and remembers the state for its next finger; the other modes are
     * untouched, since neither of them sends a contact.
     */
    public void setTouchChannel(int state) {
        touch.setChannel(state);
    }

    /** vento: the strict mode, for the screen's readouts. */
    public StrictTouch touch() {
        return touch;
    }

    // ---- TouchRouter.Listener --------------------------------------------

    @Override
    public void touchBegan(int id, float x, float y, long t) {
        lastT = t;
        current().touchBegan(id, x, y, t);
    }

    @Override
    public void touchMoved(int id, float prevX, float prevY, float x, float y, long t) {
        current().touchMoved(id, prevX, prevY, x, y, t);
    }

    @Override
    public void touchEnded(int id, float prevX, float prevY, float x, float y, long t) {
        current().touchEnded(id, prevX, prevY, x, y, t);
    }

    @Override
    public void touchCancelled(long t) {
        lastT = t;
        current().touchCancelled(t);
    }

    private TouchRouter.Listener current() {
        return switch (mode) {
            case TOUCH -> touch;
            case DIRECT -> direct;
            case TOUCHPAD -> touchpad;
        };
    }
}