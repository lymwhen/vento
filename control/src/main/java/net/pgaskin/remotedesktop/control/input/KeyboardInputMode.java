// SPDX-FileCopyrightText: 2026 vento contributors
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/** How the system IME's text is turned into remote keyboard input. */
public enum KeyboardInputMode {
    /** Local composing buffer, final text as Unicode, shortcuts as scancodes. */
    SMART("smart"),
    /** Prefer scancodes for printable characters where a US key exists. */
    SCANCODE("scancode"),
    /** Prefer Unicode keyboard events for committed text. */
    UNICODE("unicode");

    private final String value;

    KeyboardInputMode(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static KeyboardInputMode parse(String value) {
        final String v = value == null ? "" : value.trim();
        for (KeyboardInputMode m : values()) {
            if (m.value.equalsIgnoreCase(v)) {
                return m;
            }
        }
        return SMART;
    }
}
