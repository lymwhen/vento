// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;

import net.pgaskin.remotedesktop.control.input.KeySink;
import net.pgaskin.remotedesktop.control.input.KeyboardInputMode;
import net.pgaskin.remotedesktop.control.input.Keysym;
import net.pgaskin.remotedesktop.control.input.PhysicalKeyboard;

import java.util.HashSet;
import java.util.Set;

/**
 * The system soft keyboard, turned into keysyms.
 *
 * <p>The extension keyboard is a <em>row of the keys a soft keyboard lacks</em>,
 * which only means anything if the soft keyboard is there supplying the rest,
 * so a screen that hosts the row opens a real IME against this connection and
 * forwards whatever it produces to the same {@link KeySink} the extension keys
 * use.
 *
 * <p>Composing text is kept in a local buffer and only the final committed text
 * is sent to the remote, so candidate revisions do not type every intermediate
 * form. Physical keys, function keys and shortcuts still go through the key
 * event path.
 */
public final class TextInput extends BaseInputConnection {

    private static final String TAG = "TextInput";

    private static void trace(String what) {
        if (android.util.Log.isLoggable(TAG, android.util.Log.VERBOSE)) {
            android.util.Log.v(TAG, what);
        }
    }

    /** The other keyboard: what it is holding, and what it has to be told. */
    public interface Watcher {
        /** Notified after each key, so it can consume its one-shot modifiers. */
        void sent(int keysym);

        /**
         * The modifier keysyms it is holding down at the far end, which is what
         * {@link Keysym#forCharacter(int, boolean, boolean)}'s case rule needs.
         */
        Set<Integer> heldModifiers();

        /**
         * The IME asked for the clipboard to be pasted, and there is no document
         * here to paste into, so it is typed out, as the row's Paste key does.
         */
        void pasteRequested();
    }

    private final KeySink sink;
    private final Watcher watcher;
    private final KeyboardInputMode mode;
    private final StringBuilder composing = new StringBuilder();
    private final Set<Integer> heldKeys = new HashSet<>();

    public TextInput(View target, KeySink sink, Watcher watcher) {
        this(target, sink, watcher, KeyboardInputMode.SMART);
    }

    public TextInput(View target, KeySink sink, Watcher watcher, KeyboardInputMode mode) {
        super(target, false);
        this.sink = sink;
        this.watcher = watcher;
        this.mode = mode == null ? KeyboardInputMode.SMART : mode;
    }

    @Override
    public boolean commitText(CharSequence text, int newCursorPosition) {
        trace("commitText(\"" + text + "\", " + newCursorPosition + ")");
        composing.setLength(0);
        commit(text);
        return true;
    }

    @Override
    public boolean commitCompletion(android.view.inputmethod.CompletionInfo text) {
        trace("commitCompletion(" + text + ")");
        composing.setLength(0);
        commit(text == null ? null : text.getText());
        return true;
    }

    @Override
    public boolean performContextMenuAction(int id) {
        trace("performContextMenuAction(" + id + ")");
        if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
            watcher.pasteRequested();
            return true;
        }
        return false;
    }

    @Override
    public boolean performEditorAction(int editorAction) {
        trace("performEditorAction(" + editorAction + ")");
        commitComposing();
        send(Keysym.RETURN);
        return true;
    }

    @Override
    public boolean setComposingText(CharSequence text, int newCursorPosition) {
        trace("setComposingText(\"" + text + "\", " + newCursorPosition + ")");
        composing.setLength(0);
        if (text != null) {
            composing.append(text);
        }
        return true;
    }

    @Override
    public boolean finishComposingText() {
        trace("finishComposingText()");
        commitComposing();
        return true;
    }

    @Override
    public boolean setComposingRegion(int start, int end) {
        trace("setComposingRegion(" + start + ", " + end + ") — refused");
        return false;
    }

    @Override
    public boolean deleteSurroundingText(int beforeLength, int afterLength) {
        trace("deleteSurroundingText(" + beforeLength + ", " + afterLength + ")");
        int before = Math.max(0, beforeLength);
        while (before > 0 && composing.length() > 0) {
            final int cp = composing.codePointBefore(composing.length());
            composing.setLength(composing.length() - Character.charCount(cp));
            before--;
        }
        for (int i = 0; i < before; i++) {
            send(Keysym.BACKSPACE);
        }
        for (int i = 0; i < afterLength; i++) {
            send(Keysym.DELETE);
        }
        return true;
    }

    @Override
    public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
        return deleteSurroundingText(beforeLength, afterLength);
    }

    @Override
    public boolean setSelection(int start, int end) {
        return true;
    }

    @SuppressWarnings("deprecation")
    @Override
    public boolean sendKeyEvent(KeyEvent event) {
        final int action = event.getAction();
        trace("sendKeyEvent(" + event + ")");
        if (action == KeyEvent.ACTION_MULTIPLE) {
            commitComposing();
            type(event.getCharacters());
            return true;
        }
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) {
            return true;
        }
        commitComposing();
        int keysym = Keysym.fromAndroidKeyCode(event.getKeyCode());
        if (keysym == 0) {
            final int cp = event.getUnicodeChar(PhysicalKeyboard.charMeta(event.getMetaState()));
            if (cp != 0) {
                keysym = Keysym.forCharacter(cp, shiftHeld(), otherModifierHeld());
            }
        }
        final int id = KeySink.ID_SYSTEM_KEYBOARD + event.getKeyCode();
        trace("  → keysym 0x" + Integer.toHexString(keysym)
                + (action == KeyEvent.ACTION_DOWN ? " down" : " up"));
        if (action == KeyEvent.ACTION_DOWN) {
            if (keysym == 0) {
                return true;
            }
            sink.keyDown(keysym, id);
            heldKeys.add(id);
        } else {
            final boolean held = heldKeys.remove(id);
            if (held) {
                sink.keyUp(id);
                if (keysym != 0) {
                    watcher.sent(keysym);
                }
            }
        }
        return true;
    }

    /** Release any key the IME pressed and did not lift, as on focus loss. */
    public void releaseAll() {
        if (heldKeys.isEmpty()) {
            return;
        }
        for (Integer id : heldKeys) {
            sink.keyUp(id);
        }
        heldKeys.clear();
    }

    private void commitComposing() {
        if (composing.length() == 0) {
            return;
        }
        final String text = composing.toString();
        composing.setLength(0);
        commit(text);
    }

    private void commit(CharSequence text) {
        if (text == null || text.length() == 0) {
            return;
        }
        if (otherModifierHeld() && Character.codePointCount(text, 0, text.length()) == 1) {
            final int cp = Character.codePointAt(text, 0);
            if (Character.isLetterOrDigit(cp)) {
                send(Keysym.forCharacter(cp, shiftHeld(), true));
                return;
            }
        }
        type(text);
    }

    private void type(CharSequence text) {
        if (text == null) {
            return;
        }
        for (int i = 0; i < text.length(); ) {
            final int cp = Character.codePointAt(text, i);
            i += Character.charCount(cp);
            sendCharacter(cp);
        }
    }

    private void sendCharacter(int cp) {
        final int keysym;
        if (mode == KeyboardInputMode.UNICODE && cp >= 0x20 && cp != 0x7f) {
            keysym = Keysym.fromUnicode(cp);
        } else {
            keysym = Keysym.forCharacter(cp);
        }
        send(keysym);
    }

    private boolean shiftHeld() {
        return watcher.heldModifiers().contains(Keysym.SHIFT_L);
    }

    private boolean otherModifierHeld() {
        final Set<Integer> held = watcher.heldModifiers();
        return !held.isEmpty() && !held.contains(Keysym.SHIFT_L);
    }

    private void send(int keysym) {
        trace("  → keysym 0x" + Integer.toHexString(keysym));
        if (keysym == 0) {
            return;
        }
        sink.keyDown(keysym, KeySink.ID_TEXT);
        sink.keyUp(KeySink.ID_TEXT);
        watcher.sent(keysym);
    }
}
