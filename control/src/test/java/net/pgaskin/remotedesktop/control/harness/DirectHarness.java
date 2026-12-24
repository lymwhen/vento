// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.harness;

import net.pgaskin.remotedesktop.control.input.Config;
import net.pgaskin.remotedesktop.control.input.DirectTouch;
import net.pgaskin.remotedesktop.control.input.GestureRecognizer;
import net.pgaskin.remotedesktop.control.input.StrictTouch;
import net.pgaskin.remotedesktop.control.input.TouchMode;
import net.pgaskin.remotedesktop.control.input.TouchModes;
import net.pgaskin.remotedesktop.control.input.TouchFrame;
import net.pgaskin.remotedesktop.control.input.TouchRouter;

import java.util.ArrayList;
import java.util.List;

/**
 * Both touch modes, wired the way a session wires them, on a fake pointer and a
 * virtual clock.
 *
 * <p>The companion of {@link Harness} for the half of the stack that does not go
 * through the cursor driver: a {@link TouchRouter} over a {@link TouchModes} over a
 * {@link GestureRecognizer} and a {@link DirectTouch}, all of them speaking to the
 * same recorder. Which is what makes the interesting questions answerable — what a
 * finger says, in which mode, and what changes when the mode changes underneath it.
 *
 * <p>The whole stream goes through the router rather than into a mode by hand,
 * because the modes are handed pointer <em>ids</em> and a frame that lifts one of
 * three fingers is something only the router decides which finger that was.
 */
public final class DirectHarness {

    public static final float DENSITY = 2.625f; // the same screen Harness assumes

    public final Config cfg;
    public final FakeScheduler clock = new FakeScheduler();
    public final FakeDirectSink sink = new FakeDirectSink();

    public final GestureRecognizer gestures;
    public final DirectTouch direct;
    /** vento: the strict channel, so a switch has somewhere to go. */
    public final FakeTouchDesktop desktop = new FakeTouchDesktop();
    public final StrictTouch strict;
    public final TouchModes modes;
    public final TouchRouter router;

    /** Default gap between synthesised events, ms; the fixtures' own is 8. */
    public long step = 8;

    // The glass, as the router sees it: which fingers are down, and where.
    private final List<Integer> down = new ArrayList<>();
    private final float[][] at = new float[TouchFrame.MAX_POINTERS][2];
    private final TouchFrame frame = new TouchFrame();

    public DirectHarness() {
        this(TouchMode.DIRECT);
    }

    public DirectHarness(TouchMode mode) {
        cfg = Config.improved(DENSITY);
        gestures = new GestureRecognizer(cfg, sink, sink, clock);
        gestures.setViewSize(2400, 1080);
        // The same bands the direct mode is asked about, on the same fake: which of
        // the two is running should not change whether a band is a band.
        gestures.setRegions(sink.bands, sink);
        direct = new DirectTouch(cfg, sink, sink, clock);
        // The strict mode is on the desktop fake rather than the pointer fake: it
        // is not supposed to be able to touch a mouse at all, and a harness where it
        // shared the recorder would not notice it doing so.
        strict = new StrictTouch(desktop, desktop, desktop);
        modes = new TouchModes(gestures, direct, strict);
        router = new TouchRouter(modes);
        // The same claim the view registers. StrictTouch offers it only while its
        // own mode is in force, so adding it unconditionally cannot disturb the
        // other two modes — which is the property the band test below depends on.
        router.addClaim(strict);
        modes.setMode(mode);
    }

    public TouchMode mode() {
        return modes.mode();
    }

    public DirectHarness mode(TouchMode wanted) {
        modes.setMode(wanted);
        return this;
    }

    public List<String> log() {
        return sink.log;
    }

    public int count(String prefix) {
        return sink.count(prefix);
    }

    /** Forget what has been said so far, to ask about one part of a gesture. */
    public DirectHarness clear() {
        sink.log.clear();
        desktop.log.clear(); // vento: both halves, so a strict assertion sees one part
        return this;
    }

    public DirectHarness advance(long ms) {
        clock.advance(ms);
        return this;
    }

    public DirectHarness down(int id, float x, float y) {
        clock.advance(step);
        down.add(id);
        at[id][0] = x;
        at[id][1] = y;
        return emit(TouchFrame.Action.DOWN, down.size() - 1);
    }

    /** One finger, the others where they were: what a MOVE frame really carries. */
    public DirectHarness move(int id, float x, float y) {
        clock.advance(step);
        at[id][0] = x;
        at[id][1] = y;
        return emit(TouchFrame.Action.MOVE, 0);
    }

    /** Two fingers in one event, which is what a real pair of them does. */
    public DirectHarness move(int id0, float x0, float y0, int id1, float x1, float y1) {
        clock.advance(step);
        at[id0][0] = x0;
        at[id0][1] = y0;
        at[id1][0] = x1;
        at[id1][1] = y1;
        return emit(TouchFrame.Action.MOVE, 0);
    }

    public DirectHarness up(int id) {
        clock.advance(step);
        return emit(TouchFrame.Action.UP, down.indexOf(id));
    }

    public DirectHarness up(int id, float x, float y) {
        at[id][0] = x;
        at[id][1] = y;
        return up(id);
    }

    public DirectHarness cancel() {
        clock.advance(step);
        emit(TouchFrame.Action.CANCEL, 0);
        down.clear();
        return this;
    }

    private DirectHarness emit(TouchFrame.Action action, int index) {
        frame.set(action, index, clock.now());
        for (int id : down) {
            frame.add(id, at[id][0], at[id][1]);
        }
        router.handle(frame);
        if (action == TouchFrame.Action.UP) {
            down.remove(Integer.valueOf(index));
        }
        return this;
    }
}