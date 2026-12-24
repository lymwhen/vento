// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * How a finger on the session's surface becomes pointer input.
 *
 * <p>Two modes, mutually exclusive because a single finger cannot be a relative
 * displacement and an absolute position at once:
 *
 * <ul>
 *   <li>{@link #TOUCHPAD} — the original's. The screen is a touchpad: motion is
 *       accumulated, accelerated and glided, the cursor follows, and the window
 *       slides under it. The far end is reached wherever the cursor happens to
 *       have got to.
 *   <li>{@link #DIRECT} — the screen is the desktop. A finger presses at the
 *       point it landed, and the window does not move at all while a finger is
 *       down.
 * </ul>
 *
 * <p>A mode says nothing about the <em>controls</em> (the toolbar, the tap
 * regions, the mouse overlay, the extension keyboard, a physical mouse or
 * keyboard). Those live above this choice and work with either: the overlay and
 * the row claim their pointers in {@link TouchRouter} before a mode ever sees
 * them, and the toolbar's buttons are its own pointers.
 *
 * <p>Not every far end can serve {@link #DIRECT}. It needs an absolute pointer,
 * which a session with the cursor at the far end ({@code
 * CursorController.setRelative}, {@code ARCHITECTURE.md} §3.16) does not have:
 * this end does not know where the pointer is, so it cannot aim at a point on
 * the picture. {@code SessionView} keeps the mode off in that case.
 */
public enum TouchMode {

    TOUCHPAD("touchpad"),
    DIRECT("direct"),
    /**
     * vento: the strict touch channel: every finger is a contact on the far end's
     * RDPEI channel and nothing else, with no gesture read on the way through and
     * no pointer event standing in for a finger that could not be sent. Unlike the
     * other two it needs a far end that takes touch: where it does not, the mode
     * says so rather than becoming one of the others.
     */
    TOUCH("touch");

    private final String label;

    TouchMode(String label) {
        this.label = label;
    }

    /** As a stored value: lowercase, and what {@link #parse} accepts. */
    public String value() {
        return label;
    }

    /**
     * A stored mode, falling back to {@link #TOUCHPAD} for anything else — a
     * value from a preference file the app did not write, or from a version that
     * had no third mode. The default is the one that has always been here.
     */
    public static TouchMode parse(String value) {
        final String v = value == null ? "" : value.trim();
        if (DIRECT.label.equalsIgnoreCase(v)) {
            return DIRECT;
        }
        return TOUCH.label.equalsIgnoreCase(v) ? TOUCH : TOUCHPAD;
    }

    @Override
    public String toString() {
        return label;
    }
}
