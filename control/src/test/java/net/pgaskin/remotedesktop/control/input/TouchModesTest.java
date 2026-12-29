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

/**
 * The touch mode dispatcher: RT (strict RDPEI) and TP (touchpad) behind the
 * one listener the router is built on.
 */
public class TouchModesTest {

    private FakeTouchDesktop desktop;
    private StrictTouch strict;
    private GestureRecognizer gestures;
    private TouchModes modes;
    private TouchRouter router;
    private final List<String> mouse = new ArrayList<>();
    private final List<String> zoom = new ArrayList<>();

    @Before
    public void setUp() {
        desktop = new FakeTouchDesktop();
        strict = new StrictTouch(desktop, desktop, desktop);
        final FakeScheduler scheduler = new FakeScheduler();
        final MouseSink sink = new MouseSink() {
            @Override
            public void mouseMove(float dx, float dy) {
                mouse.add("move " + dx + "," + dy);
            }

            @Override
            public void mouseDown(int mask) {
                mouse.add("down " + Button.maskName(mask));
            }

            @Override
            public void mouseUp(int mask) {
                mouse.add("up " + Button.maskName(mask));
            }
        };
        final ZoomSink zoomSink = new ZoomSink() {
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
        gestures = new GestureRecognizer(Config.improved(2.0f), sink, zoomSink, scheduler);
        modes = new TouchModes(gestures, strict);
        router = new TouchRouter(modes);
    }

    @Test
    public void theDefaultModeIsTheStrictTouchChannel() {
        assertEquals(TouchMode.TOUCH, modes.mode());
        assertEquals(TouchMode.TOUCH, modes.requested());
        assertTrue(strict.active());
    }

    @Test
    public void aStoredModeRoundTripsAndUnknownValuesFallBackToTouch() {
        assertEquals(TouchMode.TOUCH, TouchMode.parse(TouchMode.TOUCH.value()));
        assertEquals(TouchMode.TOUCHPAD, TouchMode.parse(TouchMode.TOUCHPAD.value()));
        assertEquals(TouchMode.TOUCH, TouchMode.parse(" TOUCH "));
        assertEquals(TouchMode.TOUCH, TouchMode.parse(null));
        assertEquals(TouchMode.TOUCH, TouchMode.parse(""));
        assertEquals(TouchMode.TOUCH, TouchMode.parse("direct"));
    }

    @Test
    public void fingersReachTheChannelThroughTheDispatcher() {
        strict.setChannel(Contacts.READY);
        desktop.clear();
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 0, 1000).add(0, 400, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.MOVE, 0, 1016).add(0, 500, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.UP, 0, 1032).add(0, 500, 300));
        assertEquals(List.of("down 0 200,150", "move 0 250,150", "up 0 250,150"),
                desktop.log);
    }

    @Test
    public void settingTheSameModeAgainIsInert() {
        strict.setChannel(Contacts.READY);
        desktop.clear();
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 0, 1000).add(0, 400, 300));
        modes.setMode(TouchMode.TOUCH);
        router.handle(new TouchFrame().set(TouchFrame.Action.MOVE, 0, 1016).add(0, 500, 300));
        assertEquals(List.of("down 0 200,150", "move 0 250,150"), desktop.log);
    }

    @Test
    public void cancellingClosesEveryContact() {
        strict.setChannel(Contacts.READY);
        desktop.clear();
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 0, 1000).add(0, 400, 300));
        modes.cancelAll(1016);
        assertEquals(List.of("down 0 200,150", "cancel 0 200,150"), desktop.log);
    }

    @Test
    public void theChannelStateIsForwardedToTheStrictMode() {
        modes.setTouchChannel(Contacts.READY);
        assertEquals(Contacts.READY, modes.touch().state());
        modes.setTouchChannel(Contacts.PAUSED);
        assertEquals(Contacts.PAUSED, modes.touch().state());
    }

    @Test
    public void switchingToTouchpadRoutesFingersToTheGestureRecognizer() {
        strict.setChannel(Contacts.READY);
        desktop.clear();
        mouse.clear();
        assertEquals(TouchMode.TOUCHPAD, modes.setMode(TouchMode.TOUCHPAD));
        assertFalse(strict.active());
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 0, 1000).add(0, 400, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.MOVE, 0, 1016).add(0, 450, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.UP, 0, 1032).add(0, 450, 300));
        assertTrue("the touchpad must move the pointer", mouse.stream().anyMatch(s -> s.startsWith("move ")));
        assertTrue("the touchpad must not send RDPEI contacts", desktop.log.isEmpty());
    }

    @Test
    public void switchingBackToTouchReactivatesTheStrictChannel() {
        modes.setMode(TouchMode.TOUCHPAD);
        assertEquals(TouchMode.TOUCH, modes.setMode(TouchMode.TOUCH));
        assertTrue(strict.active());
        strict.setChannel(Contacts.READY);
        desktop.clear();
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 0, 1000).add(0, 400, 300));
        assertEquals(List.of("down 0 200,150"), desktop.log);
    }

    @Test
    public void aModeSwitchWaitsForTheCurrentGestureToEnd() {
        strict.setChannel(Contacts.READY);
        desktop.clear();
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 0, 1000).add(0, 400, 300));
        assertEquals(TouchMode.TOUCH, modes.setMode(TouchMode.TOUCHPAD));
        assertEquals(TouchMode.TOUCHPAD, modes.requested());
        assertEquals(TouchMode.TOUCH, modes.mode());
        router.handle(new TouchFrame().set(TouchFrame.Action.MOVE, 0, 1016).add(0, 500, 300));
        assertEquals("the current gesture stays in RT", List.of("down 0 200,150", "move 0 250,150"),
                desktop.log);
        router.handle(new TouchFrame().set(TouchFrame.Action.UP, 0, 1032).add(0, 500, 300));
        assertEquals(TouchMode.TOUCHPAD, modes.mode());
        assertFalse(strict.active());
    }

    @Test
    public void everyFingerIsForwardedToTheStrictChannel() {
        strict.setChannel(Contacts.READY);
        desktop.clear();
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 0, 1000).add(0, 400, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.DOWN, 1, 1008).add(1, 600, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.MOVE, 0, 1016).add(0, 420, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.MOVE, 1, 1024).add(1, 620, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.UP, 0, 1032).add(0, 420, 300));
        router.handle(new TouchFrame().set(TouchFrame.Action.UP, 1, 1040).add(1, 620, 300));
        assertEquals(List.of("down 0 200,150", "down 1 300,150",
                "move 0 210,150", "move 1 310,150",
                "up 0 210,150", "up 1 310,150"), desktop.log);
        assertTrue(zoom.isEmpty());
    }
}
