// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.harness.FakeScheduler;
import net.pgaskin.remotedesktop.control.harness.FakeTouchDesktop;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** RT mode: single-finger RDPEI, second-finger local takeover, remote multitouch. */
public class RemoteTouchTest {

    private FakeTouchDesktop desktop;
    private StrictTouch strict;
    private RemoteTouch remote;
    private TouchRouter router;
    private ZoomSink zoomSink;
    private final List<String> zoom = new ArrayList<>();
    private final List<String> pan = new ArrayList<>();

    @Before
    public void setUp() {
        desktop = new FakeTouchDesktop();
        strict = new StrictTouch(desktop, new StrictTouch.Bands() {
            @Override
            public boolean claims(float x, float y) {
                return false;
            }

            @Override
            public void activate(float x, float y) {
            }
        }, new Contacts.Events() {
        });
        strict.setChannel(Contacts.READY);
        zoomSink = new ZoomSink() {
            @Override
            public void zoomBegan() {
                zoom.add("began");
            }

            @Override
            public void zoomChanged(float factor) {
                zoom.add("changed " + factor);
            }

            @Override
            public void zoomPanned(float dx, float dy) {
                zoom.add("panned " + dx + "," + dy);
            }

            @Override
            public void zoomEnded() {
                zoom.add("ended");
            }

            @Override
            public void scaleCentre(float x, float y) {
                zoom.add("centre " + x + "," + y);
            }
        };
        remote = new RemoteTouch(strict, zoomSink, (dx, dy) -> pan.add(dx + "," + dy));
        router = new TouchRouter(remote);
        router.addClaim(strict);
        desktop.clear();
        zoom.clear();
        pan.clear();
    }

    private void down(int id, float x, float y) {
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, id, 1000).add(id, x, y));
    }

    private void move(int id, float x, float y) {
        router.handle(new TouchFrame().set(TouchFrame.Action.MOVE, id, 1016).add(id, x, y));
    }

    private void up(int id, float x, float y) {
        router.handle(new TouchFrame().set(TouchFrame.Action.UP, id, 1032).add(id, x, y));
    }

    @Test
    public void oneFingerIsForwardedToTheChannel() {
        down(0, 400, 300);
        move(0, 420, 320);
        up(0, 420, 320);
        assertEquals(List.of("down 0 200,150", "move 0 210,160", "up 0 210,160"), desktop.log);
        assertTrue(zoom.isEmpty());
        assertTrue(pan.isEmpty());
    }

    @Test
    public void secondFingerCancelsTheRemoteContactAndTakesOverLocally() {
        down(0, 400, 300);
        assertEquals(List.of("down 0 200,150"), desktop.log);
        down(1, 600, 300);
        assertEquals("the first contact is cancelled, the second never goes out",
                List.of("down 0 200,150", "cancel 0 200,150"), desktop.log);
        assertTrue(remote.localMulti());
        assertEquals(List.of("centre 500.0,300.0", "began"), zoom);

        move(0, 380, 300);
        move(1, 620, 300);
        assertTrue(zoom.stream().anyMatch(s -> s.startsWith("changed ")));
        assertFalse("a local pinch must not send remote contacts", desktop.log.size() > 2);
    }

    @Test
    public void remainingFingerDoesNotResumeRemoteInput() {
        down(0, 400, 300);
        down(1, 600, 300);
        up(0, 400, 300);
        move(1, 650, 300);
        up(1, 650, 300);
        assertEquals(List.of("down 0 200,150", "cancel 0 200,150"), desktop.log);
        assertTrue(zoom.contains("ended"));
    }

    @Test
    public void remoteMultitouchForwardsEveryFinger() {
        remote.setRemoteMultitouch(true);
        down(0, 400, 300);
        down(1, 600, 300);
        move(0, 420, 300);
        move(1, 620, 300);
        up(0, 420, 300);
        up(1, 620, 300);
        assertEquals(List.of("down 0 200,150", "down 1 300,150",
                "move 0 210,150", "move 1 310,150",
                "up 0 210,150", "up 1 310,150"), desktop.log);
        assertTrue(zoom.isEmpty());
        assertTrue(pan.isEmpty());
    }

    @Test
    public void thirdFingerPausesTransformsAndReturningToTwoRebases() {
        down(0, 400, 300);
        down(1, 600, 300);
        zoom.clear();
        pan.clear();
        down(2, 800, 300);
        move(0, 380, 300);
        move(1, 620, 300);
        assertTrue("three fingers pause the transform", zoom.isEmpty() && pan.isEmpty());
        up(2, 800, 300);
        assertTrue("returning to two rebuilds the baseline", zoom.contains("began"));
        move(0, 360, 300);
        move(1, 640, 300);
        assertTrue(zoom.stream().anyMatch(s -> s.startsWith("changed ")));
    }

    @Test
    public void cancelEndsTheLocalGestureAndClosesContacts() {
        down(0, 400, 300);
        down(1, 600, 300);
        remote.cancelAll(1040);
        assertFalse(remote.localMulti());
        assertTrue(zoom.contains("ended"));
        assertEquals(0, strict.contacts().active());
    }

    @Test
    public void turningOffRemoteMultitouchWaitsForAllFingersToLeave() {
        remote.setRemoteMultitouch(true);
        down(0, 400, 300);
        down(1, 600, 300);
        remote.setRemoteMultitouch(false);
        assertTrue("still the current gesture's setting", remote.remoteMultitouch());
        down(2, 800, 300);
        up(0, 400, 300);
        up(1, 600, 300);
        up(2, 800, 300);
        assertFalse(remote.remoteMultitouch());
        desktop.clear();
        down(0, 400, 300);
        down(1, 600, 300);
        assertEquals("the next gesture takes over locally",
                List.of("down 0 200,150", "cancel 0 200,150"), desktop.log);
    }

    @Test
    public void theSettingTakesEffectForTheNextGesture() {
        down(0, 400, 300);
        remote.setRemoteMultitouch(true);
        down(1, 600, 300);
        assertFalse("the current gesture keeps its setting", remote.remoteMultitouch());
        up(0, 400, 300);
        up(1, 600, 300);
        assertTrue(remote.remoteMultitouch());
    }

    @Test
    public void theSettingTakesEffectAfterASingleFingerLifts() {
        down(0, 400, 300);
        remote.setRemoteMultitouch(true);
        assertFalse("the current gesture keeps its setting", remote.remoteMultitouch());
        up(0, 400, 300);
        assertTrue(remote.remoteMultitouch());
        desktop.clear();
        down(0, 400, 300);
        down(1, 600, 300);
        assertEquals("the next gesture forwards every finger",
                List.of("down 0 200,150", "down 1 300,150"), desktop.log);
    }

    @Test
    public void deactivatingCancelsTheRemoteContact() {
        down(0, 400, 300);
        remote.setActive(false);
        assertEquals(List.of("down 0 200,150", "cancel 0 200,150"), desktop.log);
        assertFalse(remote.active());
        assertEquals(0, strict.contacts().active());
    }

    private void useDelayedFirstFinger(FakeScheduler scheduler) {
        remote = new RemoteTouch(strict, zoomSink,
                (dx, dy) -> pan.add(dx + "," + dy), scheduler, 80, 8);
        router = new TouchRouter(remote);
        router.addClaim(strict);
    }

    @Test
    public void secondFingerWithinTheGraceWindowNeverSendsTheFirstContact() {
        final FakeScheduler scheduler = new FakeScheduler();
        useDelayedFirstFinger(scheduler);
        down(0, 400, 300);
        assertTrue("the first contact waits for a possible second finger", desktop.log.isEmpty());
        down(1, 600, 300);
        scheduler.advance(100);
        assertTrue("the first contact is dropped before it reaches the far end",
                desktop.log.isEmpty());
        assertTrue(remote.localMulti());
        assertTrue(zoom.contains("began"));
    }

    @Test
    public void smallMovementWithinSlopKeepsTheFirstContactPending() {
        final FakeScheduler scheduler = new FakeScheduler();
        useDelayedFirstFinger(scheduler);
        down(0, 400, 300);
        move(0, 402, 301);
        assertTrue("jitter must not send the first contact", desktop.log.isEmpty());
        down(1, 600, 300);
        scheduler.advance(100);
        assertTrue("the second finger drops the pending first contact",
                desktop.log.isEmpty());
        assertTrue(remote.localMulti());
    }

    @Test
    public void firstFingerIsSentWhenTheGraceWindowExpires() {
        final FakeScheduler scheduler = new FakeScheduler();
        useDelayedFirstFinger(scheduler);
        down(0, 400, 300);
        scheduler.advance(80);
        assertEquals(List.of("down 0 200,150"), desktop.log);
        move(0, 420, 320);
        up(0, 420, 320);
        assertEquals(List.of("down 0 200,150", "move 0 210,160", "up 0 210,160"), desktop.log);
    }

    @Test
    public void movingBeforeTheGraceWindowSendsTheFirstContactImmediately() {
        final FakeScheduler scheduler = new FakeScheduler();
        useDelayedFirstFinger(scheduler);
        down(0, 400, 300);
        move(0, 420, 320);
        assertEquals(List.of("down 0 200,150", "move 0 210,160"), desktop.log);
        scheduler.advance(100);
        assertEquals("the timer does not send a second down",
                List.of("down 0 200,150", "move 0 210,160"), desktop.log);
    }

    @Test
    public void liftingBeforeTheGraceWindowSendsTheTap() {
        final FakeScheduler scheduler = new FakeScheduler();
        useDelayedFirstFinger(scheduler);
        down(0, 400, 300);
        up(0, 400, 300);
        assertEquals(List.of("down 0 200,150", "up 0 200,150"), desktop.log);
        scheduler.advance(100);
        assertEquals(List.of("down 0 200,150", "up 0 200,150"), desktop.log);
    }

    @Test
    public void cancellingBeforeTheGraceWindowDropsTheFirstContact() {
        final FakeScheduler scheduler = new FakeScheduler();
        useDelayedFirstFinger(scheduler);
        down(0, 400, 300);
        remote.cancelAll(1010);
        scheduler.advance(100);
        assertTrue(desktop.log.isEmpty());
    }
}
