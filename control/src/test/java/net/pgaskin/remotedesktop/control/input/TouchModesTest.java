// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.harness.FakeTouchDesktop;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

/**
 * The touch mode dispatcher with the one mode ToRDP ships: the strict RDPEI
 * channel. The enum and dispatcher are kept so future modes can be added
 * beside it.
 */
public class TouchModesTest {

    private FakeTouchDesktop desktop;
    private StrictTouch strict;
    private TouchModes modes;
    private TouchRouter router;

    @Before
    public void setUp() {
        desktop = new FakeTouchDesktop();
        strict = new StrictTouch(desktop, desktop, desktop);
        modes = new TouchModes(strict);
        router = new TouchRouter(modes);
    }

    @Test
    public void theOnlyModeIsTheStrictTouchChannel() {
        assertEquals(TouchMode.TOUCH, modes.mode());
        assertEquals(TouchMode.TOUCH, modes.requested());
        assertTrue(strict.active());
    }

    @Test
    public void aStoredModeRoundTripsAndUnknownValuesFallBackToTouch() {
        assertEquals(TouchMode.TOUCH, TouchMode.parse(TouchMode.TOUCH.value()));
        assertEquals(TouchMode.TOUCH, TouchMode.parse(" TOUCH "));
        assertEquals(TouchMode.TOUCH, TouchMode.parse(null));
        assertEquals(TouchMode.TOUCH, TouchMode.parse(""));
        assertEquals(TouchMode.TOUCH, TouchMode.parse("touchpad"));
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
}
