// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;

import net.pgaskin.remotedesktop.control.harness.Harness;

import org.junit.Test;

import java.util.List;

/**
 * The touchpad's answer to a finger held in one place, which the original has
 * none of: RealVNC makes every one-finger tap a left click however long the
 * finger sat there, and reaches the right button only with two of them.
 *
 * <p>The change is deliberately not a timer. The touchpad decides what a gesture
 * <em>was</em> when the last finger leaves the glass — that is what lets one
 * mechanism make a click, a double click and a tap-then-drag at once
 * ({@code ARCHITECTURE.md} §1.4) — so a hold is answered at the same moment, from
 * how long the finger had been down. Direct touch has no such luxury: it presses
 * on the way down, and so has to take the button back and swap it
 * ({@link DirectTouchTest}).
 */
public class TouchpadLongPressTest {

    private static List<String> buttonsOf(Harness h, long holdMs) {
        h.down(0, 600, 540);
        h.advance(holdMs);
        h.up(0);
        h.advance(1_000); // the click window, so the release is in the log too
        return h.buttonEvents();
    }

    @Test
    public void holdingAPlaceMeansTheRightButton() {
        final Harness h = Harness.improved();
        assertEquals(List.of("down RIGHT", "up RIGHT"), buttonsOf(h, h.cfg.longPressMs));
    }

    @Test
    public void aQuickTapIsStillTheLeftOne() {
        final Harness h = Harness.improved();
        assertEquals(List.of("down LEFT", "up LEFT"), buttonsOf(h, 100));
    }

    /** The threshold is the setting's, and it is a reach rather than a crossing of it. */
    @Test
    public void theThresholdIsTheOneTheUserSet() {
        // A fresh screen for each, so that one answer is not read as the other's.
        final Harness h = Harness.improved();
        h.cfg.longPressMs = 1_000;
        assertEquals(List.of("down LEFT", "up LEFT"), buttonsOf(h, 600));

        final Harness slow = Harness.improved();
        slow.cfg.longPressMs = 1_000;
        assertEquals(List.of("down RIGHT", "up RIGHT"), buttonsOf(slow, 1_000));
    }

    /**
     * A finger that sat a while and then went somewhere was dragging, and a drag
     * clicks nothing in either mode. Without this the precision the touchpad is for
     * — a slow creep to a target, then a press — would turn into a context menu.
     */
    @Test
    public void aHoldThatTurnsIntoADragClicksNothingAtAll() {
        final Harness h = Harness.improved();
        h.down(0, 600, 540);
        h.advance(h.cfg.longPressMs + 200);
        h.move(0, 600 + 300, 540);
        h.up(0);
        h.advance(1_000);

        assertEquals(List.of(), h.buttonEvents());
    }

    @Test
    public void theGestureCanBeTurnedOff() {
        final Harness h = Harness.improved();
        h.cfg.longPressRight = false;
        assertEquals(List.of("down LEFT", "up LEFT"), buttonsOf(h, 4 * h.cfg.longPressMs));
    }

    /**
     * The preset that reproduces the original reproduces it here too: the port is
     * what is being compared against, and a fork behaviour that could not be
     * switched off would make the comparison impossible.
     */
    @Test
    public void theFaithfulPresetHoldsNoSuchGesture() {
        final Harness h = Harness.faithful();
        assertEquals(List.of("down LEFT", "up LEFT"), buttonsOf(h, 2_000));
    }

    /** Two fingers have always meant right, and still do, however long they sat. */
    @Test
    public void twoFingersAreUnchanged() {
        for (long hold : new long[]{50, 2_000}) {
            final Harness h = Harness.improved();
            h.down(0, 600, 540);
            h.down(1, 700, 540);
            h.advance(hold);
            h.up(0);
            h.up(1);
            h.advance(1_000);

            assertEquals(String.valueOf(hold), List.of("down RIGHT", "up RIGHT"),
                    h.buttonEvents());
        }
    }

    /**
     * A band of the screen that the host wants keeps the tap, long hold or not: the
     * order the two are tried in is the order the original has them in, and the
     * click is what loses.
     */
    @Test
    public void aTapRegionStillComesFirst() {
        final Harness h = Harness.improved().withRegions(TapRegions.standard());
        // The bottom band, which is the keyboard's: 19/22 of 1080 is 933.
        h.down(0, 400, 1000);
        h.advance(2_000);
        h.up(0);
        h.advance(1_000);

        assertEquals(List.of("region keyboard 400,1000"),
                Harness.only(h.regionTaps, "region "));
        assertEquals(List.of(), h.buttonEvents());
    }

    /**
     * Three fingers mean the middle button, however long they sit: the hold is a
     * substitute for the one finger's left click, not a new gesture that has to be
     * told apart from the counts the original already answers to.
     */
    @Test
    public void threeFingersStillMeanTheMiddleButton() {
        final Harness h = Harness.improved();
        h.down(0, 600, 540);
        h.down(1, 700, 540);
        h.down(2, 800, 540);
        h.advance(2_000);
        h.up(0);
        h.up(1);
        h.up(2);
        h.advance(1_000);

        assertEquals(List.of("down MIDDLE", "up MIDDLE"), h.buttonEvents());
    }
}