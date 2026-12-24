// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * The fingers on the glass, as the contacts of a remote touch channel.
 *
 * <p>This is the whole of what the strict touch path does to a finger: it copies
 * it. A pointer that lands becomes a contact down, one that travels becomes an
 * update, one that lifts becomes a contact up, and the stream is not interpreted
 * on the way through. Clicks, double clicks, holds, the right button, scroll,
 * inertia, drags, rubber bands, marquee selections, pinch and zoom are things the
 * far end's Windows and applications make of the contacts they are handed, which
 * is what a touch channel is for; recognising any of them here would put our
 * answer where the far end's belonged, and would be wrong for the next
 * application the user opens.
 *
 * <p>So there are no thresholds and no timers in this class, and none is wanted.
 * A queue that merges positions and a frame rate are performance, and live below;
 * a slop distance, a tap window or a hold duration are gesture definitions, and
 * live above, at the far end.
 *
 * <p>What is kept is only what a channel needs and the glass does not offer:
 *
 * <ul>
 *   <li>which fingers are on the channel, so that an update never arrives after
 *       the close that ended it and a contact is never moved before it was put
 *       down — the ordering the protocol's own contact table depends on;
 *   <li>the count, because a channel holds a limited number of contacts, and a
 *       finger past that limit is refused and said so rather than turned into
 *       something else;
 *   <li>which contacts the far end still believes are down, because a finger
 *       that cannot be sent has to be dropped without leaving a press behind.
 * </ul>
 *
 * <p>Nothing here can send a mouse event and no state licenses one. Where a
 * finger cannot go out as touch, it does not go out: {@link Events} is told why,
 * and the interface reports what touch can do.
 *
 * <p>Positions are in the desktop's own pixels, which is the frame the channel
 * speaks. Converting the picture on screen into that frame is the host's job and
 * has to be the conversion the picture is drawn with, or a finger aims beside the
 * thing it touched.
 */
public final class Contacts {

    /**
     * The contacts a session's touch channel holds at once. FreeRDP's client
     * layer keeps its own table of exactly this size — {@code
     * FREERDP_MAX_TOUCH_CONTACTS}, the {@code contacts[]} of {@code
     * rdpClientContext} — and turns a finger past it away, so a contact taken
     * here always has somewhere to go there.
     */
    public static final int MAX = 10;

    // A touch channel's four states. The numbers are the backend's
    // VENTO_TOUCH_* ones, so a session's report goes to setChannel as it is.

    /** No channel: none offered, it failed, or it has gone. */
    public static final int UNAVAILABLE = 0;
    /** The session has not reached the point where the channel's state is known. */
    public static final int INITIALIZING = 1;
    /** Open, and taking contacts: the only state a finger goes out in. */
    public static final int READY = 2;
    /** Held, by the far end or by this end watching: nothing goes out. */
    public static final int PAUSED = 3;

    /** A contact's four events, spelled as the RDP backends take them. */
    public static final int DOWN = 1;
    public static final int UP = 2;
    public static final int MOTION = 4;
    public static final int CANCEL = 8;

    /** A session's answers, the backend's {@code VENTO_TOUCH_*}: only OK sent
     * the event. Kept as numbers rather than booleans because {@link #FULL} is
     * not a lost channel — what is on it is still there, and only the eleventh
     * finger is dropped, which is news the user should get in those words. */
    public static final int OK = 0;
    public static final int NO = 1;
    public static final int FULL = 2;
    public static final int ERROR = 3;

    /** Why a finger did not go out, for {@link Events#dropped}. */
    public static final int NOT_READY = 1; // the channel takes no fingers now
    public static final int OVERFULL = 2;  // the channel holds no more contacts
    public static final int REFUSED = 3;   // the channel would not take this one

    /** Where the contacts go. */
    public interface Sink {
        /**
         * Send one contact's event. {@code contact} is the finger's id, stable
         * from its down to its up or cancel; {@code flags} is one of the four.
         *
         * @return {@link #OK}, or the reason the event did not go out
         */
        int send(int flags, int contact, int x, int y);
    }

    /** What the interface is told, and all it may infer. */
    public interface Events {
        /** The channel's state: one of the four constants. */
        default void channelChanged(int state) {
        }

        /**
         * A finger that was not sent, or contacts that were dropped.
         *
         * <p>Where the reason is the channel's state it is said once per stretch
         * of that state rather than once per finger: tapping a desktop with no
         * touch channel should give the user one answer, not one per tap. A
         * capacity refusal is said every time, since it is a fact about the
         * finger that was turned away.
         *
         * @param reason one of {@link #NOT_READY}, {@link #OVERFULL}, {@link #REFUSED}
         * @param contact the finger it happened to, or -1 for all of them
         */
        default void dropped(int reason, int contact) {
        }
    }

    /**
     * One contact, in three answers.
     *
     * <p>{@code live} is the glass's business: the finger has landed and not
     * lifted. {@code sent} is the channel's: it has a down for this finger and
     * has not seen its close. The two differ whenever a finger ends while nothing
     * can be sent, which is exactly the case that leaves a desktop holding a
     * finger nobody is touching, so a slot stays held until both are settled —
     * the finger is gone <em>and</em> the close has gone out.
     */
    private final int[] ids = new int[MAX];
    private final int[] xs = new int[MAX];
    private final int[] ys = new int[MAX];
    private final boolean[] live = new boolean[MAX];
    private final boolean[] sent = new boolean[MAX];
    /** The close owed once the channel can send again: {@link #UP} or {@link #CANCEL}. */
    private final int[] close = new int[MAX];
    private int count;

    private final Sink sink;
    private final Events events;

    private int channel = INITIALIZING;
    /**
     * A finger has been refused for the channel's state since that state began.
     * Reset with every state change, so a channel that comes back and goes again
     * says so again.
     */
    private boolean warned;
    /**
     * Contacts are being closed because the channel is going away rather than
     * because fingers lifted. A close of that kind cannot be the refusal that
     * reports the channel gone, or losing a channel would report it twice.
     */
    private boolean closing;

    public Contacts(Sink sink, Events events) {
        this.sink = sink;
        this.events = events;
    }

    /** The channel's state, as the session last reported it. */
    public int state() {
        return channel;
    }

    /** Whether a finger can be sent right now. */
    public boolean ready() {
        return channel == READY;
    }

    /** Fingers on the glass, tracked whether or not the channel has them. */
    public int active() {
        return liveCount();
    }

    /** Contacts the channel believes are down. */
    public int owed() {
        int n = 0;
        for (int i = 0; i < count; i++) {
            if (sent[i]) {
                n++;
            }
        }
        return n;
    }

    /** The finger in the {@code i}th place, for a readout of what is held. */
    public int idAt(int i) {
        return i >= 0 && i < count ? ids[i] : -1;
    }

    /**
     * The session's touch channel changed state.
     *
     * <p>Two different things follow from the two kinds of change, and the
     * difference is the far end's rather than ours to make:
     *
     * <ul>
     *   <li><b>paused</b> — the channel is still there and the contacts in it
     *       still are, so nothing is cancelled: sending stops, the fingers stay
     *       tracked, and a finger that lifts during the pause is owed a close
     *       which goes out the moment the channel comes back. A pause is not a
     *       reason to tell the far end a finger left when it may not have.
     *   <li><b>unavailable</b> — the channel is gone, and whatever was on it
     *       went with it, so the contacts are dropped rather than closed: the
     *       next connection negotiates a new table and the ids made for the old
     *       one are not carried into it.
     * </ul>
     */
    public void setChannel(int state) {
        if (state == channel) {
            return;
        }
        final boolean was = channel == READY;
        channel = state;
        warned = false;
        events.channelChanged(state);
        if (state == READY) {
            if (!was) {
                flushOwedCloses();
            }
        } else if (state == UNAVAILABLE) {
            dropAll();
        }
    }

    /** A finger landed: {@code id} is the glass's pointer id. */
    public void down(int id, int x, int y) {
        final int held = indexOf(id);
        if (held >= 0 && live[held]) {
            // The glass restarted a pointer without lifting it, which it does
            // when a stream is retargeted. Close what was there first, or the
            // same id would go down twice and the far end would hold both.
            lift(held, x, y, CANCEL);
        }
        if (indexOf(id) >= 0) {
            // The finger lifted while nothing could be sent and its close is
            // owed. It is not forgotten, because the far end believes it is
            // down: this landing is refused, and the close goes out as soon as
            // the channel can carry it, which leaves the far end holding nothing.
            if (!warned) {
                warned = true;
                events.dropped(NOT_READY, id);
            }
            return;
        }
        if (channel != READY) {
            if (!warned) {
                warned = true;
                events.dropped(NOT_READY, id);
            }
            return;
        }
        final int slot = freeSlot();
        if (slot < 0) {
            // Every place is held by a finger the far end still believes is
            // down, or by one whose close has not gone out yet. Either way this
            // finger has nowhere to be sent, and saying so is the only answer
            // that is not a mouse event.
            events.dropped(OVERFULL, id);
            return;
        }
        ids[slot] = id;
        xs[slot] = x;
        ys[slot] = y;
        live[slot] = true;
        close[slot] = UP;
        count = Math.max(count, slot + 1);
        final int answer = send(DOWN, id, x, y);
        if (answer == OK) {
            sent[slot] = true;
            return;
        }
        // The finger never reached the channel, so its place is free again and
        // the glass's record of it is dropped with it: nothing about it is owed.
        release(slot);
        if (answer == FULL) {
            // Said in its own words, and this finger's: the channel is up and the
            // contacts on it stay. A silent refusal would read as the far end
            // ignoring the hand.
            events.dropped(OVERFULL, id);
            return;
        }
        lostChannel(id, answer);
    }

    /** A finger moved. One that was never sent is not sent now. */
    public void motion(int id, int x, int y) {
        final int slot = indexOf(id);
        if (slot < 0) {
            return;
        }
        xs[slot] = x;
        ys[slot] = y;
        if (!sent[slot] || !live[slot] || channel != READY) {
            return; // its down never went out, or nothing can be sent yet
        }
        final int answer = send(MOTION, id, x, y);
        if (answer != OK) {
            sent[slot] = false;
            close[slot] = CANCEL;
            lostChannel(id, answer);
        }
    }

    /** A finger lifted, which ends only that finger. */
    public void up(int id, int x, int y) {
        final int slot = indexOf(id);
        if (slot >= 0) {
            lift(slot, x, y, UP);
        }
    }

    /**
     * The stream was taken away: a focus loss, a system gesture, the view going
     * away. Every finger is lifted whether or not the glass said so, and every
     * contact the channel has is closed, in the order the fingers landed.
     */
    public void cancelAll() {
        for (int slot = 0; slot < count; slot++) {
            if (live[slot]) {
                lift(slot, xs[slot], ys[slot], CANCEL);
            }
        }
    }

    /**
     * The session is gone: nothing to send to, nothing to leave behind, and no
     * answer about the next one's channel either. Back to {@link #INITIALIZING},
     * because a reconnection has to confirm a channel again before a finger goes
     * out; the ids made for the old one mean nothing to the new table.
     */
    public void forget() {
        clear();
        if (channel != INITIALIZING) {
            channel = INITIALIZING;
            warned = false;
            events.channelChanged(channel);
        }
    }

    /** Empty the table, and say nothing about the channel. */
    private void clear() {
        count = 0;
        for (int i = 0; i < MAX; i++) {
            ids[i] = -1;
            live[i] = false;
            sent[i] = false;
            close[i] = UP;
        }
    }

    // ---- the innards ------------------------------------------------------

    /**
     * A finger left the glass. Its close goes out if the channel can take it and
     * had the contact; otherwise it is owed, and the slot waits.
     */
    private void lift(int slot, int x, int y, int flags) {
        xs[slot] = x;
        ys[slot] = y;
        live[slot] = false;
        close[slot] = flags;
        if (!sent[slot]) {
            release(slot); // the channel never had it
            return;
        }
        if (channel != READY) {
            return; // owed, and said when the channel comes back
        }
        final int answer = send(flags, ids[slot], x, y);
        final int contact = ids[slot];
        sent[slot] = false;
        release(slot);
        if (answer != OK && !(answer == NO && channel != READY)) {
            // NO from a channel already known not to be ready is not news, which
            // is the common case here: the close goes out after the state report
            // that made it impossible to send.
            lostChannel(contact, answer);
        }
    }

    /** The closes that piled up while the channel was paused, oldest first. */
    private void flushOwedCloses() {
        for (int slot = 0; slot < count; slot++) {
            if (sent[slot] && !live[slot]) {
                final int contact = ids[slot];
                final int answer = send(close[slot], contact, xs[slot], ys[slot]);
                if (answer != OK) {
                    // The channel said ready and is not; said as much, which
                    // drops what remains with it.
                    sent[slot] = false;
                    lostChannel(contact, answer);
                    return;
                }
                sent[slot] = false;
            }
        }
        compact();
    }

    /**
     * The channel is gone: close what it had, in order, and forget it. There may
     * be nobody left to receive the closes, which is why they are tried once and
     * not counted afterwards — a channel that opens again is a new table.
     */
    private void dropAll() {
        closing = true;
        try {
            for (int slot = 0; slot < count; slot++) {
                if (sent[slot]) {
                    send(CANCEL, ids[slot], xs[slot], ys[slot]);
                }
            }
        } finally {
            closing = false;
        }
        // The contacts are this end's to forget — the channel that held them is
        // gone — but the state is not: UNAVAILABLE is the fact the client has to
        // be able to read back, and is what the next finger will be refused with.
        clear();
    }

    /**
     * The channel, believed ready, would not take an event, so it is not ready.
     * Everything it held goes with it, which is also what stops the other fingers
     * on the glass from sending anything further.
     */
    private void lostChannel(int contact, int answer) {
        if (closing) {
            return;
        }
        final int state = channel;
        setChannel(UNAVAILABLE);
        if (state == UNAVAILABLE) {
            return; // already said
        }
        if (!warned) {
            warned = true;
            events.dropped(answer == FULL ? OVERFULL : REFUSED, contact);
        }
    }

    private int send(int flags, int contact, int x, int y) {
        return sink.send(flags, contact, x, y);
    }

    /** A state's name, for a log line rather than a number. */
    public static String stateName(int state) {
        switch (state) {
            case UNAVAILABLE:
                return "unavailable";
            case INITIALIZING:
                return "initializing";
            case READY:
                return "ready";
            case PAUSED:
                return "paused";
            default:
                return "?" + state;
        }
    }

    /** A drop's reason, likewise. */
    public static String droppedName(int reason) {
        switch (reason) {
            case NOT_READY:
                return "not-ready";
            case OVERFULL:
                return "overfull";
            case REFUSED:
                return "refused";
            default:
                return "?" + reason;
        }
    }

    private int indexOf(int id) {
        for (int i = 0; i < count; i++) {
            if (ids[i] == id) {
                return i;
            }
        }
        return -1;
    }

    private int liveCount() {
        int n = 0;
        for (int i = 0; i < count; i++) {
            if (live[i]) {
                n++;
            }
        }
        return n;
    }

    /** A place with nothing in it, or the table's next one. */
    private int freeSlot() {
        for (int i = 0; i < count; i++) {
            if (ids[i] < 0) {
                return i;
            }
        }
        return count < MAX ? count : -1;
    }

    /** A contact this end is finished with; its place is free again. */
    private void release(int slot) {
        ids[slot] = -1;
        live[slot] = false;
        sent[slot] = false;
        close[slot] = UP;
        if (slot == count - 1) {
            count--;
        }
    }

    /** Shorten the table after the closes went out, so a full one is really full. */
    private void compact() {
        while (count > 0 && ids[count - 1] < 0) {
            count--;
        }
    }
}