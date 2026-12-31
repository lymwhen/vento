// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

/**
 * The part of the remote document an IME is editing, as the client believes
 * the far end holds it.
 *
 * <p>The remote document belongs to the other machine and there is no protocol
 * to ask it for the text, caret or selection. What this class keeps is only
 * the contiguous region this connection has typed and moved the caret through
 * since the last external input. Every edit is applied to that region and
 * translated into the smallest sequence of remote keys that performs the same
 * edit at the remote caret: arrow keys move the remote caret to the edit
 * position, Backspace/Delete remove the replaced range, and characters type
 * the replacement. An edit at the caret therefore sends only the new text; a
 * composing revision sends only the differing suffix; moving the caret and
 * typing inserts at the new place instead of diffing against the end of the
 * document.
 *
 * <p>The class is deliberately free of Android types so the key sequences can
 * be checked on a plain JVM. {@code TextInput} is the Android adapter that
 * feeds it callbacks and forwards its output to the key sink.
 */
public final class TextSession {

    /** What the model asks the adapter to send to the remote. */
    public interface Out {
        /** A key press and release; {@code shift} holds Shift for that press. */
        void key(int keysym, boolean shift);

        /** A text character, sent as Unicode or a layout key by the adapter. */
        void character(int codePoint);
    }

    /** Enough context for the longest look-behind an IME uses. */
    private static final int MAX_SHADOW = 2048;

    /**
     * What the IME sees before the caret while the shadow is empty. IMEs that
     * stop repeating Backspace on an empty editor keep sending deletes while
     * this placeholder exists; it never reaches the remote.
     */
    private static final String EMPTY_PLACEHOLDER = " ";

    private final Out out;
    private final StringBuilder doc = new StringBuilder();
    private int selStart;
    private int selEnd;
    private int composingStart = -1;
    private int composingEnd = -1;

    private final TextDelta.Out diffOut = new TextDelta.Out() {
        @Override
        public void backspace() {
            out.key(Keysym.BACKSPACE, false);
        }

        @Override
        public void character(int codePoint) {
            out.character(codePoint);
        }
    };

    public TextSession(Out out) {
        this.out = out;
    }

    public CharSequence text() {
        return doc;
    }

    public int length() {
        return doc.length();
    }

    public int selectionStart() {
        return selStart;
    }

    public int selectionEnd() {
        return selEnd;
    }

    public int composingStart() {
        return composingStart;
    }

    public int composingEnd() {
        return composingEnd;
    }

    /** Whether the shadow holds anything that an external input could stale. */
    public boolean hasContext() {
        return doc.length() > 0 || selStart != 0 || selEnd != 0 || composingStart >= 0;
    }

    /** Drops the shadow without sending anything. */
    public void reset() {
        doc.setLength(0);
        selStart = selEnd = 0;
        composingStart = composingEnd = -1;
    }

    public void commitText(CharSequence text, int newCursorPosition) {
        final String next = text == null ? "" : text.toString();
        if (composingStart >= 0) {
            replaceComposing(next, newCursorPosition, false);
        } else {
            replaceRange(selStart, selEnd, next, newCursorPosition, false);
        }
    }

    public void setComposingText(CharSequence text, int newCursorPosition) {
        final String next = text == null ? "" : text.toString();
        if (composingStart >= 0) {
            replaceComposing(next, newCursorPosition, true);
        } else {
            replaceRange(selStart, selEnd, next, newCursorPosition, true);
        }
    }

    public void finishComposingText() {
        composingStart = composingEnd = -1;
    }

    /** Removes the composing region from both the shadow and the remote. */
    public boolean deleteComposing() {
        if (composingStart < 0) {
            return false;
        }
        replaceRange(composingStart, composingEnd, "", 1, false);
        return true;
    }

    public void setComposingRegion(int start, int end) {
        final int a = clamp(Math.min(start, end));
        final int b = clamp(Math.max(start, end));
        if (a == b) {
            composingStart = composingEnd = -1;
        } else {
            composingStart = a;
            composingEnd = b;
        }
    }

    public void replaceText(int start, int end, CharSequence text, int newCursorPosition) {
        final int a = clamp(Math.min(start, end));
        final int b = clamp(Math.max(start, end));
        final String next = text == null ? "" : text.toString();
        replaceRange(a, b, next, newCursorPosition, false);
    }

    /**
     * Moves the IME's selection in the shadow and mirrors it on the remote with
     * arrow keys. A range is selected from its start with Shift held; the
     * remote selection therefore always has its focus at the shadow's end.
     */
    public void setSelection(int start, int end) {
        if (start < 0 || end < 0 || start > doc.length() || end > doc.length()) {
            return;
        }
        final int a = Math.min(start, end);
        final int b = Math.max(start, end);
        if (a == selStart && b == selEnd) {
            return;
        }
        if (a == b) {
            moveCaretTo(a);
            return;
        }
        moveCaretTo(a);
        final int steps = codePointCount(doc, a, b);
        for (int i = 0; i < steps; i++) {
            out.key(Keysym.RIGHT, true);
        }
        selStart = a;
        selEnd = b;
    }

    /**
     * Deletes text around the selection, leaving the selection and any
     * composing region in place. Like Android's BaseInputConnection, the
     * composing region is treated as part of the protected middle: deletions
     * happen before its start and after its end.
     *
     * <p>Characters outside the shadow are still deleted remotely: a long
     * press of Backspace keeps sending Backspaces after the shadow is empty,
     * which is what lets it erase text that existed before this connection
     * started typing.
     */
    public void deleteSurroundingText(int beforeLength, int afterLength, boolean codePoints) {
        final int before = Math.max(0, beforeLength);
        final int after = Math.max(0, afterLength);
        if (before == 0 && after == 0) {
            return;
        }
        final int origSelStart = selStart;
        final int origSelEnd = selEnd;
        final boolean hadSelection = selStart != selEnd;
        int a = selStart;
        int b = selEnd;
        if (composingStart >= 0) {
            a = Math.min(a, composingStart);
            b = Math.max(b, composingEnd);
        }

        moveCaretTo(a);
        int knownBefore;
        int beforeStart;
        if (codePoints) {
            knownBefore = 0;
            beforeStart = a;
            while (knownBefore < before && beforeStart > 0) {
                final int cp = doc.codePointBefore(beforeStart);
                beforeStart -= Character.charCount(cp);
                knownBefore++;
            }
        } else {
            knownBefore = Math.min(before, a);
            beforeStart = a - knownBefore;
        }
        for (int i = 0; i < before; i++) {
            out.key(Keysym.BACKSPACE, false);
        }
        if (knownBefore > 0) {
            removeDoc(beforeStart, a);
        }

        final int aShift = a - knownBefore;
        selStart = selEnd = aShift;
        final int bShift = b - knownBefore;
        moveCaretTo(bShift);
        int knownAfter;
        int afterEnd;
        if (codePoints) {
            knownAfter = 0;
            afterEnd = bShift;
            while (knownAfter < after && afterEnd < doc.length()) {
                final int cp = doc.codePointAt(afterEnd);
                afterEnd += Character.charCount(cp);
                knownAfter++;
            }
        } else {
            knownAfter = Math.min(after, doc.length() - bShift);
            afterEnd = bShift + knownAfter;
        }
        for (int i = 0; i < after; i++) {
            out.key(Keysym.DELETE, false);
        }
        if (knownAfter > 0) {
            removeDoc(bShift, afterEnd);
        }

        final int newSelStart = clamp(origSelStart - knownBefore);
        final int newSelEnd = clamp(origSelEnd - knownBefore);
        if (hadSelection) {
            moveCaretTo(newSelStart);
            final int steps = codePointCount(doc, newSelStart, newSelEnd);
            for (int i = 0; i < steps; i++) {
                out.key(Keysym.RIGHT, true);
            }
            selStart = newSelStart;
            selEnd = newSelEnd;
        } else {
            moveCaretTo(newSelEnd);
        }
        trim();
    }

    /** The IME asked for an editor action such as Enter. */
    public void mirrorNewline() {
        mirrorInsert("\n");
    }

    /**
     * Mirrors a key the IME sent as a key event rather than as a text edit.
     * The adapter has already sent the key to the remote; this keeps the
     * shadow in step with what the key does there, or drops the shadow when
     * its effect cannot be known from the shadow alone.
     */
    public void mirrorKey(int keysym) {
        switch (keysym) {
            case Keysym.BACKSPACE -> mirrorBackspace();
            case Keysym.DELETE -> mirrorDelete();
            case Keysym.LEFT -> mirrorLeft();
            case Keysym.RIGHT -> mirrorRight();
            case Keysym.RETURN -> mirrorInsert("\n");
            case Keysym.TAB -> mirrorInsert("\t");
            case Keysym.HOME, Keysym.END, Keysym.UP, Keysym.DOWN,
                 Keysym.PAGE_UP, Keysym.PAGE_DOWN, Keysym.ESCAPE -> reset();
            default -> {
                final int cp = Keysym.toUnicode(keysym);
                if (cp >= 0x20 && cp != 0x7f) {
                    mirrorInsert(new String(Character.toChars(cp)));
                }
            }
        }
    }

    /**
     * The text the IME sees. While the shadow is empty this is a single
     * placeholder space, so IMEs that stop repeating Backspace on an empty
     * editor still have something to delete and keep sending callbacks.
     */
    public CharSequence imeText() {
        return doc.length() == 0 ? EMPTY_PLACEHOLDER : doc;
    }

    public int imeSelectionStart() {
        return doc.length() == 0 ? EMPTY_PLACEHOLDER.length() : selStart;
    }

    public int imeSelectionEnd() {
        return doc.length() == 0 ? EMPTY_PLACEHOLDER.length() : selEnd;
    }

    public CharSequence imeTextBeforeCursor(int length) {
        if (length <= 0) {
            return "";
        }
        final int end = imeSelectionStart();
        final int start = end - Math.min(length, end);
        return imeText().subSequence(start, end);
    }

    public CharSequence imeTextAfterCursor(int length) {
        if (length <= 0) {
            return "";
        }
        final CharSequence text = imeText();
        final int start = imeSelectionEnd();
        final int end = start + Math.min(length, text.length() - start);
        return text.subSequence(start, end);
    }

    public CharSequence imeSelectedText() {
        final int start = imeSelectionStart();
        final int end = imeSelectionEnd();
        if (start == end) {
            return null;
        }
        return imeText().subSequence(start, end);
    }

    public CharSequence getTextBeforeCursor(int length) {
        if (length <= 0) {
            return "";
        }
        final int end = clamp(selStart);
        final int start = Math.max(0, end - length);
        return doc.substring(start, end);
    }

    public CharSequence getTextAfterCursor(int length) {
        if (length <= 0) {
            return "";
        }
        final int start = clamp(selEnd);
        final int end = Math.min(doc.length(), start + length);
        return doc.substring(start, end);
    }

    public CharSequence getSelectedText() {
        if (selStart == selEnd) {
            return null;
        }
        return doc.substring(clamp(selStart), clamp(selEnd));
    }

    /**
     * Replaces an arbitrary range. The remote caret is moved to the end of the
     * range, the old range is backspaced away and the replacement is typed.
     * This is used for selection replacement, API 34 replaceText and any
     * edit that is not a revision of the composing region.
     */
    private void replaceRange(int start, int end, String next, int newCursorPosition,
                              boolean compose) {
        final int a = clamp(Math.min(start, end));
        final int b = clamp(Math.max(start, end));
        moveCaretTo(b);
        final int oldCount = codePointCount(doc, a, b);
        for (int i = 0; i < oldCount; i++) {
            out.key(Keysym.BACKSPACE, false);
        }
        if (b > a) {
            doc.delete(a, b);
        }
        type(next);
        doc.insert(a, next);
        final int insertedEnd = a + next.length();
        if (compose && !next.isEmpty()) {
            composingStart = a;
            composingEnd = insertedEnd;
        } else {
            composingStart = composingEnd = -1;
        }
        selStart = selEnd = insertedEnd;
        final int cursor = clamp(cursorAfter(a, next.length(), newCursorPosition));
        moveCaretTo(cursor);
        trim();
    }

    /**
     * Replaces the composing region with a revision, sending only the suffix
     * that differs from what was already sent.
     */
    private void replaceComposing(String next, int newCursorPosition, boolean keepComposing) {
        final int a = clamp(composingStart);
        final int b = clamp(composingEnd);
        final String old = doc.substring(a, b);
        moveCaretTo(b);
        TextDelta.diff(old, next, diffOut);
        doc.replace(a, b, next);
        final int insertedEnd = a + next.length();
        if (keepComposing && !next.isEmpty()) {
            composingStart = a;
            composingEnd = insertedEnd;
        } else {
            composingStart = composingEnd = -1;
        }
        selStart = selEnd = insertedEnd;
        final int cursor = clamp(cursorAfter(a, next.length(), newCursorPosition));
        moveCaretTo(cursor);
        trim();
    }

    private void moveCaretTo(int target) {
        target = clamp(target);
        if (selStart != selEnd) {
            out.key(Keysym.RIGHT, false);
            selStart = selEnd;
        }
        final int old = selEnd;
        if (target > old) {
            final int steps = codePointCount(doc, old, target);
            for (int i = 0; i < steps; i++) {
                out.key(Keysym.RIGHT, false);
            }
        } else if (target < old) {
            final int steps = codePointCount(doc, target, old);
            for (int i = 0; i < steps; i++) {
                out.key(Keysym.LEFT, false);
            }
        }
        selStart = selEnd = target;
    }

    private void mirrorBackspace() {
        if (selStart != selEnd) {
            removeDoc(selStart, selEnd);
            selEnd = selStart;
        } else if (selEnd > 0) {
            final int cp = doc.codePointBefore(selEnd);
            final int start = selEnd - Character.charCount(cp);
            removeDoc(start, selEnd);
            selStart = selEnd = start;
        }
    }

    private void mirrorDelete() {
        if (selStart != selEnd) {
            removeDoc(selStart, selEnd);
            selEnd = selStart;
        } else if (selEnd < doc.length()) {
            final int cp = doc.codePointAt(selEnd);
            removeDoc(selEnd, selEnd + Character.charCount(cp));
        }
    }

    private void mirrorLeft() {
        composingStart = composingEnd = -1;
        if (selStart != selEnd) {
            selEnd = selStart;
        } else if (selEnd > 0) {
            final int cp = doc.codePointBefore(selEnd);
            selStart = selEnd = selEnd - Character.charCount(cp);
        } else {
            reset();
        }
    }

    private void mirrorRight() {
        composingStart = composingEnd = -1;
        if (selStart != selEnd) {
            selStart = selEnd;
        } else if (selEnd < doc.length()) {
            final int cp = doc.codePointAt(selEnd);
            selStart = selEnd = selEnd + Character.charCount(cp);
        } else {
            reset();
        }
    }

    private void mirrorInsert(CharSequence text) {
        if (text == null || text.length() == 0) {
            return;
        }
        final int start = selStart;
        final int end = selEnd;
        if (end > start) {
            removeDoc(start, end);
        }
        doc.insert(start, text);
        selStart = selEnd = start + text.length();
        composingStart = composingEnd = -1;
    }

    private void removeDoc(int start, int end) {
        if (end <= start) {
            return;
        }
        doc.delete(start, end);
        if (composingStart >= 0) {
            final int cs = mapDeleted(composingStart, start, end);
            final int ce = mapDeleted(composingEnd, start, end);
            if (ce <= cs) {
                composingStart = composingEnd = -1;
            } else {
                composingStart = cs;
                composingEnd = ce;
            }
        }
    }

    private static int mapDeleted(int index, int start, int end) {
        if (index <= start) {
            return index;
        }
        if (index >= end) {
            return index - (end - start);
        }
        return start;
    }

    private void type(String text) {
        for (int i = 0; i < text.length(); ) {
            final int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            out.character(cp);
        }
    }

    private void trim() {
        if (doc.length() <= MAX_SHADOW) {
            return;
        }
        int safe = Math.min(selStart, selEnd);
        if (composingStart >= 0) {
            safe = Math.min(safe, composingStart);
        }
        int drop = Math.min(doc.length() - MAX_SHADOW, safe);
        if (drop <= 0) {
            return;
        }
        if (Character.isLowSurrogate(doc.charAt(drop))) {
            drop--;
        }
        if (drop <= 0) {
            return;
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
    }

    private int cursorAfter(int start, int length, int newCursorPosition) {
        return newCursorPosition > 0
                ? start + length + (newCursorPosition - 1)
                : start + newCursorPosition;
    }

    private int clamp(int index) {
        return Math.max(0, Math.min(doc.length(), index));
    }

    private static int codePointCount(CharSequence text, int start, int end) {
        int count = 0;
        for (int i = Math.max(0, start); i < Math.min(text.length(), end); i++) {
            count++;
            if (Character.isHighSurrogate(text.charAt(i)) && i + 1 < end
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++;
            }
        }
        return count;
    }
}
