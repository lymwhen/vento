// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop.session;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import net.pgaskin.remotedesktop.R;
import net.pgaskin.remotedesktop.backend.Backend;
import net.pgaskin.remotedesktop.control.Viewport;
import net.pgaskin.remotedesktop.control.input.Contacts;
import net.pgaskin.remotedesktop.control.input.StrictTouch;

/**
 * The strict touch channel, on this side of the screen: the mode, the desktop it
 * sends to, and the one line the user is told when a finger cannot go out.
 *
 * <p>It exists so that the strict path costs {@link SessionView} a field, a
 * construction and four one-line calls, rather than a page of branches in a file
 * that belongs to upstream. Everything about touch that is not the view's own —
 * the conversion, the refusal, what to say about it — is here.
 *
 * <p><b>A screen point is not a desktop point.</b> The two axis answers go to
 * {@link Viewport}, which is the thing that scaled, offset and inset the picture:
 * the numbers that aim a finger are the numbers that drew what the finger touched,
 * including after a zoom, a rotation, an inset from the keyboard or a resize of the
 * far desktop. Nothing is re-derived here, because a second copy of a transform is a
 * second chance to disagree with the first, and the way that shows up is a tap
 * landing beside the thing it was aimed at — at one zoom and one aspect ratio, and
 * not at another.
 *
 * <p><b>A refusal is reported, not replaced.</b> {@link Backend#touch} answers
 * whether an event reached the channel, and {@link Backend#touchState} says what the
 * channel is doing; both go to {@link Contacts}, which is where a finger that
 * cannot be sent stops being this end's problem. There is no path from this class to
 * a mouse event — no cursor, no button, no wheel — and that is the design rather
 * than an omission: see {@link StrictTouch}.
 *
 * <p><b>The state is asked as well as heard.</b> A session reports its channel as it
 * changes, and this screen hears that; but a channel can open and close while the
 * queue is not being read, and a screen that starts taking fingers afterwards would
 * be taking them against a state it never heard about. {@link #prime} asks the
 * session where it stands, which is why the state is both an event and a polled
 * answer.
 */
final class TouchChannel implements StrictTouch.Desktop, StrictTouch.Bands, Contacts.Events {

    /** The view's own answers, which are the view's and not this class's. */
    interface Host {
        /** The picture has to be drawn again: a control's state changed. */
        void repaint();

        /** Does one of the view's bands own this screen point? */
        boolean bandClaims(float screenX, float screenY);

        /** A band's finger lifted where it landed: the control is due its activation. */
        void bandActivate(float screenX, float screenY);

        /** Something about touch the user should be told, in one line. */
        void touchNotice(String text);

        /** A touch went to the remote picture, so the remote focus may have moved. */
        void externalTouch();
    }

    /** How long a line about the channel stays on screen, ms. */
    private static final long NOTICE_MS = 6000;
    private static final long CAPACITY_MS = 4000;
    /** A reconnect can report the old channel closed just before READY again. */
    private static final long CLOSED_SETTLE_MS = 1200;
    private static final String TAG = "ToRDP-Touch";

    private final Context ctx;
    private final Viewport viewport;
    private final Backend backend;
    private final Host host;
    private final StrictTouch mode;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** The last notice's text, so a stretch of one state is said once. */
    private String notice;
    private long noticeUntil;
    private String pendingNotice;
    private final Runnable announcePending = () -> {
        final String text = pendingNotice;
        pendingNotice = null;
        if (text != null) {
            tell(text, NOTICE_MS);
        }
    };
    /** Whether the channel has ever been ready in this session. */
    private boolean seenReady;

    TouchChannel(Context ctx, Viewport viewport, Backend backend, Host host) {
        this.ctx = ctx.getApplicationContext();
        this.viewport = viewport;
        this.backend = backend;
        this.host = host;
        this.mode = new StrictTouch(this, this, this);
    }

    /** The mode, for {@link TouchModes} to be handed the listener and claim. */
    StrictTouch mode() {
        return mode;
    }

    // ---- StrictTouch.Desktop ----------------------------------------------

    @Override
    public float toDesktopX(float screenX) {
        return viewport.toDesktopX(screenX);
    }

    @Override
    public float toDesktopY(float screenY) {
        return viewport.toDesktopY(screenY);
    }

    /**
     * The desktop's pixels, handed to the session, which answers with a {@code
     * Backend.TOUCH_*}. Passed through unread: what a refusal means for the finger
     * is {@link Contacts}' decision, and the only thing read here is that a session
     * which has gone has already refused.
     */
    @Override
    public int sendTouch(int flags, int contact, int x, int y) {
        if (flags == Contacts.DOWN) {
            host.externalTouch();
        }
        final int answer = backend.touch(flags, contact, x, y);
        if (flags != Contacts.MOTION) {
            Log.i(TAG, "send flags=" + flags + " contact=" + contact + " at " + x + "," + y
                    + " -> " + answer);
        }
        return answer;
    }

    // ---- the channel's state ----------------------------------------------

    /**
     * A {@code Backend.TOUCH_*} from the session, as the channel changed. The
     * numbers are the same as {@link Contacts}' by agreement between the two, so
     * there is nothing to translate.
     */
    void stateChanged(int state, int why) {
        Log.i(TAG, "channel state=" + state + " why=" + why);
        mode.setChannel(state);
        if (state == Contacts.READY) {
            seenReady = true;
            clearNotice(); // the news was the reason for the line, and it has gone
        } else if (seenReady && state == Contacts.UNAVAILABLE) {
            // A server that never offers RDPEI is a fact about the session, not
            // an interruption: do not toast it on connect. Pauses are the far
            // end's own flow control and can arrive right after the channel
            // opens, so only a channel that is actually gone is reported.
            final String text = stateText(state, why);
            if (why == Backend.TOUCH_WHY_CLOSED) {
                // Reconnecting tears the old channel down and opens a new one;
                // the closed report can arrive just before READY. Only tell
                // the user if the channel does not come back.
                scheduleNotice(text);
            } else {
                cancelPendingNotice();
                tell(text, NOTICE_MS);
            }
        } else {
            cancelPendingNotice();
        }
        host.repaint();
    }

    /**
     * Where the session's channel stands now, which the view asks when it starts
     * taking fingers: after a reconnect, and after a screen that was not reading
     * the queue while the channel came and went.
     */
    void prime() {
        final int state = backend.touchState();
        mode.setChannel(state);
        if (state == Contacts.READY) {
            seenReady = true;
            clearNotice();
        }
    }

    /** The session is gone: no contacts carry over into whatever connects next. */
    void sessionGone() {
        mode.forgetSession();
        clearNotice();
        seenReady = false;
    }

    /** The connection ended: any pending channel notice is stale. */
    void sessionEnded() {
        clearNotice();
        seenReady = false;
    }

    /** The mode's own view of the channel, for a HUD line or a toolbar light. */
    int state() {
        return mode.state();
    }

    /** The notice due, or null once it has aged out. */
    String notice() {
        if (notice != null && System.currentTimeMillis() >= noticeUntil) {
            notice = null;
        }
        return notice;
    }

    // ---- StrictTouch.Bands: the view's controls over the picture -----------

    @Override
    public boolean claims(float screenX, float screenY) {
        return host.bandClaims(screenX, screenY);
    }

    @Override
    public void activate(float screenX, float screenY) {
        host.bandActivate(screenX, screenY);
    }

    // ---- Contacts.Events --------------------------------------------------

    /**
     * A finger the channel could not take. A channel that is gone is already being
     * said about by {@link #stateChanged}, so only the case the state cannot cover
     * gets a line of its own: the table is full, which leaves the channel ready and
     * this one finger unsent.
     */
    @Override
    public void dropped(int reason, int contact) {
        if (reason == Contacts.OVERFULL) {
            noticeUntil = 0; // said every time: the eleventh finger is a fact about that finger
            tell(ctx.getString(R.string.touch_channel_full, Contacts.MAX), CAPACITY_MS);
        }
    }

    // ---- the words ---------------------------------------------------------

    /**
     * The channel's state, and the reason for it, in the app's words rather than
     * this class's: the state alone does not say whether anything is wrong, and
     * what to do about a server that takes no touch is the app's to explain.
     */
    private String stateText(int state, int why) {
        final int head = switch (state) {
            case Contacts.READY -> R.string.touch_channel_ready;
            case Contacts.PAUSED -> R.string.touch_channel_paused;
            case Contacts.INITIALIZING -> R.string.touch_channel_starting;
            default -> R.string.touch_channel_unavailable;
        };
        final int reason = switch (why) {
            case Backend.TOUCH_WHY_NOT_OFFERED -> R.string.touch_channel_not_offered;
            case Backend.TOUCH_WHY_CLOSED -> R.string.touch_channel_closed;
            case Backend.TOUCH_WHY_SEND -> R.string.touch_channel_send_failed;
            case Backend.TOUCH_WHY_VIEW_ONLY -> R.string.touch_channel_view_only;
            case Backend.TOUCH_WHY_SUSPENDED -> R.string.touch_channel_suspended;
            default -> 0;
        };
        return reason == 0 ? ctx.getString(head) : ctx.getString(head, ctx.getString(reason));
    }

    /** Said once per stretch: a line that repeats every tap says nothing new. */
    private void tell(String text, long forMs) {
        if (text.equals(notice) && System.currentTimeMillis() < noticeUntil) {
            return;
        }
        notice = text;
        noticeUntil = System.currentTimeMillis() + forMs;
        host.touchNotice(text);
    }

    private void scheduleNotice(String text) {
        pendingNotice = text;
        main.removeCallbacks(announcePending);
        main.postDelayed(announcePending, CLOSED_SETTLE_MS);
    }

    private void cancelPendingNotice() {
        pendingNotice = null;
        main.removeCallbacks(announcePending);
    }

    private void clearNotice() {
        notice = null;
        cancelPendingNotice();
    }
}
