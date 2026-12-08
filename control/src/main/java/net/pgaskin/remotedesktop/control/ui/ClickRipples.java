// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.graphics.Canvas;
import android.graphics.Paint;

import net.pgaskin.remotedesktop.control.input.Button;
import net.pgaskin.remotedesktop.control.input.Config;
import net.pgaskin.remotedesktop.control.input.PointerEffects;

/**
 * The marks a click leaves on the desktop: a ring outwards from where the button
 * went down, in that button's colour.
 *
 * <p>Drawn over the picture rather than under the pointer's own bitmap, because
 * what is being confirmed is the far end's action rather than this end's aim —
 * the cursor is already there, and a mark under it is read as part of it.
 *
 * <p>A chord gets one ring per button, at the same point, in each of their
 * colours: a mask that says left-and-right is two things the user asked for and
 * one of them is not more true than the other. The wheel's pseudo-buttons are
 * none of this — a scroll is not a click, and one finger's travel across a
 * document would otherwise leave a trail.
 *
 * <p>The colours are the platform's own accent family rather than primary red
 * and green: {@code #58A6FF}, {@code #FF9E40}, {@code #BC8CFF} at 90%, which is
 * what {@code Chrome} uses for the widgets it already draws, and which stays
 * legible over a desktop that can be any picture at all. Left and right are
 * deliberately far apart in hue, since telling a click from the one that opens a
 * menu is the distinction this exists to make visible.
 */
public final class ClickRipples {

    /** The fill's alpha at the mark's birth, and the ring's. */
    private static final int FILL_ALPHA = 0x3a;
    private static final int RING_ALPHA = 0xd0;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float startRadius;
    private final float endRadius;

    public ClickRipples(Config cfg) {
        // The finger's own footprint, growing to something that can be seen at the
        // far end of the screen rather than only here: 9 dp is about what a touch
        // covers, and 54 dp is half of what the smallest toolbar button is.
        startRadius = cfg.dp(9);
        endRadius = cfg.dp(54);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(cfg.dp(2.5f));
        fill.setStyle(Paint.Style.FILL);
    }

    /**
     * Every mark still live.
     *
     * @return whether another frame is wanted, which is how a host knows to ask
     *         for one: a desktop that has stopped sending frames would otherwise
     *         keep the last mark on screen for ever
     */
    public boolean draw(Canvas c, PointerEffects effects, long nowNanos) {
        boolean animating = false;
        for (int i = 0; i < PointerEffects.MAX_ACTIVE; i++) {
            final float t = effects.progressAt(i, nowNanos);
            if (t >= 1f) {
                continue;
            }
            animating = true;
            drawOne(c, effects.buttonsAt(i), effects.xAt(i), effects.yAt(i), t);
        }
        return animating;
    }

    private void drawOne(Canvas c, int mask, float x, float y, float t) {
        // Fast out and slow in, as the widgets' own ripple does: the growth is what
        // the eye reads as "there", and a mark that eased out evenly would still be
        // at its smallest where the finger is.
        final float grow = 1f - (1f - t) * (1f - t);
        final float radius = startRadius + (endRadius - startRadius) * grow;
        final float fade = 1f - t;
        for (Button b : new Button[]{Button.LEFT, Button.RIGHT, Button.MIDDLE}) {
            if (!b.in(mask)) {
                continue;
            }
            final int argb = colour(b);
            final int a = (int) (((argb >>> 24) & 0xff) * fade);
            final int rgb = (a << 24) | (argb & 0xffffff);
            fill.setColor((FILL_ALPHA * a / 0xff) << 24 | (argb & 0xffffff));
            c.drawCircle(x, y, radius, fill);
            ring.setColor(rgb);
            c.drawCircle(x, y, radius, ring);
        }
    }

    private static int colour(Button button) {
        return switch (button) {
            case RIGHT -> 0xe6ff9e40;
            case MIDDLE -> 0xe6bc8cff;
            default -> 0xe658a6ff;
        };
    }
}