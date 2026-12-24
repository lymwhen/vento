// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * Which clicks the session has just made, so that a ripple can be drawn where
 * each one landed.
 *
 * <p>A model and nothing else: it holds the position, the buttons and the start
 * time of each live mark, and draws nothing — the ink is
 * {@link net.pgaskin.remotedesktop.control.ui.ClickRipples}, which is what lets
 * this run under a virtual clock.
 *
 * <p>Positions are in <em>screen</em> pixels, because that is where feedback
 * belongs: a click at the desktop's edge is clamped to the picture's edge, and
 * the mark has to sit on what the user hit rather than on where the finger was.
 *
 * <p>Only the three buttons under the hand make a mark. The wheel's four are an
 * axis reported as presses, and a scroll is not a click
 * ({@code ARCHITECTURE.md} §3.19); the side buttons are shortcuts.
 */
public final class PointerEffects {

    /** The buttons whose press a user asked for, rather than a scroll's artefact. */
    public static final int CLICK_BUTTONS =
            Button.LEFT.mask() | Button.RIGHT.mask() | Button.MIDDLE.mask();

    /**
     * Concurrent marks. Four: a finger per hand, plus the pair a chord presses at
     * once. When they are all busy the oldest gives way, since that is the one
     * already fading.
     */
    public static final int MAX_ACTIVE = 4;

    /** A mark's life, press to gone. */
    public static final long DURATION_NANOS = 380_000_000L;

    private final int[] buttons = new int[MAX_ACTIVE];
    private final float[] x = new float[MAX_ACTIVE];
    private final float[] y = new float[MAX_ACTIVE];
    private final long[] start = new long[MAX_ACTIVE];

    /**
     * A click has just been pressed at {@code (screenX, screenY)}.
     *
     * @param mask     the buttons in the press — a mask, as everywhere in
     *                 {@link MouseSink}, because a chord and a physical mouse's
     *                 reported state both arrive as several at once
     * @param nowNanos when it happened, on the caller's clock
     */
    public void press(int mask, float screenX, float screenY, long nowNanos) {
        if ((mask & CLICK_BUTTONS) == 0) {
            return;
        }
        int at = freeSlot();
        buttons[at] = mask;
        x[at] = screenX;
        y[at] = screenY;
        start[at] = nowNanos;
    }

    /** A session going away, or the screen that drew it. */
    public void clear() {
        for (int i = 0; i < MAX_ACTIVE; i++) {
            start[i] = 0;
        }
    }

    /**
     * The marks still live, collecting the expired ones as it counts, so a
     * drawer that stopped being called while the desktop sat still leaves no
     * mark that never finished.
     */
    public int active(long nowNanos) {
        int n = 0;
        for (int i = 0; i < MAX_ACTIVE; i++) {
            if (start[i] != 0 && progressAt(i, nowNanos) >= 1f) {
                start[i] = 0;
            }
            if (start[i] != 0) {
                n++;
            }
        }
        return n;
    }

    public int buttonsAt(int i) {
        return buttons[i];
    }

    public float xAt(int i) {
        return x[i];
    }

    public float yAt(int i) {
        return y[i];
    }

    /**
     * How far a mark has travelled: 0 at its press, 1 when it is done. It never
     * goes past 1 or back below 0, so a late frame cannot draw a ripple
     * shrinking inwards.
     */
    public float progressAt(int i, long nowNanos) {
        if (start[i] == 0) {
            return 1f;
        }
        final float t = (nowNanos - start[i]) / (float) DURATION_NANOS;
        return t <= 0f ? 0f : Math.min(t, 1f);
    }

    /** An empty slot, or the oldest one. */
    private int freeSlot() {
        int oldest = 0;
        for (int i = 0; i < MAX_ACTIVE; i++) {
            if (start[i] == 0) {
                return i;
            }
            if (start[i] < start[oldest]) {
                oldest = i;
            }
        }
        return oldest;
    }
}
