// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import net.pgaskin.remotedesktop.control.input.Config;
import net.pgaskin.remotedesktop.control.input.TouchRouter;

/**
 * The pan knob: a draggable disc over the picture that moves the desktop the way
 * a thumb on a joystick does, the Windows App's remote-pan affordance.
 *
 * <p>It exists because direct touch has no cursor for the old edge-following to
 * push the picture with: the mode's every finger is either a click or a scroll,
 * and neither of them is allowed to also be "move the window" — that is the
 * bargain the mode makes with the desktop. So moving the window gets its own
 * control, claimed in {@link TouchRouter} the way the toolbar is, and a finger on
 * it never reaches either.
 *
 * <p>Dragging it right slides the picture right — the desktop under the window
 * moves with the thumb, the same rule as the mode's three-finger pan and for the
 * same reason: content following the finger is what a touch means. The dot rides
 * with the finger and springs back on release; travel, not offset, is what pans,
 * so holding the dot at the rim keeps scrolling instead of pinning the view.
 *
 * <p>Like {@link ClickRipples} this is a view-level thing that lives in the
 * control module: the model answers claims and knows its geometry, and
 * {@link #draw} is the only Android in it.
 */
public final class PanKnob implements TouchRouter.Claim {

    /** Where the travel goes: the host's viewport, the same sink the modes pan with. */
    public interface Sink {
        void panBy(float screenDx, float screenDy);
    }

    /** The disc's radius, and the dot's, in dp. */
    private static final float RADIUS_DP = 56.0f, DOT_DP = 18.0f;
    /** How far from the window's corner the disc sits, in dp. */
    private static final float MARGIN_DP = 20.0f;

    private final Config cfg;
    private final Sink sink;

    private boolean enabled;
    private int viewW, viewH;
    private int insetTop, insetRight, insetBottom;

    private static final int NONE = Integer.MIN_VALUE;
    private int activeId = NONE;
    private int spare;              // extra fingers: claimed so they cannot reach the modes, then ignored
    private float lastX, lastY;     // the owner's last position
    private float dotX, dotY;       // the dot's offset from centre, for the drawing

    public PanKnob(Config cfg, Sink sink) {
        this.cfg = cfg;
        this.sink = sink;
    }

    /** Whether the disc is on the screen and taking fingers. */
    public boolean enabled() {
        return enabled;
    }

    /** Switching off mid-drag releases it; there is nothing to hand over. */
    public void setEnabled(boolean on) {
        enabled = on;
        if (!on) {
            release();
        }
    }

    public void setViewSize(int w, int h) {
        viewW = w;
        viewH = h;
    }

    /** The window's obstructed edges, as the view learns them; left is the toolbar's. */
    public void setInsets(int top, int right, int bottom) {
        insetTop = top;
        insetRight = right;
        insetBottom = bottom;
    }

    // ---- geometry ------------------------------------------------------------

    /** The disc's radius. */
    private float radius() {
        return cfg.dp(RADIUS_DP);
    }

    /**
     * vento: the disc's centre and its claimed radius, in view px: one source
     * for the drawing, the hit test, and the host's gesture-exclusion box. The
     * centre is the viewport's corner: the disc keeps its distance from the
     * right and bottom edges whatever is standing there.
     */
    public float centreX() {
        return viewW - insetRight - cfg.dp(MARGIN_DP) - radius();
    }

    public float centreY() {
        return viewH - insetBottom - cfg.dp(MARGIN_DP) - radius();
    }

    /** The radius a finger is taken from the modes at: the disc, give or take a thumb. */
    public float reach() {
        return radius() + cfg.dp(10);
    }

    /** Whether a point is on the disc, give or take a finger's worth of slop. */
    private boolean hit(float x, float y) {
        if (!enabled || viewW <= 0 || viewH <= 0) {
            return false;
        }
        final float dx = x - centreX(), dy = y - centreY();
        final float r = reach();
        return dx * dx + dy * dy <= r * r;
    }

    // ---- TouchRouter.Claim ---------------------------------------------------

    @Override
    public boolean claimTouch(int id, float x, float y, long t) {
        if (!hit(x, y)) {
            return false;
        }
        if (activeId != NONE) {
            spare |= bit(id); // a second finger on the disc: it stays off the modes, and does nothing
            return true;
        }
        activeId = id;
        lastX = x;
        lastY = y;
        dotX = 0;
        dotY = 0;
        return true;
    }

    @Override
    public void claimMoved(int id, float x, float y, long t) {
        if (id != activeId) {
            return; // spares and strangers: the disc is one-handed
        }
        final float dx = x - lastX, dy = y - lastY;
        lastX = x;
        lastY = y;
        sink.panBy(dx, dy);
        // The dot rides with the thumb and stops at the rim: a readout of travel
        // in hand, not a second scrollbar the view is bound to.
        final float reach = radius() - cfg.dp(DOT_DP) - cfg.dp(6);
        dotX = clamp(dotX + dx, -reach, reach);
        dotY = clamp(dotY + dy, -reach, reach);
    }

    @Override
    public void claimEnded(int id, float x, float y, long t) {
        if ((spare & bit(id)) != 0) {
            spare &= ~bit(id);
            return;
        }
        if (id != activeId) {
            return;
        }
        release();
    }

    @Override
    public void claimCancelled(long t) {
        release();
    }

    private void release() {
        activeId = NONE;
        spare = 0;
        dotX = 0;
        dotY = 0;
    }

    private static int bit(int id) {
        return 1 << (id & 31);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    // ---- drawing ---------------------------------------------------------------

    // vento: lazy because the module's unit tests run on a plain JVM, where the
    // stub Android classes throw: the model is testable, and only draw() ever
    // touches a Paint.
    private Paint disc, ring, dot;
    private Path cross;

    /** The disc at the bottom-right of the picture. Called only when {@link #enabled}. */
    public void draw(Canvas c) {
        if (!enabled || viewW <= 0 || viewH <= 0) {
            return;
        }
        if (disc == null) {
            disc = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            cross = new Path();
        }
        final float cx = centreX(), cy = centreY(), r = radius();

        disc.setStyle(Paint.Style.FILL);
        disc.setColor(activeId == NONE ? 0x590b0f14 : 0x8c0b0f14); // a touched disc reads solid, like the toolbar
        c.drawCircle(cx, cy, r, disc);

        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(cfg.dp(1.6f));
        ring.setColor(0x66ffffff);
        c.drawCircle(cx, cy, r, ring);

        // Four arrowheads on the axes: what the disc is for, drawn on it.
        cross.rewind();
        final float a = r * 0.56f, h = r * 0.16f;
        head(cross, cx, cy - a, 0, -1, h);
        head(cross, cx, cy + a, 0, 1, h);
        head(cross, cx - a, cy, -1, 0, h);
        head(cross, cx + a, cy, 1, 0, h);
        ring.setStrokeWidth(cfg.dp(1.4f));
        ring.setColor(activeId == NONE ? 0x66ffffff : 0xffe8f0ff);
        c.drawPath(cross, ring);

        dot.setStyle(Paint.Style.FILL);
        dot.setColor(activeId == NONE ? 0x99ffffff : 0xffe8f0ff);
        c.drawCircle(cx + dotX, cy + dotY, cfg.dp(DOT_DP), dot);
    }

    /** A chevron at (x,y) pointing (ux,uy), its wings swept back by h. */
    private static void head(Path p, float x, float y, float ux, float uy, float h) {
        final float px = -uy, py = ux; // perpendicular
        p.moveTo(x - px * h - ux * h, y - py * h - uy * h);
        p.lineTo(x, y);
        p.lineTo(x + px * h - ux * h, y + py * h - uy * h);
    }
}
