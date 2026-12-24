// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.input.Config;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The pan knob's model: who it takes fingers from, what a drag says to the
 * viewport, and what going away mid-drag leaves behind.
 *
 * <p>Driven through the claim calls the router makes, rather than the router
 * itself: the arbitration with the toolbar is a matter of geometry the claims
 * already answer, and {@code TouchRouter}'s bookkeeping has its own tests.
 */
public class PanKnobTest {

    private static final float DENSITY = 2.625f;

    private final List<float[]> pans = new ArrayList<>();
    private Config cfg;
    private PanKnob knob;

    @Before
    public void setUp() {
        cfg = Config.improved(DENSITY);
        knob = new PanKnob(cfg, (dx, dy) -> pans.add(new float[]{dx, dy}));
        knob.setViewSize(2400, 1080);
    }

    /** The disc's centre, by the geometry the drawing uses too. */
    private float cx() {
        return 2400 - cfg.dp(20) - cfg.dp(56);
    }

    private float cy() {
        return 1080 - cfg.dp(20) - cfg.dp(56);
    }

    @Test
    public void aDisabledKnobClaimsNothing() {
        assertFalse(knob.claimTouch(0, cx(), cy(), 0));
        pans.clear();
        knob.claimMoved(0, cx() + 40, cy(), 8);
        assertEquals(List.of(), pans);
    }

    @Test
    public void anEnabledKnobTakesItsDiscAndLeavesTheRest() {
        knob.setEnabled(true);
        assertTrue(knob.claimTouch(0, cx(), cy(), 0));
        assertFalse("the desktop across the way", knob.claimTouch(1, 400, 500, 0));
    }

    @Test
    public void aDragPansWithTheFingerOneForOne() {
        knob.setEnabled(true);
        knob.claimTouch(0, cx(), cy(), 0);
        knob.claimMoved(0, cx() + 30, cy() - 20, 8);
        knob.claimMoved(0, cx() + 30, cy() - 45, 16);

        assertEquals(2, pans.size());
        assertEquals(30.0f, pans.get(0)[0], 0.01);
        assertEquals(-20.0f, pans.get(0)[1], 0.01);
        assertEquals(0.0f, pans.get(1)[0], 0.01);
        assertEquals(-25.0f, pans.get(1)[1], 0.01);
    }

    /** The first finger's, and only the first's: a second rides the disc for nothing. */
    @Test
    public void aSecondFingerOnTheDiscIsSwallowedButSilent() {
        knob.setEnabled(true);
        knob.claimTouch(0, cx(), cy(), 0);
        assertTrue("claimed, so it cannot reach the desktop",
                knob.claimTouch(1, cx() + 10, cy(), 8));
        knob.claimMoved(1, cx() + 80, cy(), 16);
        knob.claimEnded(1, cx() + 80, cy(), 24);
        assertEquals("only the owner pans", 0, pans.size());

        knob.claimMoved(0, cx() + 12, cy(), 32);
        assertEquals(1, pans.size());
    }

    /** Turning it off mid-drag: nothing to release at the far end, and no more pans. */
    @Test
    public void switchingOffEndsTheDrag() {
        knob.setEnabled(true);
        knob.claimTouch(0, cx(), cy(), 0);
        knob.claimMoved(0, cx() + 30, cy(), 8);
        pans.clear();

        knob.setEnabled(false);
        knob.claimMoved(0, cx() + 60, cy(), 16);
        assertEquals(List.of(), pans);
    }

    /** The same through the cancel route: the window went away with a thumb on it. */
    @Test
    public void aCancelEndsTheDrag() {
        knob.setEnabled(true);
        knob.claimTouch(0, cx(), cy(), 0);
        knob.claimCancelled(8);
        pans.clear();
        knob.claimMoved(0, cx() + 60, cy(), 16);
        assertEquals(List.of(), pans);
    }

    /** The insets the view reports move the disc with the keyboard, off its face. */
    @Test
    public void theDiscSitsAboveTheKeyboard() {
        knob.setInsets(0, 0, 600);
        knob.setEnabled(true);
        final float y = 1080 - 600 - cfg.dp(20) - cfg.dp(56);
        assertTrue(knob.claimTouch(0, cx(), y, 0));
        assertFalse(knob.claimTouch(1, cx(), y - 2 * cfg.dp(56), 0));
    }
}
