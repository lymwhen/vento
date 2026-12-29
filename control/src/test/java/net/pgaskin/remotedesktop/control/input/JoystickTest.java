// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.harness.FakeScheduler;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** The on-screen pan control: joystick, origin, deadzone, reposition and visibility. */
public class JoystickTest {

    private Config cfg;
    private FakeScheduler scheduler;
    private Joystick joystick;
    private final List<String> pans = new ArrayList<>();
    private final List<String> moved = new ArrayList<>();

    @Before
    public void setUp() {
        cfg = Config.improved(2.0f);
        scheduler = new FakeScheduler();
        joystick = new Joystick(cfg, (dx, dy) -> pans.add(dx + "," + dy),
                scheduler, scheduler::now);
        joystick.setViewSize(1000, 500);
        joystick.setInsets(0, 0, 0, 0);
        joystick.setVisibility(Joystick.Visibility.ALWAYS);
        joystick.setListener(new Joystick.Listener() {
            @Override
            public void joystickChanged() {
            }

            @Override
            public void joystickMoved(float x, float y) {
                moved.add(x + "," + y);
            }
        });
    }

    private float bx() {
        return joystick.baseX();
    }

    private float by() {
        return joystick.baseY();
    }

    @Test
    public void thePanControlStartsAtTheDefaultPosition() {
        assertEquals(0.25f, joystick.positionX(), 0.001f);
        assertEquals(0.50f, joystick.positionY(), 0.001f);
        assertEquals("the centre of the left half of the view",
                250f, joystick.baseX(), 0.01f);
        assertEquals(250f, joystick.baseY(), 0.01f);
        joystick.setInsets(0, 80, 0, 0);
        assertEquals("an inset does not move the default off centre",
                250f, joystick.baseY(), 0.01f);
    }

    @Test
    public void thePanControlUsesTheLargerSizes() {
        assertEquals(cfg.dp(21), joystick.baseRadius(), 0.01f);
        assertEquals(cfg.dp(16), joystick.knobRadius(), 0.01f);
        assertEquals(cfg.dp(30), joystick.touchRadius(), 0.01f);
    }

    @Test
    public void aTouchOutsideTheHotZoneIsNotClaimed() {
        assertFalse(joystick.claimTouch(0, bx() + 200, by(), 1000));
    }

    @Test
    public void pushingPansAtConstantSpeed() {
        assertTrue(joystick.claimTouch(0, bx(), by(), 1000));
        joystick.claimMoved(0, bx() + 100, by(), 1016);
        assertTrue(joystick.panning());
        scheduler.advance(16);
        assertFalse("the frame must pan", pans.isEmpty());
        final String first = pans.get(0);
        final float dx = Float.parseFloat(first.split(",")[0]);
        assertTrue("rightward push pans right", dx > 0);
        assertEquals("constant speed: 360 dp/s * 2 density * 0.016 s", 11.52f, dx, 0.2f);
        joystick.claimEnded(0, bx() + 100, by(), 1032);
        assertFalse(joystick.panning());
        pans.clear();
        scheduler.advance(100);
        assertTrue("release stops the pan", pans.isEmpty());
    }

    @Test
    public void insideTheDeadzoneTheKnobStaysCentredAndNothingPans() {
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimMoved(0, bx() + 2, by(), 1016);
        assertFalse(joystick.panning());
        assertEquals(bx(), joystick.knobX(), 0.001f);
        scheduler.advance(100);
        assertTrue(pans.isEmpty());
    }

    @Test
    public void doubleTapThenDragMovesTheBaseAndSavesIt() {
        final float x0 = joystick.positionX();
        final float y0 = joystick.positionY();
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimEnded(0, bx(), by(), 1020);
        joystick.claimTouch(0, bx(), by(), 1050);
        assertTrue(joystick.repositioning());
        joystick.claimMoved(0, bx() + 50, by() + 20, 1066);
        joystick.claimEnded(0, bx() + 50, by() + 20, 1080);
        assertFalse(joystick.repositioning());
        assertEquals(1, moved.size());
        assertTrue(joystick.positionX() > x0);
        assertTrue(joystick.positionY() > y0);
    }

    @Test
    public void aSecondDoubleTapWhileRepositioningStillAllowsMoving() {
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimEnded(0, bx(), by(), 1020);
        joystick.claimTouch(0, bx(), by(), 1050);
        joystick.claimEnded(0, bx(), by(), 1060);
        assertTrue(joystick.repositioning());
        final float x0 = joystick.positionX();
        joystick.claimTouch(0, bx(), by(), 1080);
        joystick.claimEnded(0, bx(), by(), 1090);
        assertTrue("a second double-tap keeps repositioning active",
                joystick.repositioning());
        joystick.claimTouch(0, bx(), by(), 1200);
        joystick.claimMoved(0, bx() + 60, by() + 30, 1216);
        joystick.claimEnded(0, bx() + 60, by() + 30, 1230);
        assertFalse(joystick.repositioning());
        assertTrue(joystick.positionX() > x0);
    }

    @Test
    public void doubleTapCanMoveTheJoystickAgainAfterAMove() {
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimEnded(0, bx(), by(), 1020);
        joystick.claimTouch(0, bx(), by(), 1050);
        joystick.claimMoved(0, bx() + 50, by() + 20, 1066);
        joystick.claimEnded(0, bx() + 50, by() + 20, 1080);
        assertFalse(joystick.repositioning());
        final float x1 = joystick.positionX();
        final float y1 = joystick.positionY();

        joystick.claimTouch(0, bx(), by(), 2000);
        joystick.claimEnded(0, bx(), by(), 2020);
        joystick.claimTouch(0, bx(), by(), 2050);
        assertTrue(joystick.repositioning());
        joystick.claimMoved(0, bx() + 50, by() + 20, 2066);
        joystick.claimEnded(0, bx() + 50, by() + 20, 2080);
        assertFalse(joystick.repositioning());
        assertTrue(joystick.positionX() > x1);
        assertTrue(joystick.positionY() > y1);
        assertEquals(2, moved.size());
    }

    @Test
    public void doubleTapWhileRepositioningStillStartsADrag() {
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimEnded(0, bx(), by(), 1020);
        joystick.claimTouch(0, bx(), by(), 1050);
        joystick.claimEnded(0, bx(), by(), 1060);
        assertTrue(joystick.repositioning());
        final float x0 = joystick.positionX();

        joystick.claimTouch(0, bx(), by(), 1080);
        joystick.claimEnded(0, bx(), by(), 1090);
        assertTrue("a second double-tap keeps repositioning rather than cancelling",
                joystick.repositioning());
        joystick.claimTouch(0, bx(), by(), 1200);
        joystick.claimMoved(0, bx() + 60, by() + 30, 1216);
        joystick.claimEnded(0, bx() + 60, by() + 30, 1230);
        assertFalse(joystick.repositioning());
        assertTrue(joystick.positionX() > x0);
    }

    @Test
    public void originModeDragPansOneToOneWithoutAcceleration() {
        joystick.setMode(Joystick.Mode.ORIGIN);
        assertTrue(joystick.claimTouch(0, bx(), by(), 1000));
        joystick.claimMoved(0, bx() + 50, by() + 20, 1016);
        assertEquals(1, pans.size());
        assertEquals("50.0,20.0", pans.get(0));
        joystick.claimMoved(0, bx() + 80, by() + 35, 1032);
        assertEquals(2, pans.size());
        assertEquals("30.0,15.0", pans.get(1));
        joystick.claimEnded(0, bx() + 80, by() + 35, 1040);
        assertFalse(joystick.panning());
        pans.clear();
        scheduler.advance(100);
        assertTrue("origin mode has no frame-driven motion", pans.isEmpty());
    }

    @Test
    public void originModeDoubleTapIgnoresSmallMovement() {
        joystick.setMode(Joystick.Mode.ORIGIN);
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimMoved(0, bx() + 2, by() + 1, 1010);
        assertFalse("a tap with slight movement must not start panning",
                joystick.panning());
        joystick.claimEnded(0, bx() + 2, by() + 1, 1020);
        joystick.claimTouch(0, bx(), by(), 1050);
        assertTrue(joystick.repositioning());
        joystick.claimMoved(0, bx() + 50, by() + 20, 1066);
        joystick.claimEnded(0, bx() + 50, by() + 20, 1080);
        assertFalse(joystick.repositioning());
        assertEquals(1, moved.size());
    }

    @Test
    public void originModeDoubleTapMovesTheOriginRepeatedly() {
        joystick.setMode(Joystick.Mode.ORIGIN);
        final float x0 = joystick.positionX();
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimEnded(0, bx(), by(), 1020);
        joystick.claimTouch(0, bx(), by(), 1050);
        joystick.claimMoved(0, bx() + 50, by() + 20, 1066);
        joystick.claimEnded(0, bx() + 50, by() + 20, 1080);
        assertFalse(joystick.repositioning());
        final float x1 = joystick.positionX();
        assertTrue(x1 > x0);

        joystick.claimTouch(0, bx(), by(), 2000);
        joystick.claimEnded(0, bx(), by(), 2020);
        joystick.claimTouch(0, bx(), by(), 2050);
        joystick.claimMoved(0, bx() + 50, by() + 20, 2066);
        joystick.claimEnded(0, bx() + 50, by() + 20, 2080);
        assertFalse(joystick.repositioning());
        assertTrue(joystick.positionX() > x1);
        assertEquals(2, moved.size());
    }

    @Test
    public void originModeDoesNotClaimOutsideItsHotZone() {
        joystick.setMode(Joystick.Mode.ORIGIN);
        assertFalse(joystick.claimTouch(0, bx() + 200, by(), 1000));
    }

    @Test
    public void cancelRestoresTheSavedPosition() {
        final float x0 = joystick.positionX();
        final float y0 = joystick.positionY();
        joystick.claimTouch(0, bx(), by(), 1000);
        joystick.claimEnded(0, bx(), by(), 1020);
        joystick.claimTouch(0, bx(), by(), 1050);
        joystick.claimMoved(0, bx() + 80, by() + 40, 1066);
        assertTrue(joystick.positionX() > x0);
        joystick.claimCancelled(1080);
        assertFalse(joystick.repositioning());
        assertEquals(x0, joystick.positionX(), 0.001f);
        assertEquals(y0, joystick.positionY(), 0.001f);
    }

    @Test
    public void autoVisibilityFollowsPannable() {
        joystick.setVisibility(Joystick.Visibility.AUTO);
        assertFalse(joystick.visible());
        joystick.setPannable(true);
        assertTrue(joystick.visible());
        joystick.setVisibility(Joystick.Visibility.OFF);
        assertFalse(joystick.visible());
    }
}
