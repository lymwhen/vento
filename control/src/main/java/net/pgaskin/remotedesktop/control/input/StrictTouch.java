// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * The touch mode that interprets nothing: every finger becomes a contact on the
 * far end's touch channel, and the stream is not read on the way through.
 *
 * <p>This is the strict RDPEI path, and it is deliberately smaller than
 * {@link GestureRecognizer} and {@link DirectTouch}, which are the two modes that
 * <em>do</em> read the stream — slop distances, tap windows, a long-press timer,
 * pinch thresholds, wheels made out of travelling fingers. Here the far end makes
 * those calls, because a Windows that is handed the contacts decides a double
 * click, a hold, a scroll, an inertia glide, a rubber band, a marquee and a pinch
 * by its own rules and for the application actually under the finger. Anything
 * this end recognised first would be our answer substituted for the far end's,
 * and would be wrong for the next window the user opens.
 *
 * <p>So there are no thresholds and no timers in this file, and that is not an
 * omission to fill in later: adding one would mean a finger being held back or
 * rewritten before the far end had a chance to say what it was. A queue that
 * merges positions and a send rate are performance and belong below, in the
 * session; a hold duration or a scroll-start distance is a gesture definition and
 * belongs above, in Windows.
 *
 * <p>Three things remain this end's, and they are here rather than in {@link
 * Contacts} because they are about the stream and the picture rather than the
 * channel:
 *
 * <ul>
 *   <li><b>where a finger is on the desktop</b>, through {@link Desktop}: the
 *       host's inverse of the transform it drew the picture with, applied per
 *       event so that a desktop that resized or a view that panned mid-stroke is
 *       accounted for rather than cached at the landing.
 *   <li><b>which points are not the desktop's</b>. The bands of {@link TapRegions}
 *       are drawn over the picture and belong to this app, so a finger landing in
 *       one is claimed here — through {@link TouchRouter.Claim}, before anything
 *       reaches the channel — and never becomes a contact. Claiming rather than
 *       discarding is what makes a band safe: a contact already down would have to
 *       be cancelled to give the tap back, and the desktop under the button would
 *       have been tapped.
 *   <li><b>the channel's state, as the session reports it</b>, which goes to
 *       {@link Contacts} and from there to {@link Contacts.Events}. Nothing else
 *       is inferred from it: the client does not decide that a pause means a
 *       finger lifted, and it never decides that a channel is missing so a mouse
 *       event may be sent instead.
 * </ul>
 *
 * <p>There is no way for anything in this class to send a mouse event. It is not
 * given one: {@link Desktop} offers no button, no wheel, no cursor, which is the
 * design rather than an oversight — see {@link Contacts} for what happens to a
 * finger that cannot go out as touch.
 */
public final class StrictTouch implements TouchRouter.Listener, TouchRouter.Claim, Contacts.Sink {

    /**
     * The host's two jobs: aim a screen point at the desktop, and put a contact on
     * the channel there.
     */
    public interface Desktop {
        /** The desktop x of a point on the picture. */
        float toDesktopX(float screenX);

        /** The desktop y of a point on the picture. */
        float toDesktopY(float screenY);

        /**
         * One contact's event at a place on the desktop. {@code contact} is the
         * finger's id, stable from its down to its up or cancel; {@code flags} one
         * of {@link Contacts#DOWN}, {@link Contacts#MOTION}, {@link
         * Contacts#UP}, {@link Contacts#CANCEL}.
         *
         * @return {@link Contacts#OK}, or the reason the channel did not take it
         */
        int sendTouch(int flags, int contact, int x, int y);
    }

    /** The app's own claim on points drawn over the desktop. */
    public interface Bands {
        /** Does a control of the host's own own this point? */
        boolean claims(float screenX, float screenY);

        /** The finger that {@link #claims} took has lifted without travelling. */
        void activate(float screenX, float screenY);
    }

    private final Desktop desktop;
    private final Bands bands;
    private final Contacts contacts;

    /**
     * The pointers claimed for a band, so their moves and lifts keep coming here
     * rather than to the listener. Claimed at the landing, released at the lift:
     * the bargain {@link TouchRouter} strikes with the mouse overlay.
     */
    private final int[] claimedId = new int[Contacts.MAX];
    private final float[] claimedX = new float[Contacts.MAX];
    private final float[] claimedY = new float[Contacts.MAX];
    private int claimed;
    /**
     * Whether this mode is the one in force. {@link TouchRouter} asks every
     * claimant about every new pointer whatever the mode, and the bands mean
     * something different to each of the three: the touchpad decides a band on
     * release and direct touch asks before it presses, both through their own
     * code. So the claim is offered only while this mode is running, and a finger
     * that lands during another mode stays that mode's business.
     * <p>On at the start, because a {@code StrictTouch} wired straight to a router
     * is that router's listener and the whole of it. {@link TouchModes}, which owns
     * the choice among three, says otherwise for it: a mode behind a switch has to
     * be told which side is thrown, including before the first switch.
     */
    private boolean active = true;

    public StrictTouch(Desktop desktop, Bands bands, Contacts.Events events) {
        this.desktop = desktop;
        this.bands = bands;
        this.contacts = new Contacts(this, events);
    }

    /** The contacts behind this mode: the channel's state, and what it is holding. */
    public Contacts contacts() {
        return contacts;
    }

    /** The channel's state: one of {@link Contacts}' four constants. */
    public int state() {
        return contacts.state();
    }

    /** The session's channel changed state; what it held is dealt with. */
    public void setChannel(int state) {
        contacts.setChannel(state);
    }

    /** The session is gone: nothing to send to, and nothing to carry into the next. */
    public void forgetSession() {
        contacts.forget();
        claimed = 0;
    }

    /** Stop everything, leaving no finger open at either end. */
    public void cancelAll() {
        contacts.cancelAll();
        claimed = 0;
    }

    /** Whether this mode is the one the router is feeding. */
    public void setActive(boolean active) {
        if (!active && claimed > 0) {
            claimed = 0; // the band fingers we held are being left behind
        }
        this.active = active;
    }

    public boolean active() {
        return active;
    }

    /** Whether any finger is being tracked, band or desktop. */
    public boolean busy() {
        return contacts.active() > 0 || claimed > 0;
    }

    // ---- Contacts.Sink ----------------------------------------------------

    /**
     * Pass a contact on. The positions are the desktop's already — converted at
     * the listener's edge, once per event — so this only hands them along: the
     * conversion is done where a screen point arrives, never a second time here.
     *
     * <p>Floored rather than rounded, at that one place: a desktop pixel is a band
     * of the picture under the scale, and rounding would land a finger across a
     * boundary it had not crossed. Not clamped, either: a finger that slid off the
     * edge of the view is a contact sliding off the edge of the picture, and the
     * session clamps it to the desktop, which is where a pointer would have been
     * stopped as well.
     */
    @Override
    public int send(int flags, int contact, int x, int y) {
        return desktop.sendTouch(flags, contact, x, y);
    }

    // ---- TouchRouter.Listener ---------------------------------------------

    @Override
    public void touchBegan(int id, float x, float y, long t) {
        contacts.down(id, at(x, true), at(y, false));
    }

    @Override
    public void touchMoved(int id, float prevX, float prevY, float x, float y, long t) {
        contacts.motion(id, at(x, true), at(y, false));
    }

    @Override
    public void touchEnded(int id, float prevX, float prevY, float x, float y, long t) {
        contacts.up(id, at(x, true), at(y, false));
    }

    /** The stream was taken away: everything open is closed, in order. */
    @Override
    public void touchCancelled(long t) {
        contacts.cancelAll();
        claimed = 0;
    }

    // ---- TouchRouter.Claim: the bands, before the channel can -------------

    @Override
    public boolean claimTouch(int id, float x, float y, long t) {
        if (!active || claimed == claimedId.length || !bands.claims(x, y)) {
            return false;
        }
        claimedId[claimed] = id;
        claimedX[claimed] = x;
        claimedY[claimed] = y;
        claimed++;
        return true;
    }

    @Override
    public void claimMoved(int id, float x, float y, long t) {
        final int slot = claimedIndexOf(id);
        if (slot >= 0) {
            claimedX[slot] = x;
            claimedY[slot] = y;
        }
    }

    /** A claimed finger lifted: the control it was held for gets its activation. */
    @Override
    public void claimEnded(int id, float x, float y, long t) {
        final int slot = claimedIndexOf(id);
        if (slot < 0) {
            return;
        }
        claimedRemove(slot);
        bands.activate(x, y);
    }

    @Override
    public void claimCancelled(long t) {
        claimed = 0;
    }

    // ---- the pieces --------------------------------------------------------

    /** A screen point, in the desktop's pixels: the frame the channel speaks. */
    private int at(float screen, boolean horizontal) {
        return (int) Math.floor(horizontal ? desktop.toDesktopX(screen)
                : desktop.toDesktopY(screen));
    }

    private int claimedIndexOf(int id) {
        for (int i = 0; i < claimed; i++) {
            if (claimedId[i] == id) {
                return i;
            }
        }
        return -1;
    }

    private void claimedRemove(int slot) {
        for (int i = slot; i < claimed - 1; i++) {
            claimedId[i] = claimedId[i + 1];
            claimedX[i] = claimedX[i + 1];
            claimedY[i] = claimedY[i + 1];
        }
        claimed--;
    }
}