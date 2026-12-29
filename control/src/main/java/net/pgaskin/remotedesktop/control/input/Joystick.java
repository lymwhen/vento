// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import java.util.function.LongSupplier;

/**
 * The on-screen pan control: either a constant-speed joystick or a fixed origin
 * point that drags the picture one-to-one with the finger.
 *
 * <p>It claims its own pointer before the touch mode sees it, so using the
 * control never becomes a remote contact, a mouse click or a second finger for
 * RT/TP. In joystick mode the knob follows the direction of the finger relative
 * to where it landed; the picture moves at a fixed speed in that direction while
 * the finger is held, independent of how far the finger is pushed. In origin
 * mode a drag that starts on the origin moves the picture by the finger's own
 * travel, with no acceleration, and the origin itself stays put.
 *
 * <p>Double-tapping enters reposition mode: the next drag moves the base, and
 * another double-tap while repositioning still starts a drag rather than
 * cancelling, so the control can be moved repeatedly. A cancelled gesture
 * restores the saved position.
 */
public final class Joystick implements TouchRouter.Claim {

    public enum Mode {
        JOYSTICK, ORIGIN;

        public static Mode parse(String value) {
            final String v = value == null ? "" : value.trim();
            for (Mode m : values()) {
                if (m.name().equalsIgnoreCase(v)) {
                    return m;
                }
            }
            return JOYSTICK;
        }

        public String value() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public enum Visibility {
        AUTO, ALWAYS, OFF;

        public static Visibility parse(String value) {
            final String v = value == null ? "" : value.trim();
            for (Visibility x : values()) {
                if (x.name().equalsIgnoreCase(v)) {
                    return x;
                }
            }
            return AUTO;
        }

        public String value() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public interface Pan {
        void panBy(float screenDx, float screenDy);
    }

    public interface Listener {
        void joystickChanged();

        /** The base was moved and released, as normalized coordinates. */
        default void joystickMoved(float x, float y) {
        }
    }

    private final Config cfg;
    private final Pan pan;
    private final Scheduler scheduler;
    private final LongSupplier clock;

    private Listener listener;
    private Mode mode = Mode.JOYSTICK;
    private Visibility visibility = Visibility.AUTO;
    private boolean pannable;

    private int viewW, viewH;
    private float insetL, insetT, insetR, insetB;
    private float posX = 0.16f, posY = 0.52f;

    private static final int NONE = Integer.MIN_VALUE;
    private int activeId = NONE;
    private long spare;
    private float startX, startY;
    private float lastX, lastY;
    private float ux, uy;
    private boolean panning;
    private boolean repositioning;
    private boolean repositionDrag;
    private boolean repositionMoved;
    private float savedX, savedY;
    private float dragOffsetX, dragOffsetY;
    private long lastTapTime = -1;
    private float lastTapX, lastTapY;

    private boolean frameScheduled;
    private long lastFrameTime;
    private final Runnable frame = this::tick;

    public Joystick(Config cfg, Pan pan, Scheduler scheduler, LongSupplier clock) {
        this.cfg = cfg;
        this.pan = pan;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setMode(Mode m) {
        final Mode next = m == null ? Mode.JOYSTICK : m;
        if (mode == next) {
            return;
        }
        mode = next;
        stop();
        changed();
    }

    public Mode mode() {
        return mode;
    }

    public void setVisibility(Visibility v) {
        if (visibility == v) {
            return;
        }
        visibility = v == null ? Visibility.AUTO : v;
        if (!visible()) {
            stop();
        }
        changed();
    }

    public Visibility visibility() {
        return visibility;
    }

    public void setPannable(boolean pannable) {
        if (this.pannable == pannable) {
            return;
        }
        this.pannable = pannable;
        if (!visible()) {
            stop();
        }
        changed();
    }

    public boolean visible() {
        return visibility == Visibility.ALWAYS
                || (visibility == Visibility.AUTO && pannable);
    }

    public void setViewSize(int w, int h) {
        if (w == viewW && h == viewH) {
            return;
        }
        viewW = w;
        viewH = h;
        changed();
    }

    public void setInsets(float left, float top, float right, float bottom) {
        if (left == insetL && top == insetT && right == insetR && bottom == insetB) {
            return;
        }
        insetL = left;
        insetT = top;
        insetR = right;
        insetB = bottom;
        changed();
    }

    public void setPosition(float x, float y) {
        posX = clamp(x, 0, 1);
        posY = clamp(y, 0, 1);
        changed();
    }

    public float positionX() {
        return posX;
    }

    public float positionY() {
        return posY;
    }

    public float baseX() {
        return insetL + cfg.joystickEdgePx + posX * movableW();
    }

    public float baseY() {
        return insetT + cfg.joystickEdgePx + posY * movableH();
    }

    public float knobX() {
        return baseX() + knobOffsetX;
    }

    public float knobY() {
        return baseY() + knobOffsetY;
    }

    public float baseRadius() {
        return cfg.joystickBasePx / 2.0f;
    }

    public float knobRadius() {
        return cfg.joystickKnobPx / 2.0f;
    }

    public float touchRadius() {
        return cfg.joystickTouchPx / 2.0f;
    }

    /** Whether a screen point is inside the control's touch hot zone. */
    public boolean contains(float x, float y) {
        if (!visible() || viewW <= 0 || viewH <= 0) {
            return false;
        }
        final float dx = x - baseX();
        final float dy = y - baseY();
        return dx * dx + dy * dy <= touchRadius() * touchRadius();
    }

    public boolean repositioning() {
        return repositioning;
    }

    public boolean panning() {
        return panning;
    }

    public boolean touched() {
        return activeId != NONE;
    }

    private float knobOffsetX, knobOffsetY;

    private float movableW() {
        return Math.max(0, viewW - insetL - insetR - 2 * cfg.joystickEdgePx);
    }

    private float movableH() {
        return Math.max(0, viewH - insetT - insetB - 2 * cfg.joystickEdgePx);
    }

    // ---- TouchRouter.Claim ------------------------------------------------

    @Override
    public boolean claimTouch(int id, float x, float y, long t) {
        if (!contains(x, y)) {
            return false;
        }
        if (activeId != NONE) {
            spare |= bit(id);
            return true;
        }
        activeId = id;
        startX = x;
        startY = y;
        lastX = x;
        lastY = y;
        panning = false;
        knobOffsetX = knobOffsetY = 0;
        final boolean doubleTap = isDoubleTap(x, y, t);
        if (doubleTap && !repositioning) {
            repositioning = true;
            savedX = posX;
            savedY = posY;
        }
        if (repositioning) {
            repositionDrag = true;
            repositionMoved = false;
            dragOffsetX = baseX() - x;
            dragOffsetY = baseY() - y;
            lastTapTime = -1;
        } else {
            repositionDrag = false;
        }
        changed();
        return true;
    }

    @Override
    public void claimMoved(int id, float x, float y, long t) {
        if (id != activeId) {
            return;
        }
        if (repositionDrag) {
            final float nx = x + dragOffsetX;
            final float ny = y + dragOffsetY;
            final float left = insetL + cfg.joystickEdgePx;
            final float top = insetT + cfg.joystickEdgePx;
            final float w = movableW();
            final float h = movableH();
            posX = w <= 0 ? 0 : clamp((nx - left) / w, 0, 1);
            posY = h <= 0 ? 0 : clamp((ny - top) / h, 0, 1);
            repositionMoved = true;
            changed();
            return;
        }
        if (mode == Mode.ORIGIN) {
            final float fromStartX = x - startX;
            final float fromStartY = y - startY;
            final float len = (float) Math.sqrt(fromStartX * fromStartX
                    + fromStartY * fromStartY);
            if (!panning && len <= cfg.joystickDeadzonePx) {
                return;
            }
            if (!panning) {
                panning = true;
                lastX = startX;
                lastY = startY;
            }
            final float dx = x - lastX;
            final float dy = y - lastY;
            lastX = x;
            lastY = y;
            if (dx != 0 || dy != 0) {
                if (pan != null) {
                    pan.panBy(dx, dy);
                }
                changed();
            }
            return;
        }
        final float dx = x - startX;
        final float dy = y - startY;
        final float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len <= cfg.joystickDeadzonePx) {
            stopPanning();
            knobOffsetX = knobOffsetY = 0;
            changed();
            return;
        }
        ux = dx / len;
        uy = dy / len;
        knobOffsetX = ux * cfg.joystickOffsetPx;
        knobOffsetY = uy * cfg.joystickOffsetPx;
        if (!panning) {
            panning = true;
            lastFrameTime = clock.getAsLong();
            scheduleFrame();
        }
        changed();
    }

    @Override
    public void claimEnded(int id, float x, float y, long t) {
        if (spare != 0 && (spare & bit(id)) != 0) {
            spare &= ~bit(id);
            return;
        }
        if (id != activeId) {
            return;
        }
        activeId = NONE;
        if (repositionDrag) {
            repositionDrag = false;
            if (repositionMoved) {
                repositioning = false;
                lastTapTime = -1;
                if (listener != null) {
                    listener.joystickMoved(posX, posY);
                }
            } else {
                lastTapTime = -1;
            }
            changed();
            return;
        }
        final boolean wasPanning = panning;
        stopPanning();
        knobOffsetX = knobOffsetY = 0;
        if (!wasPanning) {
            lastTapTime = t;
            lastTapX = x;
            lastTapY = y;
        } else {
            lastTapTime = -1;
        }
        changed();
    }

    @Override
    public void claimCancelled(long t) {
        if (repositioning) {
            cancelReposition();
        }
        stop();
    }

    private void stop() {
        activeId = NONE;
        spare = 0;
        stopPanning();
        knobOffsetX = knobOffsetY = 0;
        if (repositioning) {
            cancelReposition();
        }
        repositionDrag = false;
        repositionMoved = false;
        lastTapTime = -1;
        changed();
    }

    private void stopPanning() {
        panning = false;
        if (frameScheduled) {
            frameScheduled = false;
            scheduler.removeFrame(frame);
        }
    }

    private void cancelReposition() {
        posX = savedX;
        posY = savedY;
        repositioning = false;
        repositionDrag = false;
        repositionMoved = false;
        lastTapTime = -1;
        changed();
    }

    private boolean isDoubleTap(float x, float y, long t) {
        if (lastTapTime < 0) {
            return false;
        }
        final long dt = t - lastTapTime;
        final float dx = x - lastTapX;
        final float dy = y - lastTapY;
        return dt >= 0 && dt <= cfg.keyDoubleTapMs
                && dx * dx + dy * dy <= cfg.joystickTouchPx * cfg.joystickTouchPx;
    }

    private void scheduleFrame() {
        if (frameScheduled) {
            return;
        }
        frameScheduled = true;
        scheduler.postFrame(frame);
    }

    private void tick() {
        frameScheduled = false;
        if (!panning || !visible()) {
            return;
        }
        final long now = clock.getAsLong();
        float dt = (now - lastFrameTime) / 1000.0f;
        lastFrameTime = now;
        if (dt <= 0) {
            dt = 0.016f;
        } else if (dt > 0.04f) {
            dt = 0.04f;
        }
        final float speed = cfg.joystickSpeedPx
                * clamp(cfg.joystickSpeed, 0.25f, 3.0f);
        if (pan != null) {
            pan.panBy(ux * speed * dt, uy * speed * dt);
        }
        scheduleFrame();
    }

    private static long bit(int id) {
        return id >= 0 && id < 64 ? 1L << id : 0;
    }

    private void changed() {
        if (listener != null) {
            listener.joystickChanged();
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
