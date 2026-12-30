// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.SurroundingText;
import android.view.inputmethod.TextSnapshot;

import net.pgaskin.remotedesktop.control.input.KeySink;
import net.pgaskin.remotedesktop.control.input.KeyboardInputMode;

/**
 * {@link TextInput} with the API 33 {@code takeSnapshot} hook, which voice and
 * other advanced IMEs use to read the surrounding text and composing range in
 * one call. Kept in its own class because {@link TextSnapshot} does not exist
 * on API 31 and 32.
 */
public class TextInputV33 extends TextInput {

    public TextInputV33(View target, KeySink sink, Watcher watcher, KeyboardInputMode mode) {
        super(target, sink, watcher, mode);
    }

    @Override
    public TextSnapshot takeSnapshot() {
        final SurroundingText surrounding = getSurroundingText(1024, 1024, GET_TEXT_WITH_STYLES);
        if (surrounding == null) {
            return null;
        }
        return new TextSnapshot(surrounding, composingStart(), composingEnd(),
                getCursorCapsMode(TextUtils.CAP_MODE_CHARACTERS | TextUtils.CAP_MODE_WORDS
                        | TextUtils.CAP_MODE_SENTENCES));
    }
}
