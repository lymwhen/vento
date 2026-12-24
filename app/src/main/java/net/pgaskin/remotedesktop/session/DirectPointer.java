// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop.session;

import net.pgaskin.remotedesktop.backend.Backend;
import net.pgaskin.remotedesktop.control.CursorController;
import net.pgaskin.remotedesktop.control.Viewport;
import net.pgaskin.remotedesktop.control.input.DirectSink;
import net.pgaskin.remotedesktop.control.input.MouseSink;

/**
 * The direct-touch mode's hands on the desktop: a place on the screen becomes a
 * place on the remote desktop, and a button becomes a claim of this mode's own on
 * the pointer the far end was told about.
 *
 * <p>It lives beside {@link SessionView} rather than inside it for the same reason
 * {@code Mirror} and {@code SoftInput} do: the view is the upstream's file, and
 * this is one concern with a small interface — where the pointer is, what it
 * holds, what the window does — that has nothing to do with drawing a framebuffer.
 *
 * <p>Two things it exists to keep apart.
 *
 * <p>A screen point is not a desktop point. The picture is scaled and offset, and
 * shrunk further by an inset or the keyboard, so every touch is converted through
 * {@link Viewport} — and the conversion is deliberately <em>not</em> followed by
 * the viewport re-centring on the result. That is what {@link
 * CursorController#setPosition} does, and it is the touchpad's way of reaching
 * past the edge of the screen; here it would slide the desktop out from under a
 * finger that had just named a point on it, and the click would land somewhere
 * else than where it was aimed.
 *
 * <p>And its buttons are its own {@link CursorController#newButtonSource source}
 * rather than the gesture layer's, so that a left button held by the mouse overlay
 * is not let go when this finger's tap ends. The overlay, a physical mouse and
 * this are three producers of three buttons, which is why the cursor driver
 * unions them at all.
 */
final class DirectPointer implements DirectSink {

    /** The parts of the session that are the view's rather than the mode's. */
    interface Host {
        /** The picture has to be drawn again. */
        void repaint();

        /**
         * A control of the view's owns this point and would take the tap: one of
         * the bands, on a session that can still use it. Asked when the finger
         * lands, because pressing first and asking afterwards would already have
         * clicked the desktop the band is drawn over.
         */
        boolean regionClaims(float screenX, float screenY);

        /** The tap that claim was held for has come in. */
        void regionActivate(float screenX, float screenY);
    }

    private final Viewport viewport;
    private final CursorController cursor;
    private final MouseSink buttons;
    private final Host host;
    /** vento: where a finger goes when the session can take one as touch. */
    private final Backend backend;

    DirectPointer(Viewport viewport, CursorController cursor, Host host, Backend backend) {
        this.viewport = viewport;
        this.cursor = cursor;
        this.buttons = cursor.newButtonSource();
        this.host = host;
        this.backend = backend;
    }

    @Override
    public void placeAt(float screenX, float screenY) {
        cursor.placeAt(viewport.toDesktopX(screenX), viewport.toDesktopY(screenY));
        // The listener does this too, on the cursor's own account, but only where
        // the far end has a cursor to report: an aim that changes nothing at the
        // far end changes nothing here either, and a still desktop sends nothing.
        host.repaint();
    }

    @Override
    public void mouseMove(float dx, float dy) {
        buttons.mouseMove(dx, dy);
    }

    @Override
    public void mouseDown(int mask) {
        buttons.mouseDown(mask);
    }

    @Override
    public void mouseUp(int mask) {
        buttons.mouseUp(mask);
    }

    // vento: the finger goes to the backend as desktop pixels, which is the
    // frame its touch channel speaks; the answer says whether it went out as
    // touch at all, and a refusal is the mode's cue to scroll with the wheel.
    @Override
    public boolean touch(int flags, int finger, float screenX, float screenY) {
        return backend.touch(flags, finger,
                (int) Math.floor(viewport.toDesktopX(screenX)),
                (int) Math.floor(viewport.toDesktopY(screenY))) == Backend.TOUCH_OK;
    }

    @Override
    public void panBy(float screenDx, float screenDy) {
        viewport.panBy(screenDx, screenDy);
        host.repaint();
    }

    @Override
    public boolean canPan() {
        // The same test the viewport's own clamp makes: an axis where the desktop
        // is smaller than the window has one place to be, and does not move.
        final float scale = viewport.getScale();
        return viewport.desktopWidth() * scale > viewport.contentWidth()
                || viewport.desktopHeight() * scale > viewport.contentHeight();
    }

    @Override
    public boolean regionAt(float screenX, float screenY) {
        return host.regionClaims(screenX, screenY);
    }

    @Override
    public void regionTapped(float screenX, float screenY) {
        host.regionActivate(screenX, screenY);
    }
}