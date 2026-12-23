// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import net.pgaskin.remotedesktop.control.harness.FakeDirectSink;
import net.pgaskin.remotedesktop.control.harness.FakeScheduler;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The direct touch mode: what a finger says to the pointer and to the touch
 * channel, in what order, and what it stops saying when the gesture stops being
 * one finger's.
 *
 * <p>Driven through {@link TouchRouter} rather than by calling the listener,
 * because the mode is handed pointer ids and a stream that stops being one
 * finger's business is something only the router can say.
 *
 * <p>The fake answers touch with yes by default — the session this mode was
 * written for has its RDPEI channel up — and every test that wants the wheel
 * fallback turns it off by name.
 */
public class DirectTouchTest {

    private static final float DENSITY = 2.625f;
    /** Config.moveThresholdPx, 12 dp: the least a finger can travel and be moving. */
    private static final float BEYOND = 60.0f;
    /** A third of it, which is a finger that has not gone anywhere. */
    private static final float WITHIN = 10.0f;

    private Config cfg;
    private FakeScheduler clock;
    private FakeDirectSink sink;
    private DirectTouch direct;
    private TouchRouter router;

    // The glass, as the router sees it: every finger down, with where it is.
    private final List<int[]> fingers = new ArrayList<>();
    private final TouchFrame frame = new TouchFrame();

    @Before
    public void setUp() {
        cfg = Config.improved(DENSITY);
        clock = new FakeScheduler();
        sink = new FakeDirectSink();
        direct = new DirectTouch(cfg, sink, sink, clock);
        router = new TouchRouter(direct);
    }

    // ---- one finger, tapped --------------------------------------------------

    /**
     * vento: the click is on the way up, and the aim on the way down: between the
     * two, the finger has had the chance to say it meant a scroll instead.
     */
    @Test
    public void aTapGoesToThePointAndClicksOnLift() {
        down(0, 400, 300);
        assertEquals(List.of("place 400.0,300.0"), sink.log);
        assertEquals("nothing is held yet", null, direct.heldButton());

        up(0, 400, 300);
        assertEquals(List.of("place 400.0,300.0", "down LEFT", "up LEFT"), sink.log);
        assertNull(direct.heldButton());
        assertEquals(0, clock.pending());
    }

    /** Inside the slop a finger is where it landed: a tap must not become a drag of a pixel. */
    @Test
    public void aWobbleIsStillATap() {
        down(0, 400, 300);
        move(0, 400 + WITHIN, 300);
        up(0, 400 + WITHIN, 300);

        assertEquals(List.of("down LEFT", "up LEFT"), buttons(sink.log));
    }

    // ---- one finger, moved (vento) -------------------------------------------

    /** A session with the touch channel gets the stroke as touch, and no mouse at all. */
    @Test
    public void aTravellingFingerBecomesATouch() {
        down(0, 400, 300);
        move(0, 400 + BEYOND, 300);
        move(0, 400 + 2 * BEYOND, 300 + BEYOND);
        up(0, 400 + 2 * BEYOND, 300 + BEYOND);

        // The frame that crosses the slop opens the contact at where it crossed
        // and sends nothing else: the DOWN already carries that position.
        assertEquals(List.of("place 400.0,300.0",
                        "touch DOWN 0 460.0,300.0",
                        "touch MOTION 0 520.0,360.0",
                        "touch UP 0 520.0,360.0"),
                sink.log);
        assertFalse("no button for a touch", sink.log.toString().contains("LEFT"));
        assertFalse("no wheel for a touch either", sink.log.toString().contains("WHEEL"));
        assertFalse(direct.touching());
        assertNull(direct.heldButton());
    }

    /** The deciding frame does not send a motion of its own, however far it travelled. */
    @Test
    public void theTouchOpeningCarriesItsOwnPosition() {
        down(0, 400, 300);
        move(0, 400 + BEYOND * 3f, 300);
        assertEquals(1, sink.count("touch DOWN "));
        assertEquals("and no MOTION for the same frame", 0, sink.count("touch MOTION "));
    }

    /**
     * The one mouse drag this mode still does is after a hold: the touch channel
     * is for fingers that did not first say context menu.
     */
    @Test
    public void aHeldFingerThatThenTravelsDragsTheRightButton() {
        down(0, 400, 300);
        clock.advance(cfg.longPressMs);
        move(0, 400 + BEYOND, 300);
        up(0, 400 + BEYOND, 300);

        assertEquals(List.of("down RIGHT", "up RIGHT"), buttons(sink.log));
        assertEquals(List.of("place 400.0,300.0", "place 460.0,300.0"), places(sink.log));
        assertFalse("the hold outranked the touch", sink.log.toString().contains("touch "));
    }

    /** A finger that travels first has given up its hold: movement cancelled the timer. */
    @Test
    public void aHoldThatTravelsFirstStaysATouch() {
        down(0, 400, 300);
        move(0, 400 + BEYOND, 300);
        clock.advance(cfg.longPressMs * 2);

        assertNull("no button held, touch instead", direct.heldButton());
        assertFalse(sink.log.toString(), sink.log.contains("down RIGHT"));
    }

    // ---- one finger, moved, without a channel (vento) -------------------------

    /**
     * Where the server refused the touch channel — or the protocol never had one —
     * the same stroke is the wheel: the travel of the finger, geared as a pair's
     * scroll is geared, and in the same direction (a finger rolled downward
     * scrolls the page toward its top, following the finger the way touch would).
     */
    @Test
    public void aTravellingFingerScrollsWhenTouchIsRefused() {
        sink.touchSupported = false;
        down(0, 400, 300);
        move(0, 400, 300 + BEYOND); // downward, past the slop: the whole stroke counts

        // 60 px of finger at the default 8 px a click is 7 steps, the remainder
        // carried — and 7 WHEEL_UP, because a finger rolled down pulls the page
        // down with it.
        assertEquals(7, sink.count("down WHEEL_UP"));
        assertEquals("and each one released", 7, sink.count("up WHEEL_UP"));
        assertTrue("the wheel scrolls what the pointer is over",
                sink.log.contains("place 400.0,360.0"));
        assertFalse("never a left-drag", sink.log.toString().contains("LEFT"));

        sink.log.clear();
        up(0, 400, 300 + BEYOND);
        assertEquals("a scroll does not end in a click", List.of(), sink.log);
    }

    /** The refused answer is final for the stroke: one DOWN ask, not one a frame. */
    @Test
    public void theTouchChannelIsAskedOncePerStroke() {
        sink.touchSupported = false;
        down(0, 400, 300);
        for (int i = 1; i <= 5; i++) {
            move(0, 400 + BEYOND * i, 300);
        }
        assertEquals(1, sink.count("touchRefused DOWN "));
        assertEquals("and nothing after the refusal", 0, sink.count("touchRefused MOTION "));
        assertEquals("no accepted contact either", 0, sink.count("touch "));
    }

    // ---- one finger, held ----------------------------------------------------

    @Test
    public void holdingStillTurnsIntoTheRightButton() {
        down(0, 400, 300);
        clock.advance(cfg.longPressMs - 1);
        assertNull("a tap is nothing until it lifts", direct.heldButton());

        clock.advance(1);
        assertEquals(Button.RIGHT, direct.heldButton());
        assertEquals(List.of("place 400.0,300.0", "down RIGHT"), sink.log);

        up(0, 400, 300);
        assertEquals(List.of("down RIGHT", "up RIGHT"), buttons(sink.log));
    }

    /** The hold says nothing new about the place: the finger has not moved, so no second aim goes out. */
    @Test
    public void theLongPressMovesNothing() {
        down(0, 400, 300);
        clock.advance(cfg.longPressMs);
        assertEquals(1, sink.count("place "));
    }

    @Test
    public void theLongPressCanBeTurnedOff() {
        cfg.longPressRight = false;
        down(0, 400, 300);
        clock.advance(cfg.longPressMs * 2);
        up(0, 400, 300);

        assertEquals(List.of("down LEFT", "up LEFT"), buttons(sink.log));
        assertEquals("nothing is timed", 0, clock.pending());
    }

    // ---- two fingers -------------------------------------------------------

    /**
     * vento: the pair owns the glass, and a contact the channel was holding has
     * to be put back before the pair starts: a finger left down at the far end
     * outlives the gesture that opened it, and would scroll a page nobody is
     * touching.
     */
    @Test
    public void aSecondFingerCancelsTheLiveContact() {
        down(0, 400, 300);
        move(0, 400 + BEYOND, 300); // the channel took it: touch DOWN at 460
        sink.log.clear();
        down(1, 600, 300);

        assertEquals("the contact is put back before anything else",
                List.of("touch CANCEL 0 460.0,300.0"), picked(sink.log, "touch "));
        assertFalse(direct.touching());
        assertNull(direct.heldButton());
    }

    @Test
    public void aSecondFingerFindsNothingHeld() {
        down(0, 400, 300);
        down(1, 600, 300);

        assertEquals(List.of(), buttons(sink.log));
        assertNull(direct.heldButton());
        assertEquals(List.of("place 400.0,300.0"), places(sink.log));
    }

    /** The pair's scale focus is where the pair is, not where either finger landed first. */
    @Test
    public void thePairCentresTheScaleOnItself() {
        down(0, 400, 300);
        down(1, 600, 300);
        assertEquals(List.of("scaleCentre 500.0,300.0"), zoom(sink.log, "scaleCentre "));
    }

    @Test
    public void spreadingAPairZooms() {
        down(0, 400, 300);
        down(1, 600, 300);
        // Straight apart, so all of the travel is spread and the ratio is 1: the
        // pinch, on the first frame that says anything.
        move(0, 300, 300);
        move(1, 700, 300);

        // A MOVE frame carries both fingers, so each of them has the pair's ratio
        // tested again: the first says 1.5 and the second, once both have moved, 2.
        assertEquals(1, sink.count("zoomBegan"));
        assertTrue(sink.log.contains("zoomChanged 2.0000"));
        assertEquals(TwoFinger.Mode.ZOOM, direct.mode());
    }

    @Test
    public void slidingAPairScrollsWhereTheFingersAre() {
        down(0, 400, 300);
        down(1, 600, 300);
        // Together and up, so none of the travel is spread: the wheel. The midpoint
        // goes 10 px a pair of frames, and a click costs 8.
        for (int i = 1; i <= 10; i++) {
            move(0, 400, 300 - i * 10f);
            move(1, 600, 300 - i * 10f);
        }

        assertEquals(0, sink.count("zoomChanged"));
        assertEquals(TwoFinger.Mode.SCROLL, direct.mode());
        assertEquals("100 px of midpoint at 8 px a click", 12, sink.count("down WHEEL_DOWN"));
        assertEquals("and each one released", 12, sink.count("up WHEEL_DOWN")); // vento: content follows the fingers
        final List<String> aims = places(sink.log);
        assertEquals("the aim is the pair's midpoint", "place 500.0,200.0",
                aims.get(aims.size() - 1));
    }

    /** A wheel click is not a click, and the marks a click leaves have to know that. */
    @Test
    public void aScrollPressesNoMouseButton() {
        down(0, 400, 300);
        down(1, 600, 300);
        for (int i = 1; i <= 4; i++) {
            move(0, 400, 300 - i * 10f);
            move(1, 600, 300 - i * 10f);
        }

        // Whatever the first finger had become was put back when the pair formed;
        // after that a scroll presses nothing of its own.
        sink.log.clear();
        move(0, 400, 250);
        move(1, 600, 250);
        assertFalse(sink.log.toString(), sink.log.contains("down LEFT"));
        assertFalse(sink.log.toString(), sink.log.contains("down RIGHT"));
    }

    @Test
    public void scrollSpeedGealsBothModesTheSameWay() {
        // The touchpad's own step and this one are the same number, so a pair of
        // fingers costs the same travel whichever mode is in force.
        cfg.scrollSpeed = 2.0f;
        down(0, 400, 300);
        down(1, 600, 300);
        for (int i = 1; i <= 10; i++) {
            move(0, 400, 300 - i * 10f);
            move(1, 600, 300 - i * 10f);
        }

        // A step of 4 px rather than 8 over the same 100 px of midpoint: 25 rather
        // than 12, and not exactly double because a remainder is carried rather than
        // thrown away, which is what makes the two modes agree.
        assertEquals(25, sink.count("down WHEEL_DOWN"));
    }

    /** A pinch pans on its own account only where there is a picture to move; otherwise it stays a zoom. */
    @Test
    public void aPinchThatTravelsAlsoMovesThePicture() {
        down(0, 400, 300);
        down(1, 600, 300);
        // Apart and down: most of the travel is spread, which is a pinch, and the
        // midpoint still has 40 px somewhere to go.
        move(0, 300, 340);
        move(1, 700, 340);

        assertEquals(TwoFinger.Mode.ZOOM, direct.mode());
// Not zoomPanned: a pinch of this mode moves the picture itself, because there
// is no cursor for the window to be following and a host would be right to
// throw the travel away in the other mode. Here it is the only way sideways.
assertTrue(sink.log.toString(), sink.log.contains("pan -50.00,20.00"));
assertTrue(sink.log.toString(), sink.log.contains("pan 50.00,20.00"));
    }

    @Test
    public void liftingOneOfTwoLeavesTheOtherInert() {
        down(0, 400, 300);
        down(1, 600, 300);
        up(1, 600, 300);
        move(0, 400 + BEYOND, 300 + BEYOND);
        up(0, 400 + BEYOND, 300 + BEYOND);

        assertEquals("a pair was neither a click nor a touch", List.of(), buttons(sink.log));
        assertEquals("nor a contact of its own", List.of(), picked(sink.log, "touch "));
        assertEquals(0, sink.regionTaps);
        assertEquals(1, sink.count("place "));
    }

    // ---- three fingers -----------------------------------------------------

    @Test
    public void threeFingersSlideThePicture() {
        down(0, 300, 300);
        down(1, 500, 300);
        down(2, 400, 500);
        assertTrue(direct.panning());
        move(0, 360, 300);
        move(1, 560, 300);
        move(2, 460, 500);

        // Each finger goes 60 px, so the midpoint of three goes 60 in the end and
        // 20 for each of the three frames that report it.
        assertEquals(List.of("pan 20.00,0.00", "pan 20.00,0.00", "pan 20.00,0.00"),
                pans(sink.log));
        assertEquals("no button survives a pan", List.of(), buttons(sink.log));
    }

    /** A third finger is not a middle click, and it is not a scroll either. */
    @Test
    public void aThirdFingerEndsThePairItJoined() {
        down(0, 400, 300);
        down(1, 600, 300);
        for (int i = 1; i <= 4; i++) {
            move(0, 400, 300 - i * 10f);
            move(1, 600, 300 - i * 10f);
        }
        sink.log.clear();
        down(2, 500, 500);
        assertEquals(List.of(), sink.log);
        for (int i = 5; i <= 8; i++) {
            move(0, 400, 300 - i * 10f);
            move(1, 600, 300 - i * 10f);
        }
        assertEquals("the pair is over, and a pan is not a scroll",
                List.of(), picked(sink.log, "down WHEEL_DOWN", "zoomChanged "));
    }

    // ---- the host's own bands ----------------------------------------------

    @Test
    public void aClaimedPointPressesNothingAndActivatesOnLift() {
        sink.claimsRegions = true;
        down(0, 400, 1000);
        assertEquals(List.of("place 400.0,1000.0"), sink.log);

        up(0, 400, 1000);
        assertEquals(List.of("place 400.0,1000.0", "region 400.0,1000.0"), sink.log);
        assertEquals(1, sink.regionTaps);
    }

    /** A band costs a tap and not a gesture: a finger that leaves it was dragging all along. */
    @Test
    public void aClaimedPointThatTravelsBecomesTheDragItWas() {
        sink.claimsRegions = true;
        down(0, 400, 1000);
        move(0, 400 + BEYOND, 1000);
        up(0, 400 + BEYOND, 1000);

        assertEquals(List.of("down LEFT", "up LEFT"), buttons(sink.log));
        assertEquals("a band's drag stays a mouse drag", List.of(), picked(sink.log, "touch "));
        assertEquals(0, sink.regionTaps);
    }

    /** The activation is asked for at the point the finger <em>landed</em>, which is what was aimed. */
    @Test
    public void aClaimedPointIsActivatedWhereItLanded() {
        sink.claimsRegions = true;
        down(0, 400, 1000);
        move(0, 400 + WITHIN, 1000 + WITHIN); // still inside the slop: still the band's
        up(0, 400 + WITHIN, 1000 + WITHIN);

        assertEquals("region 400.0,1000.0", sink.log.get(sink.log.size() - 1));
    }

    @Test
    public void aClaimedPointHoldsItsLongPress() {
        sink.claimsRegions = true;
        down(0, 400, 1000);
        clock.advance(cfg.longPressMs * 2);
        up(0, 400, 1000);

        assertEquals(List.of(), buttons(sink.log));
        assertEquals(1, sink.regionTaps);
    }

    // ---- teardown ----------------------------------------------------------

    @Test
    public void cancelAllLetsGoOfWhateverIsHeldAndRunsNothingAfter() {
        down(0, 400, 300);
        clock.advance(cfg.longPressMs); // a right button by now
        down(1, 600, 300);              // and the pair took the glass back from it
        down(2, 400, 500);
        sink.log.clear();
        direct.cancelAll(clock.now());

        assertEquals(List.of(), sink.log);
        assertNull(direct.heldButton());
        assertEquals(0, direct.fingerCount());
        assertFalse(direct.panning());
        assertFalse(direct.touching());
        assertEquals(0, clock.pending());
    }

    @Test
    public void aCancelledStreamReleasesTheHeldButton() {
        down(0, 400, 300);
        clock.advance(cfg.longPressMs); // down RIGHT
        sink.log.clear();
        router.cancel(clock.now() + 10);

        // The button it was holding goes up, which is the whole point of the call,
        // and nothing else is said.
        assertEquals(List.of("up RIGHT"), sink.log);
        assertNull(direct.heldButton());
    }

    /** vento: and a finger the channel has is taken out of it, not just let go of here. */
    @Test
    public void aCancelledStreamCancelsTheLiveContact() {
        down(0, 400, 300);
        move(0, 400 + BEYOND, 300);
        sink.log.clear();
        direct.touchCancelled(clock.now() + 10);

        assertEquals(List.of("touch CANCEL 0 460.0,300.0"), sink.log);
        assertFalse(direct.touching());
    }

    /** A live contact must not outlive its gesture, however the gesture ended. */
    @Test
    public void nothingLeaksAcrossGestures() {
        for (int i = 0; i < 3; i++) {
            down(0, 400, 300);
            move(0, 400 + BEYOND, 300); // a touch by now
            up(0, 400 + BEYOND, 300);
        }
        assertEquals("one contact per stroke, and every one closed",
                3, sink.count("touch UP "));
        assertEquals("and no contact still open", 0, sink.count("touch CANCEL "));

        sink.log.clear();
        down(0, 900, 200);
        assertEquals(List.of("place 900.0,200.0"), sink.log);
        assertNull(direct.heldButton());
        assertEquals("one timer, not one per gesture", 1, clock.pending());
        clock.advance(cfg.longPressMs);
        assertEquals(Button.RIGHT, direct.heldButton());
        assertEquals(0, clock.pending());
    }

    // ---- driving -----------------------------------------------------------

    private void down(int id, float x, float y) {
        clock.advance(8);
        fingers.add(new int[]{id});
        set(id, x, y);
        emit(TouchFrame.Action.DOWN, fingers.size() - 1);
    }

    private void move(int id, float x, float y) {
        clock.advance(8);
        set(id, x, y);
        emit(TouchFrame.Action.MOVE, 0);
    }

    private void up(int id, float x, float y) {
        clock.advance(8);
        set(id, x, y);
        emit(TouchFrame.Action.UP, indexOf(id));
        fingers.remove(indexOf(id));
    }

    private void set(int id, float x, float y) {
        final int i = indexOf(id);
        if (i < 0) {
            throw new IllegalArgumentException("pointer " + id + " is not down");
        }
        positions[id] = new float[]{x, y};
    }

    private final float[][] positions = new float[10][2];

    private int indexOf(int id) {
        for (int i = 0; i < fingers.size(); i++) {
            if (fingers.get(i)[0] == id) {
                return i;
            }
        }
        return -1;
    }

    private void emit(TouchFrame.Action action, int index) {
        frame.set(action, index, clock.now());
        for (int[] f : fingers) {
            frame.add(f[0], positions[f[0]][0], positions[f[0]][1]);
        }
        router.handle(frame);
    }

    // ---- log views ---------------------------------------------------------

    private static List<String> buttons(List<String> log) {
        return picked(log, "down ", "up ");
    }

    private static List<String> places(List<String> log) {
        return picked(log, "place ");
    }

    private static List<String> pans(List<String> log) {
        return picked(log, "pan ");
    }

    private static List<String> zoom(List<String> log, String... prefixes) {
        return picked(log, prefixes);
    }

    private static List<String> picked(List<String> log, String... prefixes) {
        final List<String> out = new ArrayList<>();
        for (String l : log) {
            for (String p : prefixes) {
                if (l.startsWith(p)) {
                    out.add(l);
                    break;
                }
            }
        }
        return out;
    }
}
