// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * What a pair of fingers does in {@link TouchMode#DIRECT}: the pinch and the
 * scroll, and nothing else.
 *
 * <p>The two gestures the touchpad has, kept on purpose. A mode that changed
 * what a pinch cost as well as what a tap cost would be two modes to learn
 * rather than one switch to flip, and the scroll is the reason the mouse overlay
 * exists in the other one. The decision is the original's ratio of spread to
 * travel — {@code ARCHITECTURE.md} §1.7 — with the same thresholds
 * ({@link Config#zoomRatio}, {@link Config#scrollRatio}) and the same dead band
 * in between that stays undecided and is asked again on the next frame.
 *
 * <p>Two things differ, and both are because this mode's fingers name places.
 *
 * <ul>
 *   <li><b>A scroll is aimed.</b> The far end scrolls what is under its pointer,
 *       and in the touchpad that pointer is wherever the fingers have walked it
 *       to, so the pair is free to be anywhere. Here the pointer is where the
 *       last touch was, and a scroll sent without moving it would scroll the
 *       thing the finger was aiming at a moment ago rather than the thing under
 *       it. So the midpoint goes out as a {@link DirectSink#placeAt} with no
 *       button on it, first, and then the steps follow.
 *   <li><b>A pinch pans.</b> The touchpad's host throws that travel away, since its
 *       window is following a cursor and a pan would fight it; here the window
 *       follows nothing, so the midpoint's motion moves the picture, which is what
 *       a pinch on a screen has always meant.
 *   <li><b>Travel is measured from the pair, not from the fingers.</b> In the
 *       touchpad both fingers have been down since they landed and their whole
 *       path counts. Here the first of them landed as a tap the user made
 *       deliberately, and its journey to wherever it was when the second arrived
 *       is part of that tap rather than part of this gesture. Counting it would
 *       make a pinch begun by tapping and then spreading into whichever of the
 *       two ratios that first tap happened to fall on.
 * </ul>
 *
 * <p>Two fingers that never travelled are nothing: the touchpad's two-finger tap
 * for a right click cannot survive translation, because in a mode where a finger
 * <em>is</em> the pointer there is no answer to which of the two points a pair
 * was aiming at. The right button is one finger held still, which is
 * {@link DirectTouch}'s business and is answered while the finger is down rather
 * than after it is not.
 */
public final class TwoFinger {

    /** What the pair has been decided to be doing. */
    public enum Mode {
        /** Both down, no verdict yet. */
        UNDECIDED,
        ZOOM,
        SCROLL
    }

    private final Config cfg;
    private final DirectSink sink;
    private final WheelSteps wheel;
    private final ZoomSink zoomSink;

    private boolean active;
    private Mode mode = Mode.UNDECIDED;

    private final float[] startX = new float[2], startY = new float[2];
    private final float[] curX = new float[2], curY = new float[2];
    private float startDist;
    private float midX, midY;

    /**
     * @param sink     this mode's pointer, aimed before every wheel step
     * @param wheel    the shared accumulator, so a scroll costs the same travel
     *                 here as it does on the touchpad
     * @param zoomSink the host's zoom, or {@code null} where the session cannot
     *                 be zoomed
     */
    public TwoFinger(Config cfg, DirectSink sink, WheelSteps wheel, ZoomSink zoomSink) {
        this.cfg = cfg;
        this.sink = sink;
        this.wheel = wheel;
        this.zoomSink = zoomSink;
    }

    public boolean active() {
        return active;
    }

    public Mode mode() {
        return mode;
    }

    /**
     * The second finger has landed.
     *
     * @param x0 where the first one is now, {@code x1} where the second landed:
     *           screen px, and the pair's positions from here on
     */
    public void began(float x0, float y0, float x1, float y1) {
        active = true;
        mode = Mode.UNDECIDED;
        startX[0] = curX[0] = x0;
        startY[0] = curY[0] = y0;
        startX[1] = curX[1] = x1;
        startY[1] = curY[1] = y1;
        startDist = dist(x0, y0, x1, y1);
        midX = (x0 + x1) / 2.0f;
        midY = (y0 + y1) / 2.0f;
        wheel.reset();
        if (zoomSink != null) {
            zoomSink.scaleCentre(midX, midY);
        }
    }

    /**
     * A frame with both fingers still on the glass.
     *
     * @param finger which of the two moved, 0 for the one that was there first
     */
    public void moved(int finger, float x, float y) {
        if (!active || finger < 0 || finger > 1) {
            return;
        }
        curX[finger] = x;
        curY[finger] = y;
        decide();

        final float mx = (curX[0] + curX[1]) / 2.0f;
        final float my = (curY[0] + curY[1]) / 2.0f;
        if (mode == Mode.ZOOM && zoomSink != null) {
            if (startDist > 0.0f) {
                zoomSink.zoomChanged(dist(curX[0], curY[0], curX[1], curY[1]) / startDist);
            }
            // The pan of a pinch that travels, and this mode always wants it: the
            // window follows nothing here, so a desktop bigger than the screen has
            // no other way sideways. The touchpad's host ignores the same travel
            // ({@link ZoomSink#zoomPanned}) because its viewport is busy following a
            // cursor, which is a reason that does not exist here.
            sink.panBy(mx - midX, my - midY);
        } else if (mode == Mode.SCROLL) {
            final float sign = cfg.twoFingerNatural ? -1.0f : 1.0f; // vento: was naturalScrolling
            sink.placeAt(mx, my);
            wheel.add((mx - midX) * sign, (my - midY) * sign, cfg.scrollStepPx());
        }
        midX = mx;
        midY = my;
    }

    /** A finger lifted, or the stream went away. The pair is over either way. */
    public void ended() {
        if (!active) {
            return;
        }
        active = false;
        if (mode == Mode.ZOOM && zoomSink != null) {
            zoomSink.zoomEnded();
        }
        mode = Mode.UNDECIDED;
        wheel.reset();
    }

    /** The §1.7 test, asked again every frame until it says something. */
    private void decide() {
        if (mode != Mode.UNDECIDED) {
            return;
        }
        final float travel = dist(startX[0], startY[0], curX[0], curY[0])
                + dist(startX[1], startY[1], curX[1], curY[1]);
        if (travel <= 0.0f) {
            return;
        }
        final float spread = Math.abs(startDist - dist(curX[0], curY[0], curX[1], curY[1]));
        if (spread / travel > cfg.zoomRatio) {
            set(Mode.ZOOM);
        } else if (spread / travel < cfg.scrollRatio) {
            set(Mode.SCROLL);
        }
    }

    private void set(Mode m) {
        if (mode == m) {
            return;
        }
        if (mode == Mode.ZOOM && zoomSink != null) {
            zoomSink.zoomEnded();
        }
        mode = m;
        if (mode == Mode.ZOOM && zoomSink != null) {
            zoomSink.zoomBegan();
        }
    }

    private static float dist(float ax, float ay, float bx, float by) {
        final float dx = bx - ax, dy = by - ay;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}