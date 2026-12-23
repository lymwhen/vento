// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.harness.DirectHarness;
import net.pgaskin.remotedesktop.control.harness.Harness;

import org.junit.Test;

/**
 * The three numbers a user can turn on the touchpad: how far the pointer goes for
 * a finger, how much of that keeps going after the finger is gone, and how far a
 * pair of fingers scrolls.
 *
 * <p>The reason the first is worth having at all is the second: the original's
 * response is a curve on jerk plus a glide, so "the pointer is slow" and "the
 * pointer runs away from me" are the same complaint heard from two ends, and they
 * need separate answers. These tests are the proof that they got them.
 */
public class InputGainsTest {

    /** The same drag, twice: once as the port has it, once as the setting turns it. */
    private static double dragDistance(float padSpeed, float momentum) {
        final Harness h = Harness.improved();
        h.cfg.padSpeed = padSpeed;
        h.cfg.padMomentum = momentum;
        h.pause(true);
        h.down(0, 600, 540);
        for (int i = 1; i <= 10; i++) {
            h.move(0, 600 + i * 20f, 540);
        }
        final double atLift = h.cursor.x();
        h.pause(false);
        h.up(0);
        h.advance(1_000);
        return h.cursor.x() - atLift;
    }

    @Test
    public void aFingerGoesAsFarAsTheSettingSays() {
        final Harness h = Harness.improved();
        h.down(0, 600, 540);
        for (int i = 1; i <= 10; i++) {
            h.move(0, 600 + i * 20f, 540);
        }
        final double plain = h.cursor.x();

        final Harness fast = Harness.improved();
        fast.cfg.padSpeed = 2.0f;
        fast.down(0, 600, 540);
        for (int i = 1; i <= 10; i++) {
            fast.move(0, 600 + i * 20f, 540);
        }
        final double doubled = fast.cursor.x();

        // The same desktop, the same start, the same frames: the whole travel is a
        // proportion of the finger's, and nothing about the curve changes with it.
        assertEquals(2.0, (doubled - 1280.0) / (plain - 1280.0), 1e-5);
    }

    /**
     * The original's lift-off behaviour, which is what a user means when they say
     * the pointer travels further than the finger did: a flick at the end of a
     * stroke keeps going. It follows the same gain as the finger, and has its own
     * on top.
     */
    @Test
    public void aFlickGlidesAndTheGlideHasItsOwnNumber() {
        assertTrue("the original glides", dragDistance(1.0f, 1.0f) > 100);
        assertEquals("half as far", dragDistance(1.0f, 1.0f) / 2.0,
                dragDistance(1.0f, 0.5f), 1.0);
        assertEquals("and none at all", 0.0, dragDistance(1.0f, 0.0f), 0.5);
    }

    /** The glide is pointer motion, so the speed setting carries it too. */
    @Test
    public void thePointerSpeedCarriesTheGlideWithIt() {
        assertEquals(dragDistance(1.0f, 1.0f) * 2.0, dragDistance(2.0f, 1.0f), 1.0);
    }

    /**
     * A physical mouse is not a finger. Its gain is {@code mouseSpeed}, applied in
     * its own file, and the touchpad's numbers must not reach it: the two are
     * adjustable separately because they are used at the same time by different
     * hands.
     */
    @Test
    public void theTouchpadGainsDoNotTouchAPhysicalMouse() {
        final Harness plain = Harness.improved().withMouse();
        final Harness tuned = Harness.improved().withMouse();
        tuned.cfg.padSpeed = 3.0f;
        tuned.cfg.padMomentum = 0.0f;

        for (Harness h : new Harness[]{plain, tuned}) {
            h.physicalMouse.motion(100, 0);
            h.advance(200);
        }
        assertEquals("the same mouse, the same distance",
                plain.cursor.x(), tuned.cursor.x(), 1e-6);
    }

    // ---- the scroll --------------------------------------------------------

    private static int wheelSteps(float scrollSpeed, boolean direct) {
        final Harness h = Harness.improved();
        h.cfg.scrollSpeed = scrollSpeed;
        h.down(0, 900, 500);
        h.down(1, 1100, 500);
        for (int i = 1; i <= 10; i++) {
            h.move(0, 900, 500 - i * 10f, 1, 1100, 500 - i * 10f);
        }
        h.up(0);
        h.up(1);
        return Harness.count(h.mouse, "down WHEEL_DOWN"); // vento: fingers up = content up = wheel down
    }

    /**
     * 100 px of midpoint travel, at 8 px a click by default: 12 clicks and a
     * remainder carried. Twice the speed is 25, not 24, because the remainder is
     * still carried rather than doubled away — which is the whole reason the
     * setting scales the travel instead of rounding the step.
     */
    @Test
    public void scrollSpeedTurnsTheTravelNotTheRounding() {
        assertEquals(12, wheelSteps(1.0f, false));
        assertEquals(25, wheelSteps(2.0f, false));
        assertEquals(6, wheelSteps(0.5f, false));
    }

    /** The two modes read one gearing, so a scroll means the same thing in either. */
    @Test
    public void bothModesScrollTheSameDistance() {
        final DirectHarness pad = new DirectHarness(TouchMode.DIRECT);
        pad.sink.pannable = false;
        pad.down(0, 900, 500);
        pad.down(1, 1100, 500);
        for (int i = 1; i <= 10; i++) {
            pad.move(0, 900, 500 - i * 10f, 1, 1100, 500 - i * 10f);
        }

        assertEquals("the touchpad's own count, from the same fingers",
                wheelSteps(1.0f, false), pad.count("down WHEEL_DOWN"));

        // A fresh pair: the same fingers still down would be a third gesture,
        // not a second one.
        pad.up(0);
        pad.up(1);
        pad.clear();
        pad.cfg.scrollSpeed = 2.0f;
        pad.down(0, 900, 500);
        pad.down(1, 1100, 500);
        for (int i = 1; i <= 10; i++) {
            pad.move(0, 900, 500 - i * 10f, 1, 1100, 500 - i * 10f);
        }
        assertEquals(25, pad.count("down WHEEL_DOWN"));
    }

    /** A step that has been turned into nothing at all is a loop, not a fast scroll. */
    @Test
    public void anAbsurdSpeedStillCostsSomethingPerClick() {
        final Harness h = Harness.improved();
        h.cfg.wheelStepPx = 8.0f;
        h.cfg.scrollSpeed = 1000.0f;
        assertTrue(h.cfg.scrollStepPx() >= 0.5f);

        h.cfg.scrollSpeed = 0.0f; // a typo in a preference file
        assertEquals("and a zero reads as unset", 8.0f, h.cfg.scrollStepPx(), 1e-6);
        h.cfg.scrollSpeed = -1.0f;
        assertEquals(8.0f, h.cfg.scrollStepPx(), 1e-6);
    }

    /** A new setting that the live preset swap does not carry is a setting that does not work. */
    @Test
    public void theGainsFollowAPresetChange() {
        final Config from = Config.faithful(2.625f);
        from.padSpeed = 1.7f;
        from.padMomentum = 0.3f;
        from.scrollSpeed = 2.5f;
        final Config to = Config.improved(2.625f);
        to.copyFrom(from);

        assertEquals(1.7f, to.padSpeed, 1e-6);
        assertEquals(0.3f, to.padMomentum, 1e-6);
        assertEquals(2.5f, to.scrollSpeed, 1e-6);
    }
}