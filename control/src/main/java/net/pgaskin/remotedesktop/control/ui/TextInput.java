// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.CompletionInfo;
import android.view.inputmethod.CorrectionInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.SurroundingText;

import net.pgaskin.remotedesktop.control.input.KeySink;
import net.pgaskin.remotedesktop.control.input.KeyboardInputMode;
import net.pgaskin.remotedesktop.control.input.Keysym;
import net.pgaskin.remotedesktop.control.input.PhysicalKeyboard;
import net.pgaskin.remotedesktop.control.input.TextDelta;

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
 * <p>There is no real editable field here: the document lives on the far end
 * and only key presses cross the connection. The IME still behaves like it is
 * editing a field, though, and sends composing revisions, commits, replacements
 * and deletions measured against a document it believes this end keeps. This
 * class keeps a small shadow of what was sent so those coordinates make sense,
 * reports it back through the {@code InputConnection} queries, and sends every
 * change as a difference ({@link TextDelta}) so a revision corrects the far end
 * instead of appending to it.
 *
 * <p>Physical keys, function keys and shortcuts still go through the key event
 * path, and update the shadow with what the key did so a later text edit still
 * diffs against the right suffix.
 */
public class TextInput extends BaseInputConnection {

    private static final String TAG = "TextInput";

    /** Enough context for the longest look-behind an IME uses (about 600). */
    private static final int MAX_SHADOW = 2048;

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

    private final View target;
    private final KeySink sink;
    private final Watcher watcher;
    private final KeyboardInputMode mode;
    private final TextDelta delta = new TextDelta();
    private final StringBuilder doc = new StringBuilder();
    private final Set<Integer> heldKeys = new HashSet<>();

    /** Selection in the shadow document, normalized with start <= end. */
    private int selStart;
    private int selEnd;
    private int composingStart = -1;
    private int composingEnd = -1;

    private final TextDelta.Out out = new TextDelta.Out() {
        @Override
        public void backspace() {
            send(Keysym.BACKSPACE);
        }

        @Override
        public void character(int codePoint) {
            sendCharacter(codePoint);
        }
    };

    public TextInput(View target, KeySink sink, Watcher watcher) {
        this(target, sink, watcher, KeyboardInputMode.SMART);
    }

    public TextInput(View target, KeySink sink, Watcher watcher, KeyboardInputMode mode) {
        super(target, false);
        this.target = target;
        this.sink = sink;
        this.watcher = watcher;
        this.mode = mode == null ? KeyboardInputMode.SMART : mode;
    }

    @Override
    public boolean commitText(CharSequence text, int newCursorPosition) {
        trace("commitText(\"" + text + "\", " + newCursorPosition + ")");
        final CharSequence next = text == null ? "" : text;
        if (shortcut(next)) {
            return true;
        }
        final int start = replaceStart();
        final int end = replaceEnd();
        doc.replace(start, end, next.toString());
        final int cursor = cursorAfter(start, next.length(), newCursorPosition);
        composingStart = composingEnd = -1;
        selStart = selEnd = cursor;
        sync();
        return true;
    }

    @Override
    public boolean commitCompletion(CompletionInfo text) {
        trace("commitCompletion(" + text + ")");
        return commitText(text == null ? null : text.getText(), 1);
    }

    @Override
    public boolean commitCorrection(CorrectionInfo info) {
        trace("commitCorrection(" + info + ")");
        if (info == null) {
            return true;
        }
        final int start = info.getOffset();
        final int end = start + info.getOldText().length();
        return replaceTextAt(start, end, info.getNewText(), 1);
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
        composingStart = composingEnd = -1;
        send(Keysym.RETURN);
        insertAtSelection("\n");
        delta.adopt(doc);
        updateSelection();
        return true;
    }

    @Override
    public boolean setComposingText(CharSequence text, int newCursorPosition) {
        trace("setComposingText(\"" + text + "\", " + newCursorPosition + ")");
        final CharSequence next = text == null ? "" : text;
        final int start = replaceStart();
        final int end = replaceEnd();
        doc.replace(start, end, next.toString());
        final int cursor = cursorAfter(start, next.length(), newCursorPosition);
        composingStart = start;
        composingEnd = start + next.length();
        selStart = selEnd = cursor;
        sync();
        return true;
    }

    @Override
    public boolean finishComposingText() {
        trace("finishComposingText()");
        composingStart = composingEnd = -1;
        updateSelection();
        return true;
    }

    @Override
    public boolean setComposingRegion(int start, int end) {
        trace("setComposingRegion(" + start + ", " + end + ")");
        final int a = clamp(Math.min(start, end));
        final int b = clamp(Math.max(start, end));
        if (a == b) {
            composingStart = composingEnd = -1;
        } else {
            composingStart = a;
            composingEnd = b;
        }
        updateSelection();
        return true;
    }

    @Override
    public boolean deleteSurroundingText(int beforeLength, int afterLength) {
        trace("deleteSurroundingText(" + beforeLength + ", " + afterLength + ")");
        return deleteSurrounding(beforeLength, afterLength, false);
    }

    @Override
    public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
        trace("deleteSurroundingTextInCodePoints(" + beforeLength + ", " + afterLength + ")");
        return deleteSurrounding(beforeLength, afterLength, true);
    }

    /**
     * A replacement measured against the shadow document. Kept separate from
     * the API 34 {@code replaceText} override in {@link TextInputV34} so this
     * class does not name {@code TextAttribute}, which API 31 and 32 lack.
     */
    boolean replaceTextAt(int start, int end, CharSequence text, int newCursorPosition) {
        trace("replaceText(" + start + ", " + end + ", \"" + text + "\", "
                + newCursorPosition + ")");
        final int a = clamp(Math.min(start, end));
        final int b = clamp(Math.max(start, end));
        final CharSequence next = text == null ? "" : text;
        doc.replace(a, b, next.toString());
        final int cursor = cursorAfter(a, next.length(), newCursorPosition);
        composingStart = composingEnd = -1;
        selStart = selEnd = cursor;
        sync();
        return true;
    }

    @Override
    public boolean setSelection(int start, int end) {
        trace("setSelection(" + start + ", " + end + ")");
        selStart = clamp(Math.min(start, end));
        selEnd = clamp(Math.max(start, end));
        updateSelection();
        return true;
    }

    @Override
    public CharSequence getTextBeforeCursor(int length, int flags) {
        if (length <= 0) {
            return "";
        }
        final int end = clamp(selEnd);
        final int start = Math.max(0, end - length);
        return doc.substring(start, end);
    }

    @Override
    public CharSequence getTextAfterCursor(int length, int flags) {
        if (length <= 0) {
            return "";
        }
        final int start = clamp(selEnd);
        final int end = Math.min(doc.length(), start + length);
        return doc.substring(start, end);
    }

    @Override
    public CharSequence getSelectedText(int flags) {
        if (selStart == selEnd) {
            return null;
        }
        return doc.substring(clamp(selStart), clamp(selEnd));
    }

    @Override
    public SurroundingText getSurroundingText(int beforeLength, int afterLength, int flags) {
        final int cursor = clamp(selEnd);
        final int start = Math.max(0, cursor - Math.max(0, beforeLength));
        final int end = Math.min(doc.length(), cursor + Math.max(0, afterLength));
        final CharSequence text = doc.substring(start, end);
        return new SurroundingText(text, clamp(selStart) - start, clamp(selEnd) - start, start);
    }

    @Override
    public int getCursorCapsMode(int reqModes) {
        return TextUtils.getCapsMode(doc, clamp(selEnd), reqModes);
    }

    @SuppressWarnings("deprecation")
    @Override
    public boolean sendKeyEvent(KeyEvent event) {
        final int action = event.getAction();
        trace("sendKeyEvent(" + event + ")");
        if (action == KeyEvent.ACTION_MULTIPLE) {
            composingStart = composingEnd = -1;
            final CharSequence chars = event.getCharacters();
            insertAtSelection(chars);
            type(chars);
            delta.adopt(doc);
            updateSelection();
            return true;
        }
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) {
            return true;
        }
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
            applyKey(keysym);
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

    private boolean deleteSurrounding(int beforeLength, int afterLength, boolean codePoints) {
        final int before = Math.max(0, beforeLength);
        final int after = Math.max(0, afterLength);
        final int cursor = clamp(selEnd);
        int removeBefore = 0;
        int actualBefore = 0;
        for (int i = 0; i < before && cursor - removeBefore > 0; i++) {
            removeBefore += codePoints
                    ? Character.charCount(doc.codePointBefore(cursor - removeBefore))
                    : 1;
            actualBefore++;
        }
        final int beforeStart = cursor - removeBefore;
        if (removeBefore > 0) {
            doc.delete(beforeStart, cursor);
        }
        final int at = beforeStart;
        int removeAfter = 0;
        int actualAfter = 0;
        for (int i = 0; i < after && at + removeAfter < doc.length(); i++) {
            removeAfter += codePoints
                    ? Character.charCount(doc.codePointAt(at + removeAfter))
                    : 1;
            actualAfter++;
        }
        if (removeAfter > 0) {
            doc.delete(at, at + removeAfter);
        }
        composingStart = composingEnd = -1;
        selStart = selEnd = at;
        sync();
        for (int i = actualBefore; i < before; i++) {
            send(Keysym.BACKSPACE);
        }
        for (int i = actualAfter; i < after; i++) {
            send(Keysym.DELETE);
        }
        return true;
    }

    private void applyKey(int keysym) {
        if (isModifier(keysym)) {
            return;
        }
        composingStart = composingEnd = -1;
        switch (keysym) {
            case Keysym.BACKSPACE -> deleteBackward();
            case Keysym.DELETE -> deleteForward();
            case Keysym.LEFT -> moveCursor(-1);
            case Keysym.RIGHT -> moveCursor(1);
            case Keysym.HOME -> selStart = selEnd = 0;
            case Keysym.END -> selStart = selEnd = doc.length();
            case Keysym.RETURN -> insertAtSelection("\n");
            case Keysym.TAB -> insertAtSelection("\t");
            default -> {
                final int cp = Keysym.toUnicode(keysym);
                if (cp >= 0x20 && cp != 0x7f) {
                    insertAtSelection(new String(Character.toChars(cp)));
                }
            }
        }
        delta.adopt(doc);
        updateSelection();
    }

    private void deleteBackward() {
        if (selStart != selEnd) {
            doc.delete(selStart, selEnd);
            selEnd = selStart;
            return;
        }
        if (selEnd <= 0) {
            return;
        }
        final int cp = doc.codePointBefore(selEnd);
        doc.delete(selEnd - Character.charCount(cp), selEnd);
        selEnd = selStart = selEnd - Character.charCount(cp);
    }

    private void deleteForward() {
        if (selStart != selEnd) {
            doc.delete(selStart, selEnd);
            selEnd = selStart;
            return;
        }
        if (selEnd >= doc.length()) {
            return;
        }
        final int cp = doc.codePointAt(selEnd);
        doc.delete(selEnd, selEnd + Character.charCount(cp));
    }

    private void moveCursor(int direction) {
        if (direction < 0) {
            if (selStart != selEnd) {
                selEnd = selStart;
                return;
            }
            if (selEnd > 0) {
                final int cp = doc.codePointBefore(selEnd);
                selStart = selEnd = selEnd - Character.charCount(cp);
            }
        } else {
            if (selStart != selEnd) {
                selStart = selEnd;
                return;
            }
            if (selEnd < doc.length()) {
                final int cp = doc.codePointAt(selEnd);
                selStart = selEnd = selEnd + Character.charCount(cp);
            }
        }
    }

    private void insertAtSelection(CharSequence text) {
        if (text == null || text.length() == 0) {
            return;
        }
        final int start = clamp(selStart);
        final int end = clamp(selEnd);
        doc.replace(start, end, text.toString());
        selStart = selEnd = start + text.length();
    }

    private boolean shortcut(CharSequence text) {
        if (text == null || !otherModifierHeld()
                || Character.codePointCount(text, 0, text.length()) != 1) {
            return false;
        }
        final int cp = Character.codePointAt(text, 0);
        if (!Character.isLetterOrDigit(cp)) {
            return false;
        }
        if (composingStart >= 0) {
            doc.delete(clamp(composingStart), clamp(composingEnd));
            composingStart = composingEnd = -1;
            selStart = selEnd = clamp(selStart);
            sync();
        }
        send(Keysym.forCharacter(cp, shiftHeld(), true));
        return true;
    }

    private int replaceStart() {
        return clamp(composingStart >= 0 ? composingStart : selStart);
    }

    private int replaceEnd() {
        return clamp(composingStart >= 0 ? composingEnd : selEnd);
    }

    private int cursorAfter(int start, int length, int newCursorPosition) {
        final int pos = newCursorPosition > 0
                ? start + length + (newCursorPosition - 1)
                : start + newCursorPosition;
        return clamp(pos);
    }

    private int clamp(int index) {
        return Math.max(0, Math.min(doc.length(), index));
    }

    /**
     * Sends the difference between the shadow and the new text, then trims the
     * shadow to what an IME can look behind and tells it the new selection.
     */
    private void sync() {
        delta.compose(doc, out);
        trim();
        updateSelection();
    }

    private void trim() {
        if (doc.length() <= MAX_SHADOW) {
            return;
        }
        int drop = doc.length() - MAX_SHADOW;
        if (drop < doc.length() && Character.isLowSurrogate(doc.charAt(drop))) {
            drop++;
        }
        doc.delete(0, drop);
        selStart = Math.max(0, selStart - drop);
        selEnd = Math.max(0, selEnd - drop);
        if (composingStart >= 0) {
            composingStart = Math.max(0, composingStart - drop);
            composingEnd = Math.max(0, composingEnd - drop);
            if (composingEnd <= composingStart) {
                composingStart = composingEnd = -1;
            }
        }
        delta.adopt(doc);
    }

    private void updateSelection() {
        if (target == null) {
            return;
        }
        final InputMethodManager imm =
                target.getContext().getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.updateSelection(target, selStart, selEnd, composingStart, composingEnd);
        }
    }

    private static boolean isModifier(int keysym) {
        return keysym == Keysym.SHIFT_L || keysym == Keysym.SHIFT_R
                || keysym == Keysym.CONTROL_L || keysym == Keysym.CONTROL_R
                || keysym == Keysym.ALT_L || keysym == Keysym.SUPER_L
                || keysym == Keysym.SUPER_R || keysym == Keysym.ISO_LEVEL3_SHIFT;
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
