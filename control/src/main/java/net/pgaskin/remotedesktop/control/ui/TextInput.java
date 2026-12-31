// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.CompletionInfo;
import android.view.inputmethod.CorrectionInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.SurroundingText;

import net.pgaskin.remotedesktop.control.input.KeySink;
import net.pgaskin.remotedesktop.control.input.KeyboardInputMode;
import net.pgaskin.remotedesktop.control.input.Keysym;
import net.pgaskin.remotedesktop.control.input.PhysicalKeyboard;
import net.pgaskin.remotedesktop.control.input.TextSession;

import java.util.HashSet;
import java.util.Set;

/**
 * The system soft keyboard, turned into remote keys.
 *
 * <p>The extension keyboard is a <em>row of the keys a soft keyboard lacks</em>,
 * which only means anything if the soft keyboard is there supplying the rest,
 * so a screen that hosts the row opens a real IME against this connection and
 * forwards whatever it produces to the same {@link KeySink} the extension keys
 * use.
 *
 * <p>There is no real editable field here: the document lives on the far end
 * and only key presses cross the connection. {@link TextSession} keeps the
 * bounded shadow of what this connection typed and turns each IME callback into
 * the remote keys that perform the same edit at the remote caret, including
 * moving the remote caret with arrows when the IME changes the selection.
 * External input (touching the remote picture, a physical or extension key, a
 * paste, focus loss or the IME closing) drops the shadow because the far end
 * may have moved its caret or changed its text without telling us.
 */
public class TextInput extends BaseInputConnection {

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

    private final View target;
    private final KeySink sink;
    private final Watcher watcher;
    private final KeyboardInputMode mode;
    private final TextSession session;
    private final Set<Integer> heldKeys = new HashSet<>();
    private boolean restartPending;
    private int batchEditDepth;
    private boolean updatePending;
    private ExtractedTextRequest extractedRequest;

    private final TextSession.Out out = new TextSession.Out() {
        @Override
        public void key(int keysym, boolean shift) {
            sendKey(keysym, shift);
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
        this.session = new TextSession(out);
    }

    @Override
    public boolean beginBatchEdit() {
        batchEditDepth++;
        return true;
    }

    @Override
    public boolean endBatchEdit() {
        if (batchEditDepth > 0 && --batchEditDepth == 0 && updatePending) {
            updatePending = false;
            updateSelectionNow();
        }
        return batchEditDepth > 0;
    }

    @Override
    public void closeConnection() {
        super.closeConnection();
        batchEditDepth = 0;
        updatePending = false;
        extractedRequest = null;
    }

    @Override
    public boolean commitText(CharSequence text, int newCursorPosition) {
        trace("commitText(len=" + (text == null ? 0 : text.length())
                + ", ncp=" + newCursorPosition + ")");
        final CharSequence next = text == null ? "" : text;
        if (isShortcut(next)) {
            final int cp = Character.codePointAt(next, 0);
            session.deleteComposing();
            session.reset();
            send(Keysym.forCharacter(cp, shiftHeld(), true));
            updateSelection();
            return true;
        }
        session.commitText(next, newCursorPosition);
        updateSelection();
        return true;
    }

    @Override
    public boolean commitCompletion(CompletionInfo text) {
        trace("commitCompletion(" + (text == null ? "null" : "id=" + text.getId()) + ")");
        return commitText(text == null ? null : text.getText(), 1);
    }

    @Override
    public boolean commitCorrection(CorrectionInfo info) {
        if (info == null) {
            trace("commitCorrection(null)");
            return true;
        }
        final int start = info.getOffset();
        final int end = start + info.getOldText().length();
        trace("commitCorrection(offset=" + start + ", oldLen=" + info.getOldText().length()
                + ", newLen=" + info.getNewText().length() + ")");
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
        send(Keysym.RETURN);
        session.mirrorNewline();
        updateSelection();
        return true;
    }

    @Override
    public boolean setComposingText(CharSequence text, int newCursorPosition) {
        trace("setComposingText(len=" + (text == null ? 0 : text.length())
                + ", ncp=" + newCursorPosition + ")");
        session.setComposingText(text == null ? "" : text, newCursorPosition);
        updateSelection();
        return true;
    }

    @Override
    public boolean finishComposingText() {
        trace("finishComposingText()");
        session.finishComposingText();
        updateSelection();
        return true;
    }

    @Override
    public boolean setComposingRegion(int start, int end) {
        trace("setComposingRegion(" + start + ", " + end + ")");
        session.setComposingRegion(start, end);
        updateSelection();
        return true;
    }

    @Override
    public boolean deleteSurroundingText(int beforeLength, int afterLength) {
        trace("deleteSurroundingText(" + beforeLength + ", " + afterLength + ")");
        session.deleteSurroundingText(beforeLength, afterLength, false);
        updateSelection();
        return true;
    }

    @Override
    public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
        trace("deleteSurroundingTextInCodePoints(" + beforeLength + ", " + afterLength + ")");
        session.deleteSurroundingText(beforeLength, afterLength, true);
        updateSelection();
        return true;
    }

    /**
     * A replacement measured against the shadow document. Kept separate from
     * the API 34 {@code replaceText} override in {@link TextInputV34} so this
     * class does not name {@code TextAttribute}, which API 31 and 32 lack.
     */
    boolean replaceTextAt(int start, int end, CharSequence text, int newCursorPosition) {
        trace("replaceText(" + start + ", " + end + ", len="
                + (text == null ? 0 : text.length()) + ", ncp=" + newCursorPosition + ")");
        session.replaceText(start, end, text == null ? "" : text, newCursorPosition);
        updateSelection();
        return true;
    }

    @Override
    public boolean setSelection(int start, int end) {
        trace("setSelection(" + start + ", " + end + ")");
        session.setSelection(start, end);
        updateSelection();
        return true;
    }

    @Override
    public CharSequence getTextBeforeCursor(int length, int flags) {
        return session.imeTextBeforeCursor(length);
    }

    @Override
    public CharSequence getTextAfterCursor(int length, int flags) {
        return session.imeTextAfterCursor(length);
    }

    @Override
    public CharSequence getSelectedText(int flags) {
        return session.imeSelectedText();
    }

    @Override
    public SurroundingText getSurroundingText(int beforeLength, int afterLength, int flags) {
        final CharSequence full = session.imeText();
        final int selStart = session.imeSelectionStart();
        final int selEnd = session.imeSelectionEnd();
        final int start = Math.max(0, selStart - Math.max(0, beforeLength));
        final int end = selEnd + Math.min(Math.max(0, afterLength), full.length() - selEnd);
        final CharSequence text = full.subSequence(start, end);
        return new SurroundingText(text, selStart - start, selEnd - start, start);
    }

    @Override
    public ExtractedText getExtractedText(ExtractedTextRequest request, int flags) {
        if (request == null) {
            return null;
        }
        extractedRequest = (flags & GET_EXTRACTED_TEXT_MONITOR) != 0 ? request : null;
        return buildExtractedText();
    }

    private ExtractedText buildExtractedText() {
        final ExtractedText out = new ExtractedText();
        out.text = session.imeText().toString();
        out.startOffset = 0;
        out.partialStartOffset = -1;
        out.partialEndOffset = -1;
        out.selectionStart = session.imeSelectionStart();
        out.selectionEnd = session.imeSelectionEnd();
        out.flags = 0;
        out.hint = null;
        return out;
    }

    @Override
    public int getCursorCapsMode(int reqModes) {
        return TextUtils.getCapsMode(session.imeText(), session.imeSelectionEnd(), reqModes);
    }

    @SuppressWarnings("deprecation")
    @Override
    public boolean sendKeyEvent(KeyEvent event) {
        final int action = event.getAction();
        trace("sendKeyEvent(action=" + action + ", keyCode=" + event.getKeyCode()
                + ", meta=" + event.getMetaState() + ")");
        if (action == KeyEvent.ACTION_MULTIPLE) {
            final CharSequence chars = event.getCharacters();
            if (chars != null) {
                trace("  ACTION_MULTIPLE len=" + chars.length());
                session.commitText(chars, 1);
                updateSelection();
            }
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
            final boolean combo = event.isCtrlPressed() || event.isAltPressed()
                    || event.isMetaPressed() || otherModifierHeld();
            final boolean shifted = event.isShiftPressed() || shiftHeld();
            if (combo || (shifted && isNavigation(keysym))) {
                session.reset();
            } else {
                session.mirrorKey(keysym);
            }
            sink.keyDown(keysym, id);
            heldKeys.add(id);
            updateSelection();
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

    /**
     * Drops the shadow because something outside the IME changed the remote
     * caret or text. The IME is restarted after the current callback so it
     * forgets any composing word or cached surrounding text.
     */
    public void resetExternal() {
        final boolean had = session.hasContext();
        session.reset();
        releaseAll();
        batchEditDepth = 0;
        updatePending = false;
        extractedRequest = null;
        if (had) {
            updateSelectionNow();
            restartInput();
        }
    }

    /**
     * Called when the system asks for a fresh input connection while this
     * instance is kept. The shadow text and composing span stay, matching a
     * real editor whose editable buffer outlives the connection; only the old
     * connection's batch state and extracted-text monitor are dropped.
     */
    public void newConnection() {
        releaseAll();
        batchEditDepth = 0;
        updatePending = false;
        extractedRequest = null;
    }

    public CharSequence text() {
        return session.imeText();
    }

    public int selectionStart() {
        return session.imeSelectionStart();
    }

    public int selectionEnd() {
        return session.imeSelectionEnd();
    }

    int composingStart() {
        return session.composingStart();
    }

    int composingEnd() {
        return session.composingEnd();
    }

    private void restartInput() {
        if (restartPending || target == null) {
            return;
        }
        restartPending = true;
        target.post(() -> {
            restartPending = false;
            if (target.hasWindowFocus()) {
                final InputMethodManager imm =
                        target.getContext().getSystemService(InputMethodManager.class);
                if (imm != null) {
                    imm.restartInput(target);
                }
            }
        });
    }

    private boolean isShortcut(CharSequence text) {
        if (text == null || !otherModifierHeld()
                || Character.codePointCount(text, 0, text.length()) != 1) {
            return false;
        }
        final int cp = Character.codePointAt(text, 0);
        return Character.isLetterOrDigit(cp);
    }

    private static boolean isNavigation(int keysym) {
        return keysym == Keysym.LEFT || keysym == Keysym.RIGHT
                || keysym == Keysym.UP || keysym == Keysym.DOWN
                || keysym == Keysym.HOME || keysym == Keysym.END
                || keysym == Keysym.PAGE_UP || keysym == Keysym.PAGE_DOWN;
    }

    private void updateSelection() {
        if (batchEditDepth > 0) {
            updatePending = true;
            return;
        }
        updateSelectionNow();
    }

    private void updateSelectionNow() {
        if (target == null) {
            return;
        }
        final InputMethodManager imm =
                target.getContext().getSystemService(InputMethodManager.class);
        if (imm == null) {
            return;
        }
        imm.updateSelection(target,
                session.imeSelectionStart(), session.imeSelectionEnd(),
                session.composingStart(), session.composingEnd());
        if (extractedRequest != null) {
            imm.updateExtractedText(target, extractedRequest.token, buildExtractedText());
        }
    }

    private void sendKey(int keysym, boolean shift) {
        if (keysym == 0) {
            return;
        }
        boolean alreadyShifted = false;
        if (shift) {
            final Set<Integer> held = watcher.heldModifiers();
            alreadyShifted = held.contains(Keysym.SHIFT_L) || held.contains(Keysym.SHIFT_R);
        }
        if (shift && !alreadyShifted) {
            sink.keyDown(Keysym.SHIFT_L, KeySink.ID_TEXT_SHIFT);
            send(keysym);
            sink.keyUp(KeySink.ID_TEXT_SHIFT);
        } else {
            send(keysym);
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
