// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * Where {@link DirectTouch} puts the pointer: at a place, not by a distance.
 *
 * <p>It is a {@link MouseSink} and adds one thing to it, because that is all the
 * two touch modes really disagree about. A button the direct mode holds is the
 * same button the touchpad holds and the far end is told of it the same way, so
 * presses and releases come through {@link #mouseDown} and {@link #mouseUp} and
 * inherit everything the cursor driver does with them: the union of every
 * producer's mask, so that a finger's left button and the overlay's are two
 * claims on one button rather than one overwriting the other. What a finger on a
 * touchscreen names is a <em>location</em>, and that is the one thing
 * {@link MouseSink} has no equivalent of.
 *
 * <p>{@link #mouseMove} is inherited and deliberately unused here: running a
 * finger's motion through the touchpad's accumulator would reintroduce the drift
 * this mode exists to remove, and would drag the window along with it.
 *
 * <p>Positions are in <em>screen</em> px — the picture as drawn, which is
 * smaller than the display once an inset or the keyboard covers part of it.
 * Converting that to the desktop is the host's, since only the host owns a
 * viewport.
 */
public interface DirectSink extends MouseSink {

    /**
     * vento: the touch contact flags, spelled as FreeRDP's FREERDP_TOUCH_*
     * because the RDP backends take them as their own; a backend that is not
     * RDP has no touch channel and will never see them.
     */
    int TOUCH_DOWN = 0x01;
    int TOUCH_UP = 0x02;
    int TOUCH_MOTION = 0x04;
    int TOUCH_CANCEL = 0x08;

    /**
     * vento: one finger, asked of the far end as a touch rather than as the
     * pointer: RDP's touch channel gives a server that takes touch the scroll,
     * the drag, and the rubber-band of its own touch engine, which no
     * emulation of a mouse can reproduce. The position is screen px like
     * {@link #placeAt}'s; the answer is whether it went out as touch, and a
     * refusal is the mode's cue to fall back to the wheel. Defaulted false:
     * a host whose protocol has no touch never hears of it.
     */
    default boolean touch(int flags, int finger, float screenX, float screenY) {
        return false;
    }


    /**
     * The pointer is here. Nothing is pressed or released by this: the buttons a
     * finger holds are its own {@link #mouseDown} and {@link #mouseUp}, and this
     * is the aim they land with, which has to reach the far end first — a press
     * sent before the move would land wherever the pointer last was.
     *
     * <p>It does not move the window. That is the whole point of the mode, and
     * the reason this is not {@link MouseSink#mouseMove} arriving at the same
     * place by way of the cursor driver: the driver's own absolute placement
     * re-centres the view on the cursor, which is the touchpad's trick for
     * reaching past the edge of the screen and is exactly what a finger aimed at
     * a point it can already see does not want.
     */
    void placeAt(float screenX, float screenY);

    /**
     * The window moves under the fingers by this much, in screen px. Direct
     * touch has no cursor for the viewport to follow, so a desktop bigger than
     * the window would otherwise be unreachable beyond what happens to be on
     * screen: a third finger pans it deliberately, and the travel of a pinch
     * pans it as a matter of course. The touchpad's host ignores that same
     * travel because its window is busy following a cursor, which is a reason
     * that does not exist here.
     */
    default void panBy(float screenDx, float screenDy) {
    }

    /**
     * Whether there is anything to pan: false when the whole desktop already
     * fits the window, in which case a pair of fingers had better scroll the far
     * end than push at a picture that cannot move.
     */
    default boolean canPan() {
        return false;
    }

    /**
     * A finger landed here, before it presses anything: does a control of the
     * host's own claim the point? Answering true holds the button back, so that
     * the bands of {@link TapRegions} stay tappable in a mode whose every other
     * touch is a click. A finger that then travels is a drag after all, and this
     * end presses anyway: a band costs a tap, not a gesture, which is the same
     * bargain {@link TapRegions} strikes with the touchpad.
     */
    default boolean regionAt(float screenX, float screenY) {
        return false;
    }

    /**
     * A finger that {@link #regionAt} claimed has lifted without travelling, and
     * the host's control is due its activation. It said yes once already, so
     * this is that yes coming back due rather than a question.
     */
    default void regionTapped(float screenX, float screenY) {
    }
}