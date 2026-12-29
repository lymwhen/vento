// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * RT mode: the strict RDPEI channel for a single finger, with the second finger
 * taking the gesture over locally for pinch and pan.
 *
 * <p>With <em>remote multitouch</em> off (the default), the first finger is
 * forwarded to {@link StrictTouch} unchanged. When a second finger lands, the
 * remote contact is cancelled immediately and the two fingers drive the local
 * viewport instead; the remaining fingers never resume remote input until every
 * finger has lifted. With remote multitouch on, every finger is forwarded to
 * the strict channel and no local gesture is recognised.
 *
 * <p>This class deliberately has no mouse path: the local half only calls
 * {@link ZoomSink} and {@link Pan}, and the remote half is {@link StrictTouch}.
 */
public final class RemoteTouch implements TouchRouter.Listener {

    /** Local viewport pan, in screen pixels. */
    public interface Pan {
        void panBy(float screenDx, float screenDy);
    }

    private final StrictTouch strict;
    private final ZoomSink zoom;
    private final Pan pan;
    private final Scheduler scheduler;
    private final long firstFingerDelayMs;
    private final float firstFingerSlopPx;

    private boolean pending;
    private int pendingId;
    private float pendingX, pendingY;
    private long pendingT;
    private final Runnable sendPending = this::flushPending;

    private boolean wantedRemoteMultitouch;
    private boolean remoteMultitouch;
    private boolean active = true;

    private static final int MAX = Contacts.MAX;
    private final int[] ids = new int[MAX];
    private final float[] xs = new float[MAX];
    private final float[] ys = new float[MAX];
    private int count;

    private boolean localMulti;
    private boolean zoomActive;
    private float startDist;
    private float lastMidX, lastMidY;

    public RemoteTouch(StrictTouch strict, ZoomSink zoom, Pan pan) {
        this(strict, zoom, pan, null, 0, 0);
    }

    public RemoteTouch(StrictTouch strict, ZoomSink zoom, Pan pan,
                       Scheduler scheduler, long firstFingerDelayMs) {
        this(strict, zoom, pan, scheduler, firstFingerDelayMs, 0);
    }

    public RemoteTouch(StrictTouch strict, ZoomSink zoom, Pan pan,
                       Scheduler scheduler, long firstFingerDelayMs,
                       float firstFingerSlopPx) {
        this.strict = strict;
        this.zoom = zoom;
        this.pan = pan;
        this.scheduler = scheduler;
        this.firstFingerDelayMs = Math.max(0, firstFingerDelayMs);
        this.firstFingerSlopPx = Math.max(0, firstFingerSlopPx);
    }

    public StrictTouch strict() {
        return strict;
    }

    public boolean remoteMultitouch() {
        return remoteMultitouch;
    }

    /** Whether the current gesture is being handled locally. */
    public boolean localMulti() {
        return localMulti;
    }

    /**
     * The remote multitouch setting. It takes effect for the next gesture, not
     * one already on the glass.
     */
    public void setRemoteMultitouch(boolean on) {
        wantedRemoteMultitouch = on;
        if (count == 0) {
            remoteMultitouch = on;
        }
    }

    public void setActive(boolean active) {
        this.active = active;
        strict.setActive(active);
        if (!active) {
            cancelPending();
            strict.cancelAll();
            endLocalMulti();
            count = 0;
            remoteMultitouch = wantedRemoteMultitouch;
        }
    }

    public boolean active() {
        return active;
    }

    public void setChannel(int state) {
        strict.setChannel(state);
    }

    public int state() {
        return strict.state();
    }

    public Contacts contacts() {
        return strict.contacts();
    }

    public void forgetSession() {
        cancelPending();
        strict.forgetSession();
        endLocalMulti();
        count = 0;
        remoteMultitouch = wantedRemoteMultitouch;
    }

    public void cancelAll(long t) {
        cancelPending();
        strict.cancelAll();
        endLocalMulti();
        count = 0;
        remoteMultitouch = wantedRemoteMultitouch;
    }

    // ---- TouchRouter.Listener --------------------------------------------

    @Override
    public void touchBegan(int id, float x, float y, long t) {
        if (!active) {
            return;
        }
        if (count == 0) {
            remoteMultitouch = wantedRemoteMultitouch;
        }
        if (remoteMultitouch) {
            add(id, x, y);
            strict.touchBegan(id, x, y, t);
            return;
        }
        if (count == 0) {
            add(id, x, y);
            if (scheduler != null && firstFingerDelayMs > 0) {
                pending = true;
                pendingId = id;
                pendingX = x;
                pendingY = y;
                pendingT = t;
                scheduler.postDelayed(sendPending, firstFingerDelayMs);
            } else {
                strict.touchBegan(id, x, y, t);
            }
            return;
        }
        add(id, x, y);
        if (count == 2) {
            // The second finger takes the gesture. If the first contact is
            // still waiting out the two-finger grace window, drop it before it
            // ever reaches the far end; otherwise cancel the contact that is
            // already there.
            if (pending) {
                cancelPending();
            } else {
                strict.contacts().cancelAll();
            }
            startLocalMulti();
        } else if (count > 2) {
            // Three or more: keep the local takeover but pause transforms.
            // The next time two remain, the baseline is rebuilt.
        }
    }

    @Override
    public void touchMoved(int id, float prevX, float prevY, float x, float y, long t) {
        if (!active) {
            return;
        }
        if (remoteMultitouch) {
            final int slot = indexOf(id);
            if (slot >= 0) {
                xs[slot] = x;
                ys[slot] = y;
            }
            strict.touchMoved(id, prevX, prevY, x, y, t);
            return;
        }
        final int slot = indexOf(id);
        if (slot < 0) {
            return;
        }
        xs[slot] = x;
        ys[slot] = y;
        if (!localMulti) {
            if (pending && id == pendingId) {
                final float dx = x - pendingX;
                final float dy = y - pendingY;
                if (dx * dx + dy * dy <= firstFingerSlopPx * firstFingerSlopPx) {
                    pendingX = x;
                    pendingY = y;
                    return;
                }
                flushPending();
            }
            strict.touchMoved(id, prevX, prevY, x, y, t);
            return;
        }
        if (count == 2) {
            updateLocalMulti();
        }
    }

    @Override
    public void touchEnded(int id, float prevX, float prevY, float x, float y, long t) {
        if (!active) {
            return;
        }
        if (remoteMultitouch) {
            final int slot = indexOf(id);
            if (slot >= 0) {
                remove(slot);
            }
            strict.touchEnded(id, prevX, prevY, x, y, t);
            if (count == 0) {
                remoteMultitouch = wantedRemoteMultitouch;
            }
            return;
        }
        final int slot = indexOf(id);
        if (slot < 0) {
            return;
        }
        final int before = count;
        if (!localMulti && pending && id == pendingId) {
            flushPending();
        }
        remove(slot);
        if (!localMulti) {
            strict.touchEnded(id, prevX, prevY, x, y, t);
            if (count == 0) {
                remoteMultitouch = wantedRemoteMultitouch;
            }
            return;
        }
        if (count == 0) {
            endLocalMulti();
            remoteMultitouch = wantedRemoteMultitouch;
        } else if (count == 2 && before > 2) {
            rebaseLocalMulti();
        }
        // One finger left: freeze the picture and do not resume remote input.
    }

    @Override
    public void touchCancelled(long t) {
        if (!active) {
            return;
        }
        cancelPending();
        strict.touchCancelled(t);
        endLocalMulti();
        count = 0;
        remoteMultitouch = wantedRemoteMultitouch;
    }

    private void cancelPending() {
        if (!pending) {
            return;
        }
        pending = false;
        if (scheduler != null) {
            scheduler.removeCallbacks(sendPending);
        }
    }

    private void flushPending() {
        if (!pending) {
            return;
        }
        pending = false;
        if (scheduler != null) {
            scheduler.removeCallbacks(sendPending);
        }
        strict.touchBegan(pendingId, pendingX, pendingY, pendingT);
    }

    // ---- local multi-finger ----------------------------------------------

    private void startLocalMulti() {
        localMulti = true;
        if (count >= 2) {
            rebaseLocalMulti();
        }
    }

    private void rebaseLocalMulti() {
        if (count < 2) {
            return;
        }
        startDist = dist(0, 1);
        lastMidX = (xs[0] + xs[1]) / 2.0f;
        lastMidY = (ys[0] + ys[1]) / 2.0f;
        if (zoom != null) {
            zoom.scaleCentre(lastMidX, lastMidY);
            zoom.zoomBegan();
            zoomActive = true;
        }
    }

    private void updateLocalMulti() {
        if (count != 2 || startDist <= 0.0f) {
            return;
        }
        final float d = dist(0, 1);
        if (zoom != null && d > 0.0f) {
            zoom.zoomChanged(d / startDist);
        }
        final float mx = (xs[0] + xs[1]) / 2.0f;
        final float my = (ys[0] + ys[1]) / 2.0f;
        final float dx = mx - lastMidX;
        final float dy = my - lastMidY;
        if (pan != null && (dx != 0.0f || dy != 0.0f)) {
            pan.panBy(dx, dy);
        }
        lastMidX = mx;
        lastMidY = my;
    }

    private void endLocalMulti() {
        if (zoomActive && zoom != null) {
            zoom.zoomEnded();
        }
        zoomActive = false;
        localMulti = false;
        startDist = 0.0f;
    }

    private float dist(int a, int b) {
        final float dx = xs[a] - xs[b];
        final float dy = ys[a] - ys[b];
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void add(int id, float x, float y) {
        if (count >= MAX) {
            return;
        }
        ids[count] = id;
        xs[count] = x;
        ys[count] = y;
        count++;
    }

    private int indexOf(int id) {
        for (int i = 0; i < count; i++) {
            if (ids[i] == id) {
                return i;
            }
        }
        return -1;
    }

    private void remove(int slot) {
        for (int i = slot; i < count - 1; i++) {
            ids[i] = ids[i + 1];
            xs[i] = xs[i + 1];
            ys[i] = ys[i + 1];
        }
        count--;
    }
}
