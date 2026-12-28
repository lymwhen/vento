// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * How a finger on the session's surface becomes input at the far end.
 *
 * <p>ToRDP ships two modes: {@link #TOUCH}, the strict RDPEI touch channel,
 * and {@link #TOUCHPAD}, the relative pointer mode. The enum is kept so that
 * future interaction modes can be added beside them and selected per
 * connection.
 *
 * <p>A mode says nothing about the <em>controls</em> (the toolbar, the tap
 * regions, the mouse overlay, the extension keyboard, a physical mouse or
 * keyboard). Those live above this choice and work with any mode: the overlay
 * and the row claim their pointers in {@link TouchRouter} before a mode ever
 * sees them, and the toolbar's buttons are its own pointers.
 */
public enum TouchMode {

    /**
     * The strict touch channel: every finger is a contact on the far end's
     * RDPEI channel and nothing else, with no gesture read on the way through
     * and no pointer event standing in for a finger that could not be sent.
     * Where the far end does not take touch, the mode says so rather than
     * becoming something else.
     */
    TOUCH("touch"),

    /**
     * The touchpad: the whole picture is a relative pointer surface. A finger
     * moves the pointer, taps click at the pointer's current position, two
     * fingers scroll or pinch the local viewport. It never sends RDPEI
     * contacts.
     */
    TOUCHPAD("touchpad");

    private final String label;

    TouchMode(String label) {
        this.label = label;
    }

    /** As a stored value: lowercase, and what {@link #parse} accepts. */
    public String value() {
        return label;
    }

    /**
     * A stored mode, falling back to {@link #TOUCH} for anything else — a
     * value from a preference file the app did not write, or from a version
     * that had other modes.
     */
    public static TouchMode parse(String value) {
        final String v = value == null ? "" : value.trim();
        for (TouchMode mode : values()) {
            if (mode.label.equalsIgnoreCase(v)) {
                return mode;
            }
        }
        return TOUCH;
    }

    @Override
    public String toString() {
        return label;
    }
}
