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
 * <p>Switching mid-gesture is not offered as a fall-through: everything a mode
 * holds is let go first, because a contact or button held by the mode being
 * left behind would otherwise be held by nobody at the far end.
 */
public final class TouchModes implements TouchRouter.Listener {

    public interface Listener {
        void modeChanged(TouchMode mode);
    }

    private final GestureRecognizer touchpad;
    private final RemoteTouch touch;
    private Listener listener;

    private TouchMode mode = TouchMode.TOUCH;
    private TouchMode wanted = TouchMode.TOUCH;
    private int active;

    public TouchModes(GestureRecognizer touchpad, RemoteTouch touch) {
        this.touchpad = touchpad;
        this.touch = touch;
        touch.setActive(true);
    }

    public void setListener(Listener l) {
        listener = l;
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
        this.wanted = wanted == null ? TouchMode.TOUCH : wanted;
        if (active == 0) {
            applyMode();
        }
        return mode;
    }

    private void applyMode() {
        if (wanted == mode) {
            return;
        }
        touchpad.cancelAll(0);
        touch.cancelAll(0);
        mode = wanted;
        touch.setActive(mode == TouchMode.TOUCH);
        if (listener != null) {
            listener.modeChanged(mode);
        }
    }

    /** The size of the surface, for the touchpad's slop, bands and edges. */
    public void setViewSize(int w, int h) {
        touchpad.setViewSize(w, h);
    }

    /** Which end owns the pointer, from the same place the host learns it. */
    public void setRelative(boolean relative) {
        touchpad.setRelative(relative);
    }

    /** The far end changed its cursor's shape: only the touchpad listens. */
    public void remoteCursorChanged(long t) {
        touchpad.remoteCursorChanged(t);
    }

    /** Something outside the modes is holding a button: the touchpad's bump scroll. */
    public void setExternalButtonHeld(boolean held) {
        touchpad.setExternalButtonHeld(held);
    }

    /** Stop everything the mode can still be doing with no finger on the glass. */
    public void cancelAll(long t) {
        touchpad.cancelAll(t);
        touch.cancelAll(t);
        active = 0;
        applyMode();
    }

    /**
     * The session's touch channel changed state, as a {@code Contacts}
     * constant. Given to the strict mode, which closes what the channel can no
     * longer hold and remembers the state for its next finger.
     */
    public void setTouchChannel(int state) {
        touch.setChannel(state);
    }

    /** The remote multitouch setting, applied to the RT mode. */
    public void setRemoteMultitouch(boolean on) {
        touch.setRemoteMultitouch(on);
    }

    /** The strict mode, for the screen's readouts. */
    public StrictTouch touch() {
        return touch.strict();
    }

    /** The RT mode, for the host's readouts and tests. */
    public RemoteTouch remoteTouch() {
        return touch;
    }

    /** The touchpad mode, for the host's readouts and tests. */
    public GestureRecognizer touchpad() {
        return touchpad;
    }

    // ---- TouchRouter.Listener --------------------------------------------

    @Override
    public void touchBegan(int id, float x, float y, long t) {
        if (active == 0) {
            applyMode();
        }
        active++;
        current().touchBegan(id, x, y, t);
    }

    @Override
    public void touchMoved(int id, float prevX, float prevY, float x, float y, long t) {
        current().touchMoved(id, prevX, prevY, x, y, t);
    }

    @Override
    public void touchEnded(int id, float prevX, float prevY, float x, float y, long t) {
        current().touchEnded(id, prevX, prevY, x, y, t);
        if (active > 0) {
            active--;
        }
        if (active == 0) {
            applyMode();
        }
    }

    @Override
    public void touchCancelled(long t) {
        current().touchCancelled(t);
        active = 0;
        applyMode();
    }

    private TouchRouter.Listener current() {
        return mode == TouchMode.TOUCHPAD ? touchpad : touch;
    }
}
