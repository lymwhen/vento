// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The model behind the marks a click leaves: what counts as a click, where it
 * happened, and how long it is remembered.
 *
 * <p>Nothing about drawing is tested here, and that is the point of keeping the
 * two apart: the ink needs a canvas and an instrument, this needs a clock.
 */
public class PointerEffectsTest {

    private static final long T0 = 1_000_000L;

    @Test
    public void theThreeButtonsAClickCanBeMadeOfAreRemembered() {
        for (Button b : new Button[]{Button.LEFT, Button.RIGHT, Button.MIDDLE}) {
            final PointerEffects effects = new PointerEffects();
            effects.press(b.mask(), 10, 20, T0);
            assertEquals(b.toString(), 1, effects.active(T0));
            assertEquals(b.mask(), effects.buttonsAt(0));
            assertEquals(10.0f, effects.xAt(0), 0.0f);
            assertEquals(20.0f, effects.yAt(0), 0.0f);
        }
    }

    /**
     * The wheel's four are an axis reported as a press, and a scroll is not a
     * click: a page scrolled by hand would otherwise leave a trail of marks down
     * the side of the screen.
     */
    @Test
    public void aWheelStepIsNotAClick() {
        final PointerEffects effects = new PointerEffects();
        for (Button b : new Button[]{Button.WHEEL_UP, Button.WHEEL_DOWN,
                Button.WHEEL_LEFT, Button.WHEEL_RIGHT}) {
            effects.press(b.mask(), 1, 1, T0);
        }
        assertEquals(0, effects.active(T0));
    }

    @Test
    public void theSideButtonsAreNotClicksEither() {
        final PointerEffects effects = new PointerEffects();
        effects.press(Button.BACK.mask() | Button.FORWARD.mask(), 1, 1, T0);
        assertEquals(0, effects.active(T0));
    }

    /** A chord is one mark in two colours, not two marks at one place. */
    @Test
    public void aChordIsOneMarkCarryingBothButtons() {
        final PointerEffects effects = new PointerEffects();
        effects.press(Button.LEFT.mask() | Button.RIGHT.mask(), 40, 50, T0);

        assertEquals(1, effects.active(T0));
        assertEquals(Button.LEFT.mask() | Button.RIGHT.mask(), effects.buttonsAt(0));
    }

    @Test
    public void aMarkGrowsOutAndThenIsGone() {
        final PointerEffects effects = new PointerEffects();
        effects.press(Button.LEFT.mask(), 0, 0, T0);

        assertEquals(0.0f, effects.progressAt(0, T0), 1e-6f);
        assertEquals(0.5f, effects.progressAt(0, T0 + PointerEffects.DURATION_NANOS / 2), 1e-4f);
        assertEquals(1.0f, effects.progressAt(0, T0 + PointerEffects.DURATION_NANOS), 1e-6f);
        assertEquals("collected once it is done", 0, effects.active(T0 + PointerEffects.DURATION_NANOS));
    }

    /** A frame that arrives late must not draw a ripple shrinking back inwards. */
    @Test
    public void theProgressIsClippedAtBothEnds() {
        final PointerEffects effects = new PointerEffects();
        effects.press(Button.LEFT.mask(), 0, 0, T0);

        assertEquals(0.0f, effects.progressAt(0, T0 - 9_000_000L), 1e-6f);
        assertEquals(1.0f, effects.progressAt(0, T0 + 9_000_000_000L), 1e-6f);
        assertEquals(1.0f, effects.progressAt(3, T0), 1e-6f); // an empty slot is a finished one
    }

    @Test
    public void aMarkIsRememberedUntilItIsDoneAndNoLonger() {
        final PointerEffects effects = new PointerEffects();
        effects.press(Button.LEFT.mask(), 0, 0, T0);

        assertEquals("still there a third of the way out", 1,
                effects.active(T0 + PointerEffects.DURATION_NANOS / 3));
        assertEquals(0, effects.active(T0 + PointerEffects.DURATION_NANOS));
    }

    /**
     * The slots are few and the marks are short-lived, so what happens when they
     * overlap is what a user sees: the one that had already faded furthest is the
     * one that goes, which is the one nobody would have missed yet anyway.
     */
    @Test
    public void moreClicksThanSlotsEvictTheOldest() {
        final PointerEffects effects = new PointerEffects();
        for (int i = 0; i < PointerEffects.MAX_ACTIVE; i++) {
            effects.press(Button.LEFT.mask(), i, 0, T0 + i * 1_000L);
        }
        assertEquals(PointerEffects.MAX_ACTIVE, effects.active(T0));

        effects.press(Button.LEFT.mask(), 99, 0, T0 + 4_000L);

        assertEquals("no room was made by dropping the newest", PointerEffects.MAX_ACTIVE,
                effects.active(T0 + 4_000L));
        assertFalse("the mark that had been fading longest is gone", seen(effects, 0));
        for (int i = 1; i < PointerEffects.MAX_ACTIVE; i++) {
            assertTrue("and every mark younger than it is still there: " + i, seen(effects, i));
        }
        assertTrue("the new mark is one of them", seen(effects, 99));
    }

    private static boolean seen(PointerEffects effects, float x) {
        for (int i = 0; i < PointerEffects.MAX_ACTIVE; i++) {
            if (effects.xAt(i) == x) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void clearingForgetsEverything() {
        final PointerEffects effects = new PointerEffects();
        effects.press(Button.LEFT.mask(), 0, 0, T0);
        effects.press(Button.RIGHT.mask(), 0, 0, T0 + 10L);
        effects.clear();

        assertEquals(0, effects.active(T0 + 20L));
    }

    /** A session that stops being drawn must not leave a mark that never finished. */
    @Test
    public void anUnwatchedMarkExpiresOnItsOwn() {
        final PointerEffects effects = new PointerEffects();
        effects.press(Button.LEFT.mask(), 0, 0, T0);
        // Nothing asks again until long after it would have been drawn.
        assertEquals(0, effects.active(T0 + PointerEffects.DURATION_NANOS * 4));
    }
}