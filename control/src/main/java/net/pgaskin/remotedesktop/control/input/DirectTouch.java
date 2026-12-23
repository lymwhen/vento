// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import java.util.Arrays;

/**
 * The direct-touch mode: the glass is the desktop, and a finger acts at the
 * point it landed.
 *
 * <p>{@code ARCHITECTURE.md} §1.5 is the touchpad this replaces, and §1.11 the
 * original's only absolute path (a stylus, which this client does not implement).
 * What a finger does here, by how many there are:
 *
 * <ol>
 *   <li><b>One, tapped.</b> The pointer is aimed at the landing point on the way
 *       down — a press needs its aim to arrive first, whatever else is true — and
 *       the click is a left down and up on the way <em>up</em>, before the finger
 *       has been able to mean anything else. vento: the press used to go out on
 *       the landing itself, which the touch-first drag below cannot afford: a
 *       finger that travels is about to scroll, and a left button it left behind
 *       would drag the desktop along.</li>
 *
 *   <li><b>One, moved.</b> Past the slop the finger becomes a touch, not a drag of
 *       the pointer: {@link DirectSink#touch} is asked for a {@code DOWN} at the
 *       point it broke out of, and every following frame is a {@code MOTION}, the
 *       release a {@code UP}. A server that negotiated the RDP touch channel drives
 *       its own engine from that — the scroll, the rubber band, the flick — which
 *       no emulation through the mouse can reproduce. A server that refused the
 *       channel (or a protocol that has none) answers the first request false, and
 *       the finger becomes a wheel instead: travel at {@link
 *       Config#scrollStepPx}, geared the same way as a pair's scroll and turned the
 *       same way, so one setting is the whole scroll direction of the mode. What it
 *       is never is a left button held and walked: nothing in this mode drags with
 *       the left.</li>
 *
 *   <li><b>One, held.</b> Past {@link Config#longPressMs} without having moved, the
 *       finger presses the right button and holds it. A finger that travels after
 *       that drags with the right button, which is the mode's deliberate mouse
 *       drag — the title-bar grab and the like — and it is available precisely
 *       because the hold made the intention a drag's rather than a tap's. The
 *       alternative — releasing and reporting nothing — would answer a hold already
 *       half a second old by doing precisely what a tap does.</li>
 *
 *   <li><b>Two.</b> Pinch and scroll, by the same rules as the touchpad's. See
 *       {@link TwoFinger} for what differs and why. A finger riding the touch
 *       channel when the pair forms is cancelled there first: a contact left
 *       down at the far end outlives the gesture that opened it.</li>
 *
 *   <li><b>Three.</b> The picture slides under the fingers. The touchpad pans by
 *       walking its cursor to an edge and letting the window follow it, and by
 *       the pan half of a pinch; this mode never moves the window for a pointer,
 *       so a desktop larger than the screen would otherwise have parts that no
 *       touch can reach. Three fingers are the pan and not a middle click, which
 *       is the one place the two modes disagree about what a finger count means:
 *       the middle button is on the mouse overlay, and the pan is not.</li>
 * </ol>
 *
 * <p>A gesture belongs to however many fingers it started with. A pair breaking
 * up does not hand the survivor a drag, and a third finger does not join a pair
 * that is mid-pinch: the buttons go up and the glass is inert until it is clear.
 * A finger that has been riding along with a pinch is not aiming at anything, and
 * the whole point of this mode is that where the finger is is what happens.
 *
 * <p>A control of the host's that lives in a band of the glass keeps its band
 * without costing it its gestures: {@link DirectSink#regionAt} is asked before
 * anything is pressed, a claimed finger presses nothing, and if it travels out of
 * the claim it presses then. So a band holds a tap rather than swallowing a drag,
 * which is the same bargain {@link TapRegions} strikes in the touchpad for the
 * same reason.
 *
 * <p>The model only: no Android API, nothing drawn, no clock but the caller's. It
 * runs under the harness's virtual time like the rest of the stack, and what it
 * reports is a sequence of {@link DirectSink} calls, which is where a host puts
 * its ripple and its haptics.
 */
public final class DirectTouch implements TouchRouter.Listener {

    /** How many fingers this mode gives a meaning to. A fourth changes nothing. */
    private static final int TRACKED = 3;

    private final Config cfg;
    private final DirectSink sink;
    private final Scheduler handler;
    private final TwoFinger twoFinger;

    // vento: the fallback wheel of a single travelling finger. Its own
    // accumulator, because the pair's carries a remainder from wherever the
    // finger that joined it left off, and a one-finger scroll starts owing nothing.
    private final WheelSteps dragWheel;

    // The fingers on the glass, oldest first: the one that presses, its pair, and
    // the third that turns the pair into a pan. Linear scan; there are three.
    private final int[] ids = {-1, -1, -1};
    private final float[] curX = new float[TRACKED], curY = new float[TRACKED];
    private final float[] downX = new float[TRACKED], downY = new float[TRACKED];
    private int count;

    // The one finger that owns the buttons, which is the first one down, and where it
    // landed: a band is aimed at a place, and a tap that drifted two pixels is still
    // a tap on that place.
    private int pressId = -1;
    private float pressX, pressY;
    private Button held;      // what this mode has down at the far end, or null
    private boolean dragged;  // past the slop, so it is not a tap anymore
    private boolean claimed;  // the point belongs to one of the host's controls
    private Runnable pendingLongPress;

    // vento: the travelling finger's two possible lives. `touching` is the
    // finger riding the touch channel, `scrolling` the same finger refused onto
    // the wheel, `touchId` the contact the channel has open. At most one of the
    // two, never both.
    private boolean touching;
    private boolean scrolling;
    private int touchId = -1;

    private boolean panning;  // three fingers are moving the picture
    private float panX, panY; // their midpoint, as of the last frame

    /**
     * @param sink     where the pointer goes, what it holds, where fingers go as
     *                 touch, and what a third finger moves
     * @param zoomSink the host's zoom, or {@code null} where it has none
     * @param handler  the clock the long press is timed on
     */
    public DirectTouch(Config cfg, DirectSink sink, ZoomSink zoomSink, Scheduler handler) {
        this.cfg = cfg;
        this.sink = sink;
        this.handler = handler;
        // The wheel steps go out through the sink, which is a MouseSink precisely
        // so that they can: a scroll's click and a tap's are claims on the same
        // buttons, and the host keeps them apart the way it keeps the overlay's
        // apart, with its own source.
        this.twoFinger = new TwoFinger(cfg, sink, new WheelSteps(sink), zoomSink);
        this.dragWheel = new WheelSteps(sink);
    }

    // ---- readouts (HUD and tests) -----------------------------------------

    /** The button this mode is holding at the far end, or null. */
    public Button heldButton() {
        return held;
    }

    /** The finger that owns the buttons, or -1. */
    public int activePointer() {
        return pressId;
    }

    /** vento: whether a finger is riding the touch channel right now. */
    public boolean touching() {
        return touching;
    }

    /** Fingers on the glass, as this mode counts them (capped at {@link #TRACKED}). */
    public int fingerCount() {
        return count;
    }

    /** What a pair has become: pinch, scroll, or not yet decided. */
    public TwoFinger.Mode mode() {
        return twoFinger.mode();
    }

    /** Whether three fingers are moving the picture. */
    public boolean panning() {
        return panning;
    }


    // ---- TouchRouter.Listener ---------------------------------------------

    @Override
    public void touchBegan(int id, float x, float y, long t) {
        if (count == TRACKED) {
            return; // a fourth finger adds nothing this mode can act on
        }
        final int slot = count++;
        ids[slot] = id;
        curX[slot] = downX[slot] = x;
        curY[slot] = downY[slot] = y;

        if (count == 1) {
            pressId = id;
            pressX = x;
            pressY = y;
            dragged = false;
            claimed = sink.regionAt(x, y);
            // Aim first, whatever comes of it: the far end takes the position of a
            // click from wherever its pointer is, and this end has to have said
            // where before it says what. vento: the click itself is lift()'s now,
            // so that a finger that travels can turn into touch instead.
            sink.placeAt(x, y);
            if (claimed) {
                return; // a band costs a tap, and this is not yet one
            }
            armLongPress();
        } else if (count == 2) {
            // The pair owns the glass now. A finger riding the touch channel is
            // put back first, and the finger holding a button lets go rather than
            // dragging a context menu through a zoom: this mode has no chords,
            // because a chord of two absolute points is two positions and the
            // pointer has one.
            cancelTouch();
            endPress();
            pressId = -1;
            claimed = false;
            dragged = false;
            endDragWheel();
            twoFinger.began(curX[0], curY[0], x, y);
        } else {
            // A third finger. Whatever the pair had decided is over, and what
            // follows is the pan.
            twoFinger.ended();
            panning = true;
            centre();
        }
    }

    @Override
    public void touchMoved(int id, float prevX, float prevY, float x, float y, long t) {
        final int slot = slotOf(id);
        if (slot < 0) {
            return; // not one of the three this mode is tracking
        }
        curX[slot] = x;
        curY[slot] = y;

        if (panning) {
            final float mx = (curX[0] + curX[1] + curX[2]) / 3.0f;
            final float my = (curY[0] + curY[1] + curY[2]) / 3.0f;
            sink.panBy(mx - panX, my - panY);
            panX = mx;
            panY = my;
        } else if (count == 2) {
            twoFinger.moved(slot, x, y);
        } else if (id == pressId) {
            move(id, slot, prevX, prevY, x, y);
        }
    }

    @Override
    public void touchEnded(int id, float prevX, float prevY, float x, float y, long t) {
        final int slot = slotOf(id);
        if (slot < 0) {
            return;
        }
        final boolean multi = panning || count >= 2;
        remove(slot);

        if (multi) {
            // A multi-finger gesture does not degrade into a one-finger drag: the
            // finger left on the glass has been riding a pinch rather than aiming,
            // and a press from it would be one nobody made. It goes inert until the
            // glass clears, which is what the count dropping to zero says.
            twoFinger.ended();
            panning = false;
            cancelTouch();
            endPress();
            claimed = false;
            endDragWheel();
            return;
        }
        lift(id, x, y);
    }

    @Override
    public void touchCancelled(long t) {
        // Nothing is reported: a cancelled stream is a tap that never happened, and
        // a band claimed by a finger the screen took away from is not a control the
        // user asked for. The button still goes up, and a finger in the touch
        // channel still has to be taken out of it, which is all the far end cares.
        cancelTouch();
        endPress();
        twoFinger.ended();
        panning = false;
        endDragWheel();
        reset();
    }

    /**
     * Nothing held, nothing timed, nothing on the glass: for a session leaving the
     * screen, where a finger down at that moment never gets its up. A button left
     * down here is held at the far end for as long as the session lives, and a
     * contact left down there is a finger nobody is touching, which is worse than
     * a release nobody asked for.
     */
    public void cancelAll(long t) {
        touchCancelled(t);
    }

    // ---- one finger --------------------------------------------------------

    /**
     * The same finger, somewhere else. A claimed band that the finger has left is
     * no longer a claim, and becomes the press it was going to be. Any other
     * finger past the slop stops being a tap and starts being a touch, or — where
     * the session cannot take touch — the wheel.
     */
    private void move(int id, int slot, float prevX, float prevY, float x, float y) {
        if (touching) {
            // The stroke the channel took: every frame from the one that opened
            // it is a motion, and the deciding frame already sent its own.
            sink.touch(DirectSink.TOUCH_MOTION, id, x, y);
            return;
        }
        if (scrolling) {
            sink.placeAt(x, y);
            final float sign = scrollSign();
            dragWheel.add((x - prevX) * sign, (y - prevY) * sign, cfg.scrollStepPx());
            return;
        }
        if (!dragged && pastSlop(x, y)) {
            dragged = true;
            // Moving says it is a drag and not a hold. The timer is cancelled
            // rather than disowned, so a finger that sweeps off and then rests
            // does not become a right click over whatever it stopped on.
            cancelLongPress();
            if (claimed) {
                claimed = false;
                sink.placeAt(x, y);
                press(Button.LEFT);
                return; // the press has already gone to where the finger is
            }
            if (held == null && pressId == id) {
                // vento: the finger left the point it aimed at, and is not
                // holding a button: it becomes a touch where the session can
                // take one, and the wheel where it cannot. Either answer is
                // final for the stroke — the channel is asked once — and the
                // frame that decides it sends nothing further, the event that
                // opens the life already carries the position it opened it at.
                touching = sink.touch(DirectSink.TOUCH_DOWN, id, x, y);
                if (touching) {
                    touchId = id;
                    return;
                }
                scrolling = true;
                dragWheel.reset();
                // The whole stroke counts from where the finger landed, not
                // just the part past the slop: the slop is a verdict about what
                // the finger means, not a dead zone the scroll pays for.
                sink.placeAt(x, y); // the wheel scrolls what the pointer is over
                final float sign = scrollSign();
                dragWheel.add((x - downX[slot]) * sign, (y - downY[slot]) * sign,
                        cfg.scrollStepPx());
                return;
            }
        }
        if (held != null) {
            // The right button dragged by a hold, and the band's left one. These
            // are the mode's mouse drags, and the only ones.
            sink.placeAt(x, y);
        }
    }

    /** The last finger has lifted: the touch goes up, the tap goes out, or the band is activated. */
    private void lift(int id, float x, float y) {
        cancelLongPress();
        if (touching) {
            // vento: the release the channel was opened for. No mouse anything
            // after it: the finger was a touch from its first motion onwards, and
            // the far end's own engine knows what to do with the pair of it.
            sink.touch(DirectSink.TOUCH_UP, touchId, x, y);
            touching = false;
            touchId = -1;
        } else if (scrolling) {
            scrolling = false;
            dragWheel.reset();
        } else if (held != null) {
            endPress();
        } else if (claimed) {
            // The tap the claim was held for, at the point the finger landed rather
            // than where it left, which is what was aimed: the same rule
            // TapRegions#regionTapped is offered at in the touchpad.
            sink.regionTapped(pressX, pressY);
        } else if (!dragged && pressId == id) {
            // vento: the click of a tap, on the way up rather than on the way
            // down: the aim has been where it landed since the finger was, and
            // by now nothing has claimed the finger for a scroll instead. The
            // pressId test is the mode's old inertness surviving a pair: a
            // finger that was part of one does not click when the other leaves.
            sink.mouseDown(Button.LEFT.mask());
            sink.mouseUp(Button.LEFT.mask());
        }
        clearPress();
    }

    /** The first finger's ownership of the buttons, ended. */
    private void clearPress() {
        pressId = -1;
        pressX = 0;
        pressY = 0;
        claimed = false;
        dragged = false;
    }

    private void press(Button button) {
        sink.mouseDown(button.mask());
        held = button;
    }

    /** Let go of what is held, reporting nothing: the host sees the button go up. */
    private void endPress() {
        cancelLongPress();
        if (held != null) {
            sink.mouseUp(held.mask());
            held = null;
        }
    }

    /** The hold has come due: the right button goes down at the point it holds. */
    private void longPress() {
        pendingLongPress = null;
        if (count != 1 || held != null || dragged || claimed) {
            return;
        }
        // vento: was a swap from a left that had been down since the landing; the
        // landing presses nothing now, so the hold is the press — and nothing was
        // ever clicked with the left in between all the same.
        sink.mouseDown(Button.RIGHT.mask());
        held = Button.RIGHT;
    }

    private void armLongPress() {
        if (!cfg.longPressRight || cfg.longPressMs <= 0) {
            return;
        }
        final Runnable task = this::longPress;
        pendingLongPress = task;
        handler.postDelayed(task, cfg.longPressMs);
    }

    private void cancelLongPress() {
        if (pendingLongPress != null) {
            handler.removeCallbacks(pendingLongPress);
            pendingLongPress = null;
        }
    }

    // ---- the travelling finger's two lives (vento) --------------------------

    /**
     * The direction the glass gives the wheel: a pair of fingers rolled upward
     * scrolls the page down, and a single one does the same thing — the one
     * setting {@link Config#twoFingerNatural} for the whole of it.
     */
    private float scrollSign() {
        return cfg.twoFingerNatural ? -1.0f : 1.0f;
    }

    /** The live touch contact, if there is one, taken out of the channel. */
    private void cancelTouch() {
        if (!touching) {
            return;
        }
        final int slot = slotOf(touchId);
        sink.touch(DirectSink.TOUCH_CANCEL, touchId,
                slot < 0 ? pressX : curX[slot], slot < 0 ? pressY : curY[slot]);
        touching = false;
        touchId = -1;
    }

    private void endDragWheel() {
        scrolling = false;
        dragWheel.reset();
    }

    /**
     * Per axis, as the touchpad's is: a finger rolling forward as it presses has
     * not gone sideways. The path test the touchpad also has is not repeated
     * here, because there a creep was a way of losing a click and here the click
     * is decided on the way up, and the only thing at stake is whether the finger
     * meant to go somewhere.
     */
    private boolean pastSlop(float x, float y) {
        final int at = slotOf(pressId);
        if (at < 0) {
            return false;
        }
        return Math.abs(x - downX[at]) >= cfg.moveThresholdPx
                || Math.abs(y - downY[at]) >= cfg.moveThresholdPx;
    }

    // ---- the fingers -------------------------------------------------------

    private void reset() {
        count = 0;
        Arrays.fill(ids, -1);
        pressId = -1;
        pressX = 0;
        pressY = 0;
        held = null;
        dragged = false;
        claimed = false;
        touching = false;
        touchId = -1;
        scrolling = false;
        panning = false;
        cancelLongPress();
    }

    /** The three fingers' midpoint, which is what a pan is measured from. */
    private void centre() {
        float mx = 0, my = 0;
        for (int i = 0; i < TRACKED; i++) {
            mx += curX[i];
            my += curY[i];
        }
        panX = mx / TRACKED;
        panY = my / TRACKED;
    }

    private int slotOf(int finger) {
        for (int i = 0; i < count && i < TRACKED; i++) {
            if (ids[i] == finger) {
                return i;
            }
        }
        return -1;
    }

    private void remove(int slot) {
        // Oldest first is the order the pair and the pan read, so closing the gap
        // by shifting the rest down keeps that meaning.
        for (int i = slot; i < count - 1; i++) {
            ids[i] = ids[i + 1];
            curX[i] = curX[i + 1];
            curY[i] = curY[i + 1];
            downX[i] = downX[i + 1];
            downY[i] = downY[i + 1];
        }
        count--;
        ids[count] = -1;
    }
}
