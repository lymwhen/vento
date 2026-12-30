// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control;

import net.pgaskin.remotedesktop.control.input.Button;
import net.pgaskin.remotedesktop.control.input.Config;
import net.pgaskin.remotedesktop.control.input.MouseSink;
import net.pgaskin.remotedesktop.control.input.Scheduler;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the gesture layer's screen-space deltas into absolute remote-desktop
 * pointer events. Ported from RealVNC Viewer's cursor driver.
 *
 * <p>The cursor moves in <em>desktop</em> space and is clamped to the
 * framebuffer. The viewport stays put while the pointer crosses the visible
 * picture and follows it only once it nears an edge, through
 * {@link Viewport#keepVisible}. {@link Viewport#centreOn} is still the
 * centre-follow used to place or re-centre the pointer on zoom.
 *
 * <p>Unlike the original, motion is coalesced to one pointer event per frame
 * (button changes always flush immediately, so a wheel click's down/up pair is
 * never collapsed).
 */
public final class CursorController implements MouseSink {

    public interface PointerSink {
        /** Absolute position in desktop coords, plus the current button mask. */
        void pointerEvent(float x, float y, int buttons);

        /**
         * How far the pointer moved, in whole desktop pixels, for a far end that
         * owns the cursor (see {@link CursorController#setRelative}). Defaulted
         * because a sink that never asks for relative mode never sees one.
         */
        default void pointerEventRelative(int dx, int dy, int buttons) {
        }
    }

    public interface Listener {
        void onCursorChanged();

        /**
         * Every button in {@link Button#CLICK_MASK} has just been let go,
         * whichever source was holding them, so a click or a drag has ended. The
         * wheel's pseudo-buttons are not among them: a scroll is not a click.
         *
         * <p>Separate from {@link #onCursorChanged} because that one fires for
         * every movement as well, and because this is an <em>edge</em>: the host
         * acts on the moment, not on the state. Defaulted, since a host with
         * nothing to consume never asks.
         */
        default void onButtonsReleased() {
        }
    }

    private final Config cfg;
    private final Viewport viewport;
    private final PointerSink out;
    private Listener listener;

    private float x, y; // desktop coords

    private int buttons; // the union of every source's mask: what the remote is told
    private int clicking; // the same, wheel excluded, for the edge in clickEdge
    private final List<int[]> sources = new ArrayList<>();
    private final int[] own = newSourceMask();

    private boolean relative; // the far end owns the cursor, so x and y mean nothing

    // Motion owed to the far end, in desktop pixels, not yet whole. The wire
    // carries integers, and a slow drag is a stream of deltas each smaller than
    // one, so rounding every event on its own would send nothing at all.
    private float owedX, owedY;

    private final Scheduler scheduler;
    private boolean framePending;
    private final Runnable frameCallback = () -> {
        framePending = false;
        emit();
    };

    private int eventCount;
    private int suppressedCount;

    // The last triple handed to out, for the dedupe.
    private float sentX, sentY;
    private int sentButtons;
    private boolean everSent;

    public CursorController(Config cfg, Viewport viewport, PointerSink out, Scheduler scheduler) {
        this.cfg = cfg;
        this.viewport = viewport;
        this.out = out;
        this.scheduler = scheduler;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /**
     * Which end owns the cursor.
     *
     * <p>Relative means the far end does, and the centre-follow behaviour in
     * {@link #mouseMove} stops running: the deltas go out as deltas, {@link #x}
     * and {@link #y} stand still, and the viewport has nothing to follow. What
     * survives is everything that was about the finger rather than the cursor:
     * the gesture recognition, the button masks, the wheel, and bump scroll,
     * which measures the finger against the edge of the <em>screen</em>.
     * {@code ARCHITECTURE.md} §3.16 has the rest.
     */
    public void setRelative(boolean relative) {
        if (this.relative == relative) {
            return;
        }
        this.relative = relative;
        owedX = 0;
        owedY = 0;
        // Whatever was last sent describes the other kind of session, and in
        // relative mode a "same as last time" test would swallow a real repeat
        // of the same delta.
        everSent = false;
        changed();
    }

    public boolean isRelative() {
        return relative;
    }

    public float x() {
        return x;
    }

    public float y() {
        return y;
    }

    public int buttons() {
        return buttons;
    }

    public float screenX() {
        return viewport.toScreenX(x);
    }

    public float screenY() {
        return viewport.toScreenY(y);
    }

    /** Number of pointer events emitted so far (for the HUD). */
    public int eventCount() {
        return eventCount;
    }

    /** Events the dedupe swallowed because nothing had changed (for the HUD). */
    public int suppressedCount() {
        return suppressedCount;
    }

    public void setPosition(float dx, float dy) {
        x = Viewport.clamp(dx, 0, viewport.desktopWidth() - 1);
        y = Viewport.clamp(dy, 0, viewport.desktopHeight() - 1);
        viewport.centreOn(x, y);
        changed();
    }

    /**
     * vento: put the cursor somewhere without asking the window to follow it, which
     * is what an absolute touch mode does. {@link #setPosition} is the
     * centre-follow, and the centre-follow is the touchpad's whole trick for reaching
     * past the edge of the screen: a finger aimed at a point it can already see does
     * not want that point to move out from under it, and sliding the desktop would
     * mean the place it pressed is no longer the place it pressed. Only this end's
     * cursor moves, and the far end is told where it is, exactly as a move would.
     *
     * <p>Nothing here re-centres, so the focus the viewport derives its origin from
     * stands: a pan made by {@link Viewport#panBy} survives, which is how a desktop
     * bigger than the window is navigated in this mode at all.
     */
    public void placeAt(float dx, float dy) {
        if (relative) {
            return; // the far end owns the cursor, and this end's x and y are stale
        }
        x = Viewport.clamp(dx, 0, viewport.desktopWidth() - 1);
        y = Viewport.clamp(dy, 0, viewport.desktopHeight() - 1);
        post();
        changed();
    }

    /**
     * The window the desktop gets has changed shape (an overlay came up, the
     * IME appeared, a system bar went away), and the picture must not jump.
     *
     * <p>It would otherwise, and by half the inset. The pointer stays on the
     * same desktop pixel and the picture stays where it was; only if the
     * pointer would end up behind the inset does the viewport move just enough
     * to keep it visible ({@link Viewport#keepVisible}). Re-centring on the
     * cursor instead would slide the whole picture every time the overlay is
     * shown or hidden.
     *
     * <p>All of which is about a cursor this end owns. Where the far end does,
     * {@link #x} and {@link #y} stand still and mean nothing, so there is
     * nothing here to keep in the middle of anything, and the viewport is
     * following its own focus, which a pinch has been moving ({@code
     * Viewport.panBy}). Re-centring that on the cursor would throw the pan away,
     * which is the whole of how a desktop is navigated in that mode.
     */
    public void setInsets(int left, int top, int right, int bottom) {
        if (relative) {
            viewport.setInsets(left, top, right, bottom);
            // The scale correction below, and nothing else: a window that grew
            // can leave the picture smaller than the space for it either way.
            viewport.centreOn(viewport.focusX(), viewport.focusY(),
                    Math.max(viewport.getScale(), viewport.minScale()));
            changed();
            return;
        }
        viewport.setInsets(left, top, right, bottom);
        // A window that grew can leave the picture smaller than the space for
        // it; nothing else here changes the scale.
        if (viewport.getScale() < viewport.minScale()) {
            viewport.centreOn(x, y, viewport.minScale());
        }
        // The pointer is the thing that stays put when an overlay appears; the
        // picture moves only if the pointer would otherwise be hidden behind
        // the inset.
        viewport.keepVisible(x, y, 0, 0);
        changed();
    }

    /** CursorDriver.b: put the cursor back at the middle of the viewport. */
    public void centreCursor(boolean send) {
        x = Viewport.clamp(viewport.toDesktopX(viewport.centreScreenX()),
                0, viewport.desktopWidth() - 1);
        y = Viewport.clamp(viewport.toDesktopY(viewport.centreScreenY()),
                0, viewport.desktopHeight() - 1);
        if (send && !relative) {
            post();
        }
        viewport.centreOn(x, y);
        changed();
    }

    // ---- MouseSink --------------------------------------------------------

    @Override
    public void mouseMove(float dx, float dy) {
        final float s = viewport.getScale();
        if (relative) {
            // Still divided by the scale: a finger crossing a zoomed-in screen
            // covers fewer desktop pixels than the same finger at 1×, and that
            // is as true of a delta as of a position.
            owedX += dx / s;
            owedY += dy / s;
            post();
            changed();
            return;
        }
        x = Viewport.clamp(x + dx / s, 0, viewport.desktopWidth() - 1);
        y = Viewport.clamp(y + dy / s, 0, viewport.desktopHeight() - 1);
        post();
        // The pointer moves across the visible picture first; the viewport
        // follows only once it nears the edge, and never past the desktop.
        viewport.keepVisible(x, y,
                viewport.contentWidth() * cfg.edgePanFraction,
                viewport.contentHeight() * cfg.edgePanFraction);
        changed();
    }

    @Override
    public void mouseDown(int mask) {
        press(own, mask);
    }

    @Override
    public void mouseUp(int mask) {
        unpress(own, mask);
    }


    // ---- button sources ---------------------------------------------------

    /**
     * A second, independent producer of button presses, such as the mouse
     * overlay.
     *
     * <p>One owner of the mask cannot mean "last writer wins": the overlay holds
     * {@code LEFT} for a long drag, and a tap on the touchpad during it makes
     * the gesture layer press {@code LEFT} and release it 250 ms later, dropping
     * whatever was being dragged. So each producer keeps its own mask and the
     * remote is told the union: a button stays down until every source holding
     * it lets go.
     */
    public MouseSink newButtonSource() {
        final int[] mask = newSourceMask();
        return new MouseSink() {
            @Override
            public void mouseMove(float dx, float dy) {
                CursorController.this.mouseMove(dx, dy);
            }

            @Override
            public void mouseDown(int m) {
                press(mask, m);
            }

            @Override
            public void mouseUp(int m) {
                unpress(mask, m);
            }

        };
    }

    private int[] newSourceMask() {
        final int[] m = new int[1];
        sources.add(m);
        return m;
    }

    // A button is part of what the cursor is, so a listener hears about one the
    // same way it hears about a move: after the event has gone, since the sink
    // may act on it. A host that draws the pointer's buttons, or one whose
    // "remote" is the same process and so sends no frame back, has nothing else
    // to repaint on: a press with no movement is invisible without this.
    private void press(int[] source, int mask) {
        source[0] |= mask;
        union();
        flush();
        clickEdge();
        changed();
    }

    private void unpress(int[] source, int mask) {
        source[0] &= ~mask;
        union();
        flush();
        clickEdge();
        changed();
    }

    // After the flush, so that whatever the host does about the click (letting
    // go of a modifier it was holding for it) reaches the far end after the
    // click itself rather than in the middle of it.
    private void clickEdge() {
        final int now = buttons & Button.CLICK_MASK;
        final int was = clicking;
        clicking = now;
        if (was != 0 && now == 0 && listener != null) {
            listener.onButtonsReleased();
        }
    }

    private void union() {
        int m = 0;
        for (int[] s : sources) {
            m |= s[0];
        }
        buttons = m;
    }

    // ---- event plumbing ---------------------------------------------------

    private void post() {
        if (!cfg.coalescePointerEvents) {
            emit();
            return;
        }
        if (!framePending) {
            framePending = true;
            scheduler.postFrame(frameCallback);
        }
    }

    private void flush() {
        if (framePending) {
            framePending = false;
            scheduler.removeFrame(frameCallback);
        }
        emit();
    }

    /**
     * Hand the current state to the remote, unless it is byte-for-byte what the
     * remote was last told. Only the wire message is skipped; the local cursor
     * and viewport have already been updated by the caller.
     */
    private void emit() {
        if (relative) {
            emitRelative();
            return;
        }
        if (cfg.dedupePointerEvents && everSent
                && x == sentX && y == sentY && buttons == sentButtons) {
            suppressedCount++;
            return;
        }
        everSent = true;
        sentX = x;
        sentY = y;
        sentButtons = buttons;
        eventCount++;
        out.pointerEvent(x, y, buttons);
    }

    /**
     * The relative half of {@link #emit}: send what is owed, keep the fraction.
     *
     * <p>The dedupe is the other one's mirror image: nothing has changed if
     * there is no movement owed and the mask has not changed. A second delta
     * identical to the first is a second real movement, and dropping it would
     * make a steady drag stop after one frame.
     */
    private void emitRelative() {
        final int dx = (int) owedX;
        final int dy = (int) owedY;
        if (dx == 0 && dy == 0 && everSent && buttons == sentButtons) {
            suppressedCount++;
            return;
        }
        owedX -= dx;
        owedY -= dy;
        everSent = true;
        sentButtons = buttons;
        eventCount++;
        out.pointerEventRelative(dx, dy, buttons);
    }

    private void changed() {
        if (listener != null) {
            listener.onCursorChanged();
        }
    }

    public String buttonsName() {
        return Button.maskName(buttons);
    }
}
