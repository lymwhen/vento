// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.harness.FakeTouchDesktop;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * vento: the strict touch channel: what a finger becomes, in what order, and what
 * is said when it cannot be sent. There are no thresholds to test because there
 * are none to honour — nothing here waits for a tap window or a slop distance, so
 * the properties under test are the ones the far end's own gesture recognition
 * depends on: that a contact's events arrive in order and with a stable id, and
 * that nothing this end does can leave a finger held at the desktop.
 */
public class StrictTouchTest {

    private FakeTouchDesktop desktop;
    private StrictTouch touch;
    private TouchRouter router;
    private final List<String> said = new ArrayList<>();
    private final List<Integer> states = new ArrayList<>();

    private final Contacts.Events events = new Contacts.Events() {
        @Override
        public void channelChanged(int state) {
            states.add(state);
        }

        @Override
        public void dropped(int reason, int contact) {
            said.add("dropped " + reason + " " + contact);
        }
    };

    @Before
    public void setUp() {
        desktop = new FakeTouchDesktop();
        touch = new StrictTouch(desktop, new StrictTouch.Bands() {
            @Override
            public boolean claims(float screenX, float screenY) {
                return screenY < 100.0f; // a band across the top
            }

            @Override
            public void activate(float screenX, float screenY) {
                said.add("band");
            }
        }, events);
        touch.setChannel(Contacts.READY);
        router = new TouchRouter(touch);
        router.addClaim(touch);
        said.clear();
        states.clear();
        desktop.clear();
    }

    // ---- a single finger --------------------------------------------------

    @Test
    public void aFingerIsCopiedAndNotInterpreted() {
        down(0, 400.0f, 600.0f);
        move(0, 400.0f, 610.0f);
        move(0, 400.0f, 620.0f);
        up(0, 400.0f, 620.0f);
        // Three events, in order, one contact, and the positions in the desktop's
        // pixels: the picture is scaled by two, so the screen's 600 is the
        // desktop's 300.
        assertEquals(List.of("down 0 200,300", "move 0 200,305", "move 0 200,310",
                "up 0 200,310"), desktop.log);
        assertEquals(0, touch.contacts().owed());
    }

    @Test
    public void theContactIdIsThePointerIdAndStaysIt() {
        down(3, 400.0f, 600.0f);
        move(3, 410.0f, 610.0f);
        up(3, 410.0f, 610.0f);
        assertEquals(List.of("down 3 200,300", "move 3 205,305", "up 3 205,305"),
                desktop.log);
    }

    @Test
    public void aFingerThatBarelyMovedStillGetsItsUp() {
        // No slop: a tap is a down and an up at the same place, and what to make of
        // it is the far end's, which is how it comes to know about a double click.
        down(0, 400.0f, 600.0f);
        move(0, 401.0f, 600.0f);
        up(0, 401.0f, 600.0f);
        assertEquals(1, desktop.count("down "));
        assertEquals(1, desktop.count("up "));
        assertTrue(desktop.log.contains("up 0 200,300"));
    }

    @Test
    public void nothingIsSentForALiftThatWasNeverLanded() {
        move(0, 400.0f, 600.0f);
        up(0, 400.0f, 600.0f);
        assertTrue(desktop.log.isEmpty());
    }

    // ---- several fingers --------------------------------------------------

    @Test
    public void everyFingerIsItsOwnContact() {
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        move(0, 420.0f, 620.0f); // one finger moves; the other keeps its place
        up(0, 420.0f, 620.0f);
        move(1, 820.0f, 620.0f);
        up(1, 820.0f, 620.0f);
        assertEquals(List.of("down 0 200,300", "down 1 400,300", "move 0 210,310",
                "up 0 210,310", "move 1 410,310", "up 1 410,310"), desktop.log);
    }

    @Test
    public void oneFingerLiftingEndsOnlyThatFinger() {
        // The ids are the glass's pointer ids, so the second finger's lift must not
        // take the first's contact with it, whatever the index the event came in at.
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        up(1, 800.0f, 600.0f);
        move(0, 400.0f, 640.0f);
        up(0, 400.0f, 640.0f);
        assertEquals(List.of("down 0 200,300", "down 1 400,300", "up 1 400,300",
                "move 0 200,320", "up 0 200,320"), desktop.log);
        assertEquals(0, touch.contacts().owed());
    }

    @Test
    public void anUpdateNeverOvertakesTheCloseThatFollowedIt() {
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        move(0, 400.0f, 610.0f);
        up(0, 400.0f, 610.0f);
        move(1, 800.0f, 610.0f);
        up(1, 800.0f, 610.0f);
        final List<String> zero = desktop.log.subList(0, 4);
        assertEquals(List.of("down 0 200,300", "down 1 400,300", "move 0 200,305",
                "up 0 200,305"), zero);
        assertTrue(zero.indexOf("up 0 200,305") > indexOf(zero, "move 0 "));
    }

    @Test
    public void allFingersLiftAtOnceByTheSystemAreClosed() {
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        down(2, 1200.0f, 600.0f);
        cancel();
        assertEquals(List.of("down 0 200,300", "down 1 400,300", "down 2 600,300",
                "cancel 0 200,300", "cancel 1 400,300", "cancel 2 600,300"),
                desktop.log);
        assertEquals(0, touch.contacts().owed());
        assertEquals(0, touch.contacts().active());
    }

    // ---- capacity ---------------------------------------------------------

    @Test
    public void aFingerPastTheChannelLimitIsRefusedAndSaidSo() {
        for (int id = 0; id < Contacts.MAX; id++) {
            down(id, 400.0f + id * 20, 600.0f);
        }
        assertEquals(Contacts.MAX, desktop.count("down "));
        down(Contacts.MAX, 900.0f, 600.0f);
        // The eleventh is refused by the channel, and the refusal is named as the
        // capacity problem it is: the ten that are down are unaffected, and nothing
        // is sent for the eleventh after it was refused.
        assertEquals(List.of("dropped " + Contacts.OVERFULL + " 10"), said);
        assertEquals(Contacts.MAX, touch.contacts().owed());
        assertEquals(Contacts.READY, touch.state());
        // Nothing was asked of the channel and nothing more was sent for it: it is
        // the eleventh finger, the channel holds ten, and the one thing that must
        // not happen is the eleventh becoming a mouse event instead.
        assertEquals(List.of(), desktop.log.subList(Contacts.MAX, desktop.log.size()));
        up(Contacts.MAX, 900.0f, 600.0f);
        // It was never on the channel, so nothing is owed for it either: the ten
        // that are down stay down, and lifting the eleventh closes nothing.
        assertEquals(0, desktop.count("up ") + desktop.count("cancel "));
        assertEquals(Contacts.MAX, touch.contacts().owed());
        // What the channel does hold is still released in order when the stream is
        // taken away, so a capacity refusal cannot leave a finger pressed.
        desktop.clear();
        touch.cancelAll();
        assertEquals(Contacts.MAX, desktop.count("cancel "));
        assertEquals(0, touch.contacts().owed());
    }

    @Test
    public void aTableThisEndHasNoRoomForIsSaidWithoutAsking() {
        for (int id = 0; id < Contacts.MAX; id++) {
            down(id, 400.0f + id * 20, 600.0f);
        }
        final int before = desktop.log.size();
        down(Contacts.MAX, 900.0f, 600.0f);
        assertEquals("the channel is not asked what this end already knows",
                before, desktop.log.size());
        assertEquals(List.of("dropped " + Contacts.OVERFULL + " 10"), said);
    }

    // ---- the channel's states --------------------------------------------

    @Test
    public void aFingerIsDroppedWhileTheChannelIsNotReady() {
        touch.setChannel(Contacts.INITIALIZING);
        down(0, 400.0f, 600.0f);
        move(0, 400.0f, 610.0f);
        up(0, 400.0f, 610.0f);
        assertTrue(desktop.log.isEmpty());
        // Once, not three times: the reason is the channel's state, and the user
        // learns nothing new from the second refusal of it.
        assertEquals(List.of("dropped " + Contacts.NOT_READY + " 0"), said);
    }

    @Test
    public void aPauseFreezesTheContactsRatherThanLiftingThem() {
        down(0, 400.0f, 600.0f);
        move(0, 400.0f, 610.0f);
        said.clear();
        desktop.clear();
        touch.setChannel(Contacts.PAUSED);
        // Nothing is sent for the pause: the far end still has the contact, and a
        // cancel would be this end deciding the finger left when it may not have.
        assertTrue(desktop.log.isEmpty());
        move(0, 400.0f, 620.0f); // frozen
        up(0, 400.0f, 620.0f);   // owed
        assertTrue(desktop.log.isEmpty());
        assertEquals(1, touch.contacts().owed());
        touch.setChannel(Contacts.READY);
        // The lift it owed goes out the moment it can, at the place the finger
        // really left, and the contact table is clear again.
        assertEquals(List.of("up 0 200,310"), desktop.log);
        assertEquals(0, touch.contacts().owed());
    }

    @Test
    public void aChannelThatClosesCancelsWhatItHeld() {
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        said.clear();
        desktop.clear();
        touch.setChannel(Contacts.UNAVAILABLE);
        assertEquals(List.of("cancel 0 200,300", "cancel 1 400,300"), desktop.log);
        assertEquals(0, touch.contacts().owed());
        assertEquals(0, touch.contacts().active());
        // A finger already down on a dead channel sends nothing further.
        desktop.clear();
        move(0, 400.0f, 700.0f);
        up(0, 400.0f, 700.0f);
        assertTrue(desktop.log.isEmpty());
    }

    @Test
    public void aRefusalFromAChannelBelievedReadyEndsIt() {
        down(0, 400.0f, 600.0f);
        desktop.refuseNext(Contacts.NO);
        move(0, 400.0f, 610.0f);
        assertEquals(Contacts.UNAVAILABLE, touch.state());
        assertEquals(List.of(Contacts.UNAVAILABLE), states);
        assertTrue(said.contains("dropped " + Contacts.REFUSED + " 0"));
        // Nothing else is sent for that finger, and nothing is sent for the next.
        desktop.clear();
        move(0, 400.0f, 620.0f);
        down(1, 800.0f, 600.0f);
        assertTrue(desktop.log.isEmpty());
    }

    @Test
    public void aRefusedLiftStillTriesToCancelTheContact() {
        down(0, 400.0f, 600.0f);
        desktop.refuseNext(Contacts.NO);
        up(0, 400.0f, 600.0f);
        assertEquals(List.of("down 0 200,300", "up 0 200,300", "cancel 0 200,300"),
                desktop.log);
        assertEquals(Contacts.UNAVAILABLE, touch.state());
        assertEquals(0, touch.contacts().owed());
    }

    @Test
    public void anOwedCloseFreesItsPlaceForTheNextFinger() {
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        touch.setChannel(Contacts.PAUSED);
        up(0, 400.0f, 610.0f);
        touch.setChannel(Contacts.READY);
        assertEquals(List.of("down 0 200,300", "down 1 400,300", "up 0 200,305"),
                desktop.log);
        desktop.clear();
        down(0, 400.0f, 600.0f);
        assertEquals("the slot released by the owed close is reusable",
                List.of("down 0 200,300"), desktop.log);
        assertEquals(2, touch.contacts().owed());
    }

    @Test
    public void aReconnectedChannelStartsFromNoContactsAtAll() {
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        touch.setChannel(Contacts.UNAVAILABLE); // the connection went
        desktop.clear();
        touch.setChannel(Contacts.READY);       // and a new one negotiated
        // The old fingers are not carried into the new table: the ids this end made
        // for the last connection mean nothing to this one.
        assertEquals(0, touch.contacts().active());
        assertEquals(0, touch.contacts().owed());
        assertTrue(desktop.log.isEmpty());
        // The glass's own lift of a finger from the old connection sends nothing.
        up(0, 400.0f, 600.0f);
        assertTrue(desktop.log.isEmpty());
    }

    // ---- coordinates ------------------------------------------------------

    @Test
    public void theMappingIsThePicturesOwn() {
        desktop.scaleX = 1.5f;
        desktop.offsetX = 30.0f;
        desktop.offsetY = 60.0f;
        down(0, 330.0f, 210.0f);
        // (330-30)/1.5 and (210-60)/1.5: 200,100, the same arithmetic the picture is
        // drawn with, so the finger aims where it touched.
        assertEquals(List.of("down 0 200,100"), desktop.log);
    }

    @Test
    public void aPointOffThePictureMapsOffTheDesktop() {
        // Not clamped here: the session clamps it to the desktop, which is the same
        // edge a pointer would be stopped at, and clamping twice would hide a
        // disagreement between the two about where the desktop ends.
        down(0, -40.0f, 1240.0f);
        assertEquals(List.of("down 0 -20,620"), desktop.log);
    }

    @Test
    public void aFractionalPointTakesThePixelItIsOver() {
        desktop.scaleX = 3.0f;
        down(0, 401.0f, 602.0f); // 133.66, 200.66
        assertEquals(List.of("down 0 133,200"), desktop.log);
    }

    // ---- the app's own controls ------------------------------------------

    @Test
    public void aFingerOnABandNeverReachesTheChannel() {
        down(0, 400.0f, 40.0f);
        move(0, 400.0f, 45.0f);
        up(0, 400.0f, 45.0f);
        assertTrue(desktop.log.isEmpty());
        assertEquals(List.of("band"), said);
        assertEquals(0, touch.contacts().owed());
    }

    @Test
    public void aFingerThatLandsOnABandIsTheBandsForItsWholeLife() {
        down(0, 400.0f, 40.0f);
        move(0, 400.0f, 900.0f); // travelled out of it, which is still the band's
        up(0, 400.0f, 900.0f);
        assertTrue(desktop.log.isEmpty());
        assertEquals(List.of("band"), said);
    }

    @Test
    public void aFingerBesideTheBandIsTheDesktops() {
        down(0, 400.0f, 600.0f);
        down(1, 400.0f, 40.0f);
        assertEquals(1, desktop.count("down "));
        assertEquals(2, touch.contacts().active() + 1); // one on the channel, one not
    }

    @Test
    public void theBandsAreNotClaimedForAnotherMode() {
        touch.setActive(false);
        down(0, 400.0f, 40.0f);
        assertFalse("a band is the running mode's business", said.contains("band"));
    }

    // ---- a pointer restarted without a lift ------------------------------

    @Test
    public void aRetargetedPointerClosesWhatItLeftBeforeItOpensAgain() {
        down(0, 400.0f, 600.0f);
        down(0, 800.0f, 600.0f); // the same id landing again: a retargeted stream
        assertEquals(List.of("down 0 200,300", "cancel 0 400,300", "down 0 400,300"),
                desktop.log);
        assertEquals(1, touch.contacts().owed());
        up(0, 800.0f, 600.0f);
        assertEquals(0, touch.contacts().owed());
    }

    // ---- the shape of the mode itself ------------------------------------

    @Test
    public void aSessionThatNeverReportsAChannelLeavesTouchUnusable() {
        // Initializing is what a backend with no touch channel answers, and no
        // finger goes out in it: not as a contact, and not as anything else,
        // because there is nothing else to send it as.
        touch.forgetSession();
        assertEquals(Contacts.INITIALIZING, touch.state());
        down(0, 400.0f, 600.0f);
        assertTrue(desktop.log.isEmpty());
    }

    @Test
    public void stoppingLeavesNothingOpen() {
        down(0, 400.0f, 600.0f);
        down(1, 800.0f, 600.0f);
        desktop.clear();
        touch.cancelAll();
        assertEquals(2, desktop.count("cancel "));
        assertFalse(touch.busy());
        assertEquals(0, touch.contacts().owed());
    }

    // ---- the stream -------------------------------------------------------

    private static int indexOf(List<String> log, String prefix) {
        for (int i = 0; i < log.size(); i++) {
            if (log.get(i).startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    private void down(int id, float x, float y) {
        final TouchFrame f = frame(TouchFrame.Action.DOWN, id);
        f.add(id, x, y);
        router.handle(f);
    }

    private void move(int id, float x, float y) {
        final TouchFrame f = frame(TouchFrame.Action.MOVE, -1);
        f.add(id, x, y);
        router.handle(f);
    }

    private void up(int id, float x, float y) {
        final TouchFrame f = frame(TouchFrame.Action.UP, id);
        f.add(id, x, y);
        router.handle(f);
    }

    private void cancel() {
        router.handle(frame(TouchFrame.Action.CANCEL, -1));
    }

    private static TouchFrame frame(TouchFrame.Action action, int index) {
        final TouchFrame f = new TouchFrame();
        f.set(action, index, 0L);
        return f;
    }
}