// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.view.View;
import android.view.inputmethod.TextAttribute;

import net.pgaskin.remotedesktop.control.input.KeySink;
import net.pgaskin.remotedesktop.control.input.KeyboardInputMode;

/**
 * {@link TextInputV33} with the API 34 {@code InputConnection.replaceText} hook,
 * which Gboard uses for word corrections. Kept in its own class because
 * {@link TextAttribute} does not exist on API 31 and 32.
 */
public final class TextInputV34 extends TextInputV33 {

    public TextInputV34(View target, KeySink sink, Watcher watcher, KeyboardInputMode mode) {
        super(target, sink, watcher, mode);
    }

    @Override
    public boolean replaceText(int start, int end, CharSequence text,
                               int newCursorPosition, TextAttribute textAttribute) {
        return replaceTextAt(start, end, text, newCursorPosition);
    }
}
