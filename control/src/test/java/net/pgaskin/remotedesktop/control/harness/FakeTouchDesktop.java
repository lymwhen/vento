// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.harness;

import net.pgaskin.remotedesktop.control.input.Contacts;
import net.pgaskin.remotedesktop.control.input.StrictTouch;
import net.pgaskin.remotedesktop.control.input.TapRegions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * vento: the far end, as the strict touch path sees it: a channel that takes
 * contacts, and a picture whose transform maps a screen point onto a desktop
 * point. Both are answers rather than behaviour — what is being tested is what
 * the mode sends and in what order, and what it is willing to say about it.
 *
 * <p>Everything is recorded in one ordered log, in the same style {@link
 * FakeDirectSink} uses, so a test can assert the whole stream rather than pick at
 * it: a contact sequence is only correct if nothing is out of order, and an exact
 * list is the only assertion that says so.
 */
public final class FakeTouchDesktop
        implements StrictTouch.Desktop, StrictTouch.Bands, Contacts.Events {

    /** The same two numbers for every point: the test says what the desktop is. */
    public float scaleX = 2.0f;
    public float offsetX = 0.0f;
    public float offsetY = 0.0f;

    /**
     * What the next event is answered with. One answer at a time, so a test that
     * wants the sixth finger refused sets it before that sixth finger lands.
     */
    public int answer = Contacts.OK;
    /** Set once the answer has been used, so it cannot leak into a later event. */
    public int answerFor = -1;

    /** The bands, on the same terms the view offers them: shown or not. */
    public final TapRegions bands = TapRegions.standard();
    public boolean bandsShown;
    public int viewW = 2400;
    public int viewH = 1080;

    public final List<String> log = new ArrayList<>();

    @Override
    public float toDesktopX(float screenX) {
        return (screenX - offsetX) / scaleX;
    }

    @Override
    public float toDesktopY(float screenY) {
        return (screenY - offsetY) / scaleX;
    }

    @Override
    public int sendTouch(int flags, int contact, int x, int y) {
        log.add(name(flags) + " " + contact + " " + x + "," + y);
        if (answerFor >= 0) {
            final int a = answer;
            answerFor = -1;
            return a;
        }
        return answer;
    }

    /** Ask for the next event's answer to be {@code a} once only. */
    public void refuseNext(int a) {
        answer = a;
        answerFor = 1;
    }

    public void clear() {
        log.clear();
    }

    public List<String> without(String prefix) {
        final List<String> out = new ArrayList<>();
        for (final String line : log) {
            if (!line.startsWith(prefix)) {
                out.add(line);
            }
        }
        return out;
    }

    public int count(String prefix) {
        int n = 0;
        for (final String line : log) {
            if (line.startsWith(prefix)) {
                n++;
            }
        }
        return n;
    }

    // ---- the bands, and what the mode reports -----------------------------

    @Override
    public boolean claims(float screenX, float screenY) {
        return bandsShown && bands.hit(screenX, screenY, viewW, viewH) != null;
    }

    @Override
    public void activate(float screenX, float screenY) {
        log.add(fmt("region %.1f,%.1f", screenX, screenY));
    }

    @Override
    public void channelChanged(int state) {
        log.add("channel " + Contacts.stateName(state));
    }

    @Override
    public void dropped(int reason, int contact) {
        log.add("dropped " + Contacts.droppedName(reason) + " " + contact);
    }

    private static String fmt(String f, Object... args) {
        return String.format(Locale.ROOT, f, args);
    }

    public static String name(int flags) {
        switch (flags) {
            case Contacts.DOWN:
                return "down";
            case Contacts.MOTION:
                return "move";
            case Contacts.UP:
                return "up";
            case Contacts.CANCEL:
                return "cancel";
            default:
                return "?" + flags;
        }
    }
}