// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.harness.DirectHarness;

import org.junit.Test;

import java.util.List;

/**
 * The switch between the two touch modes: who is fed, what is let go when it is
 * thrown, and the one case where a mode cannot be had at all.
 *
 * <p>Everything here is about the two modes <em>not</em> being simultaneous, which
 * is the answer to the question the mode pair exists to raise: one finger is either
 * a displacement or a place, and the far end is told about one pointer either way.
 */
public class TouchModesTest {

    @Test
    public void aFingerIsAnsweredOnceAndByWhicheverModeIsRunning() {
        final DirectHarness h = new DirectHarness(TouchMode.TOUCHPAD);
        h.down(0, 400, 300);
        h.move(0, 500, 300);
        h.up(0);

        assertFalse("the touchpad never names a place", h.log().toString().contains("place"));
        assertTrue(h.log().toString().contains("move "));
    }

    @Test
    public void theOtherModeNamesPlacesInstead() {
        final DirectHarness h = new DirectHarness(TouchMode.DIRECT);
        h.down(0, 400, 300);
        h.move(0, 500, 300);
        h.up(0);

        assertFalse("and this one never speaks in distances", h.log().toString().contains("move "));
        assertTrue(h.log().toString().contains("place 400.0,300.0"));
    }

    /**
     * One pointer, once: the same fingers in the other mode must not be answered
     * twice, which is what a pair of listeners hung off one router would do.
     */
    @Test
    public void aGestureIsNotAnsweredByBoth() {
        for (TouchMode mode : TouchMode.values()) {
            final DirectHarness h = new DirectHarness(mode);
            if (mode == TouchMode.TOUCH) {
                // The strict channel answers a finger with a contact and presses
                // nothing: the pointer fake has to stay empty, which is the same
                // promise as the other two — one finger, one answer, and for this
                // mode that answer is never a button.
                h.down(0, 400, 300);
                h.up(0, 400, 300);
                assertEquals("no button for a contact", List.of(), h.log());
                // Nothing reached the channel, and the one thing said is why. That
                // report is the mode's whole answer to an unusable channel: it does
                // not send the finger some other way.
                assertEquals("no contact before the channel is ready",
                        0, h.desktop.count("down ") + h.desktop.count("up "));
                assertEquals("the refusal is reported",
                        List.of("dropped not-ready 0"), h.desktop.log);
                continue;
            }
            h.down(0, 400, 300);
            h.up(0);
            // The touchpad lets go of a tap on its own timer, so the clock has to
            // reach it before either mode can be said to have finished.
            h.advance(300);
            assertEquals(mode + " pressed once", 1, h.count("down LEFT"));
            assertEquals(mode + " released once", 1, h.count("up LEFT"));
        }
    }

    /** The strict mode is not gated on who owns the cursor: a contact is not a pointer. */
    @Test
    public void theStrictModeSurvivesTheFarEndOwningTheCursor() {
        final DirectHarness h = new DirectHarness(TouchMode.TOUCH);
        h.strict.setChannel(Contacts.READY);
        assertEquals("a session that owns its cursor still takes fingers",
                TouchMode.TOUCH, h.modes.setAbsolute(false));
        h.clear();
        h.down(0, 400, 300);
        h.up(0, 400, 300);
        assertEquals(List.of("down 0 200,150", "up 0 200,150"), h.desktop.log);
        assertEquals("and never a mouse", List.of(), h.log());
    }

    @Test
    public void switchingLetsGoOfWhatTheOtherModeWasHolding() {
        final DirectHarness h = new DirectHarness(TouchMode.DIRECT);
        h.down(0, 400, 300);
        h.advance(h.cfg.longPressMs); // holding RIGHT
        h.clear();

        h.mode(TouchMode.TOUCHPAD);

        assertEquals(List.of("up RIGHT"), h.log());
        assertFalse(h.direct.panning());
        assertEquals(0, h.clock.pending());
    }

    /** The touchpad holds a button for its click window; leaving the mode mid-window must not leave it down. */
    @Test
    public void aClickWindowDoesNotOutliveTheMode() {
        final DirectHarness h = new DirectHarness(TouchMode.TOUCHPAD);
        h.down(0, 400, 300);
        h.up(0);
        assertTrue("a tap is still being held at the far end",
                h.gestures.heldButton() != null);
        h.clear();

        h.mode(TouchMode.DIRECT);

        assertEquals(List.of("up LEFT"), h.log());
        h.clear();
        h.advance(2_000);
        assertEquals("and the release it was timed for does not arrive twice",
                List.of(), h.log());
    }

    /**
     * The mode a session cannot serve is the one it is not given: direct touch aims
     * at a point on the picture, which needs a pointer this end knows the place of.
     */
    @Test
    public void directNeedsToKnowWhereThePointerIs() {
        final DirectHarness h = new DirectHarness(TouchMode.DIRECT);
        assertEquals(TouchMode.DIRECT, h.mode());

        assertEquals(TouchMode.TOUCHPAD, h.modes.setAbsolute(false));
        assertEquals("asked for, and remembered as asked for",
                TouchMode.DIRECT, h.modes.requested());

        h.down(0, 400, 300);
        h.move(0, 500, 300);
        assertFalse("the touchpad answered it instead", h.log().toString().contains("place"));

        assertEquals(TouchMode.DIRECT, h.modes.setAbsolute(true));
        h.clear();
        h.down(0, 400, 300);
        assertTrue(h.log().toString().contains("place 400.0,300.0"));
    }

    /** Asking for the mode already in force changes nothing, and cancels nothing. */
    @Test
    public void settingTheSameModeAgainIsInert() {
        final DirectHarness h = new DirectHarness(TouchMode.DIRECT);
        h.down(0, 400, 300);
        h.clear();

        h.mode(TouchMode.DIRECT);
        h.move(0, 500, 300);

        assertEquals("the stroke carried on through the no-op",
                List.of("touch DOWN 0 500.0,300.0"), h.log());
        assertTrue(h.direct.touching());
    }

    @Test
    public void anUnknownModeIsTheOneThatHasAlwaysBeenHere() {
        assertEquals(TouchMode.TOUCHPAD, TouchMode.parse(null));
        assertEquals(TouchMode.TOUCHPAD, TouchMode.parse(""));
        assertEquals(TouchMode.TOUCHPAD, TouchMode.parse("gesture"));
        assertEquals(TouchMode.DIRECT, TouchMode.parse(" DIRECT "));
        assertEquals(TouchMode.TOUCHPAD, TouchMode.parse(TouchMode.TOUCHPAD.value()));
    }

    /** A stored mode has to survive being stored, which is what its value is for. */
    @Test
    public void aModeRoundTripsThroughItsValue() {
        for (TouchMode mode : TouchMode.values()) {
            assertEquals(mode, TouchMode.parse(mode.value()));
        }
    }

    /** Everything above the choice keeps working in both, which is the other half of the answer. */
    @Test
    public void theOverlayAndTheBandsBelongToNeitherMode() {
        for (TouchMode mode : TouchMode.values()) {
            final DirectHarness h = new DirectHarness(mode);
            h.sink.claimsRegions = true;
            h.desktop.bandsShown = true;
            h.down(0, 400, 1000);
            h.up(0, 400, 1000);

            if (mode == TouchMode.TOUCH) {
                // The strict mode claims the band before the channel is asked, and
                // the band finger never becomes a contact at all.
                assertEquals(mode + " answers its band",
                        List.of("region 400.0,1000.0"), h.desktop.log);
                continue;
            }
            assertEquals(mode + " answers its band", 1, h.sink.regionTaps);
        }
    }
}