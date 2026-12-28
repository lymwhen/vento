// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * Which touch mode the screen is in, and the one {@link TouchRouter.Listener}
 * the router is built on.
 *
 * <p>{@link TouchRouter} is built on a single listener, which is what lets it
 * keep one pointer table and hand the same per-pointer stream to whoever is
 * listening. Modes live behind here so that adding another one later does not
 * mean a second listener counting fingers for itself; exactly one mode is fed
 * at a time.
 *
 * <p>ToRDP ships only {@link TouchMode#TOUCH}, the strict RDPEI channel. The
 * dispatcher is kept so future modes can be added beside it.
 *
 * <p>Switching mid-gesture is not offered as a fall-through: everything a mode
 * holds is let go first, because a contact or button held by the mode being
 * left behind would otherwise be held by nobody at the far end.
 */
public final class TouchModes implements TouchRouter.Listener {

    /** vento: the strict touch channel, which wants nothing to do with the cursor. */
    private final StrictTouch touch;

    private TouchMode mode = TouchMode.TOUCH;
    private TouchMode wanted = TouchMode.TOUCH;

    public TouchModes(StrictTouch touch) {
        this.touch = touch;
        touch.setActive(true);
    }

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
     * @return the mode now in force
     */
    public TouchMode setMode(TouchMode wanted) {
        this.wanted = wanted;
        final TouchMode next = wanted == null ? TouchMode.TOUCH : wanted;
        if (next == mode) {
            return mode;
        }
        touch.cancelAll();
        mode = next;
        touch.setActive(mode == TouchMode.TOUCH);
        return mode;
    }

    /** The size of the surface, for future modes' slop, bands and edges. */
    public void setViewSize(int w, int h) {
    }

    /** Stop everything the mode can still be doing with no finger on the glass. */
    public void cancelAll(long t) {
        touch.cancelAll();
    }

    /**
     * vento: the session's touch channel changed state, as a {@code Contacts}
     * constant. Given to the strict mode, which closes what the channel can no
     * longer hold and remembers the state for its next finger.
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
        current().touchCancelled(t);
    }

    private TouchRouter.Listener current() {
        return touch;
    }
}
