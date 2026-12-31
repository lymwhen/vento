// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The shadow document and the remote key stream it produces, checked against
 * a small model of what a remote edit control does with those keys.
 */
public class TextSessionTest {

    /**
     * A remote edit control that starts empty, plus a readable log of every
     * key the session sent it. Selections keep the focus at the moving end,
     * which is the same convention {@link TextSession#setSelection} creates.
     */
    private static final class FakeRemote implements TextSession.Out {
        final StringBuilder text = new StringBuilder();
        final StringBuilder log = new StringBuilder();
        int caret;
        int anchor;

        @Override
        public void key(int keysym, boolean shift) {
            if (shift) {
                log.append('S');
            }
            switch (keysym) {
                case Keysym.BACKSPACE -> {
                    log.append('B');
                    if (anchor != caret) {
                        deleteSelection();
                    } else if (caret > 0) {
                        final int cp = text.codePointBefore(caret);
                        final int start = caret - Character.charCount(cp);
                        text.delete(start, caret);
                        caret = anchor = start;
                    }
                }
                case Keysym.DELETE -> {
                    log.append('D');
                    if (anchor != caret) {
                        deleteSelection();
                    } else if (caret < text.length()) {
                        final int cp = text.codePointAt(caret);
                        text.delete(caret, caret + Character.charCount(cp));
                    }
                }
                case Keysym.LEFT -> {
                    log.append('<');
                    if (shift) {
                        if (caret > 0) {
                            final int cp = text.codePointBefore(caret);
                            caret -= Character.charCount(cp);
                        }
                    } else {
                        if (anchor != caret) {
                            caret = Math.min(anchor, caret);
                        } else if (caret > 0) {
                            final int cp = text.codePointBefore(caret);
                            caret -= Character.charCount(cp);
                        }
                        anchor = caret;
                    }
                }
                case Keysym.RIGHT -> {
                    log.append('>');
                    if (shift) {
                        if (caret < text.length()) {
                            final int cp = text.codePointAt(caret);
                            caret += Character.charCount(cp);
                        }
                    } else {
                        if (anchor != caret) {
                            caret = Math.max(anchor, caret);
                        } else if (caret < text.length()) {
                            final int cp = text.codePointAt(caret);
                            caret += Character.charCount(cp);
                        }
                        anchor = caret;
                    }
                }
                case Keysym.RETURN -> {
                    log.append('E');
                    replaceSelection("\n");
                }
                case Keysym.TAB -> {
                    log.append('T');
                    replaceSelection("\t");
                }
                default -> {
                    final int cp = Keysym.toUnicode(keysym);
                    if (cp >= 0x20 && cp != 0x7f) {
                        log.appendCodePoint(cp);
                        replaceSelection(new String(Character.toChars(cp)));
                    } else {
                        log.append('?');
                    }
                }
            }
        }

        @Override
        public void character(int codePoint) {
            final String s = new String(Character.toChars(codePoint));
            log.append(s);
            replaceSelection(s);
        }

        private void replaceSelection(String s) {
            if (anchor != caret) {
                final int start = Math.min(anchor, caret);
                final int end = Math.max(anchor, caret);
                text.replace(start, end, s);
                caret = anchor = start + s.length();
            } else {
                text.insert(caret, s);
                caret += s.length();
                anchor = caret;
            }
        }

        private void deleteSelection() {
            final int start = Math.min(anchor, caret);
            final int end = Math.max(anchor, caret);
            text.delete(start, end);
            caret = anchor = start;
        }

        int selectionStart() {
            return Math.min(anchor, caret);
        }

        int selectionEnd() {
            return Math.max(anchor, caret);
        }
    }

    private static void assertSynced(TextSession s, FakeRemote r) {
        assertEquals(r.text.toString(), s.text().toString());
        assertEquals(r.selectionStart(), s.selectionStart());
        assertEquals(r.selectionEnd(), s.selectionEnd());
        assertEquals(r.caret, s.selectionEnd());
    }

    private static void rawKey(TextSession s, FakeRemote r, int keysym) {
        r.key(keysym, false);
        s.mirrorKey(keysym);
        assertSynced(s, r);
    }

    @Test
    public void typingAppDeletingAllAndTypingAgainWorks() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("APP", 1);
        assertEquals("APP", r.text.toString());
        assertSynced(s, r);

        r.log.setLength(0);
        s.deleteSurroundingText(1, 0, false);
        s.deleteSurroundingText(1, 0, false);
        s.deleteSurroundingText(1, 0, false);
        assertEquals("", r.text.toString());
        assertEquals("BBB", r.log.toString());
        assertSynced(s, r);

        r.log.setLength(0);
        s.commitText("A", 1);
        assertEquals("A", r.text.toString());
        assertEquals("A", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void composingRevisionSendsOnlyTheDifference() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.setComposingText("A", 1);
        s.setComposingText("AP", 1);
        s.setComposingText("APP", 1);
        assertEquals("APP", r.text.toString());
        assertSynced(s, r);

        r.log.setLength(0);
        s.commitText("Application", 1);
        assertEquals("Application", r.text.toString());
        // "A" is common; only "PP" goes back and "pplication" is typed.
        assertEquals("BBpplication", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void movingTheCaretBackThenTypingInsertsWithoutTouchingTheRest() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("hello world", 1);
        r.log.setLength(0);

        s.setSelection(5, 5);
        assertEquals("<<<<<<", r.log.toString());
        assertSynced(s, r);

        r.log.setLength(0);
        s.commitText(" big", 1);
        assertEquals("hello big world", r.text.toString());
        assertEquals(" big", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void composingAtAMovedCaretDoesNotDuplicateTheSentence() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("hello world", 1);
        s.setSelection(6, 6);
        r.log.setLength(0);

        s.setComposingText("b", 1);
        s.setComposingText("bi", 1);
        s.setComposingText("big", 1);
        s.commitText("big ", 1);
        assertEquals("hello big world", r.text.toString());
        assertEquals("big ", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void replaceTextCorrectsAnEarlierWord() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("teh cat", 1);
        r.log.setLength(0);

        s.replaceText(0, 3, "the", 1);
        assertEquals("the cat", r.text.toString());
        // Move from the end to the end of "teh", back over it, type "the".
        assertEquals("<<<<BBBthe", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void commitOverSelectionReplacesIt() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("hello", 1);
        r.log.setLength(0);

        s.setSelection(1, 4);
        assertEquals("<<<<S>S>S>", r.log.toString());
        assertEquals(1, r.selectionStart());
        assertEquals(4, r.selectionEnd());
        assertSynced(s, r);

        r.log.setLength(0);
        s.commitText("i", 1);
        assertEquals("hio", r.text.toString());
        assertEquals(">BBBi", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void deleteSurroundingDeletesBeforeAndAfterTheCaret() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("abcdef", 1);
        s.setSelection(3, 3);
        r.log.setLength(0);

        s.deleteSurroundingText(1, 1, false);
        assertEquals("abef", r.text.toString());
        assertEquals("BD", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void deleteSurroundingKeepsDeletingBeyondTheShadow() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("A", 1);
        s.deleteSurroundingText(1, 0, false);
        assertEquals("", r.text.toString());
        r.log.setLength(0);

        s.deleteSurroundingText(1, 0, false);
        s.deleteSurroundingText(1, 0, false);
        assertEquals("BB", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void imeSeesADeletablePlaceholderWhileTheShadowIsEmpty() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        assertEquals(" ", s.imeText().toString());
        assertEquals(1, s.imeSelectionStart());
        assertEquals(1, s.imeSelectionEnd());
        assertEquals(" ", s.imeTextBeforeCursor(1).toString());
        assertEquals("", s.imeTextAfterCursor(1).toString());
        assertNull(s.imeSelectedText());

        r.log.setLength(0);
        s.deleteSurroundingText(1, 0, false);
        assertEquals("B", r.log.toString());
        assertEquals(" ", s.imeText().toString());

        s.commitText("A", 1);
        assertEquals("A", s.imeText().toString());
        assertEquals(1, s.imeSelectionStart());
        s.deleteSurroundingText(1, 0, false);
        assertEquals(" ", s.imeText().toString());
        assertSynced(s, r);
    }

    @Test
    public void repeatedRawBackspaceMirrorsEachRepeat() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("APP", 1);
        rawKey(s, r, Keysym.BACKSPACE);
        rawKey(s, r, Keysym.BACKSPACE);
        rawKey(s, r, Keysym.BACKSPACE);
        assertEquals("", r.text.toString());
        assertTrue(s.length() == 0);
        // Another Backspace at the start still reaches the remote; the shadow stays empty.
        rawKey(s, r, Keysym.BACKSPACE);
        assertEquals("", r.text.toString());
    }

    @Test
    public void rawBackspaceAtTheShadowStartKeepsTheShadowAligned() {
        final FakeRemote r = new FakeRemote();
        r.text.append("Z");
        r.caret = r.anchor = 1;
        final TextSession s = new TextSession(r);
        s.commitText("abc", 1);
        assertEquals("Zabc", r.text.toString());
        assertEquals("abc", s.text().toString());

        s.setSelection(0, 0);
        assertEquals(1, r.caret);
        rawKey(s, r, Keysym.BACKSPACE);
        assertEquals("abc", r.text.toString());
        assertEquals(0, r.caret);
        assertEquals("abc", s.text().toString());
        rawKey(s, r, Keysym.forCharacter('x'));
        assertEquals("xabc", r.text.toString());
        assertEquals("xabc", s.text().toString());
    }

    @Test
    public void rawArrowPastTheShadowDropsIt() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("abc", 1);
        assertTrue(s.hasContext());
        s.mirrorKey(Keysym.RIGHT);
        assertFalse(s.hasContext());
        assertEquals("", s.text().toString());
    }

    @Test
    public void deleteAroundComposingLeavesTheComposingRegionIntact() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.setComposingText("abc", 1);
        r.log.setLength(0);
        s.deleteSurroundingText(1, 0, false);
        assertEquals("abc", r.text.toString());
        assertEquals("<<<B>>>", r.log.toString());
        assertEquals(0, s.composingStart());
        assertEquals(3, s.composingEnd());
        assertSynced(s, r);

        r.log.setLength(0);
        s.setComposingText("XY", 1);
        assertEquals("XY", r.text.toString());
        assertEquals("BBBXY", r.log.toString());
        assertEquals(0, s.composingStart());
        assertEquals(2, s.composingEnd());
        assertSynced(s, r);
    }

    @Test
    public void deleteSurroundingKeepsASelection() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("abcdef", 1);
        s.setSelection(2, 4);
        r.log.setLength(0);

        s.deleteSurroundingText(1, 0, false);
        assertEquals("acdef", r.text.toString());
        assertEquals(1, s.selectionStart());
        assertEquals(3, s.selectionEnd());
        assertEquals("cd", s.getSelectedText().toString());
        assertSynced(s, r);
    }

    @Test
    public void emojiRevisionIsOneBackspace() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.setComposingText("a\uD83D\uDE00", 1);
        r.log.setLength(0);
        s.setComposingText("a\uD83D\uDE03", 1);
        assertEquals("a\uD83D\uDE03", r.text.toString());
        assertEquals("B\uD83D\uDE03", r.log.toString());
        assertSynced(s, r);
    }

    @Test
    public void externalResetClearsTheShadowWithoutSendingKeys() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("hello", 1);
        assertTrue(s.hasContext());
        r.log.setLength(0);
        s.reset();
        assertFalse(s.hasContext());
        assertEquals("", s.text().toString());
        assertEquals("", r.log.toString());
        s.commitText("A", 1);
        assertEquals("A", r.log.toString());
    }

    @Test
    public void cursorQueriesFollowTheMovedCaret() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("hello", 1);
        s.setSelection(2, 2);
        assertEquals("he", s.getTextBeforeCursor(10).toString());
        assertEquals("llo", s.getTextAfterCursor(10).toString());
        assertEquals(null, s.getSelectedText());
        s.setSelection(1, 4);
        assertEquals("ell", s.getSelectedText().toString());
    }

    @Test
    public void rawEnterAndPrintableKeysUpdateTheShadow() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("a", 1);
        rawKey(s, r, Keysym.RETURN);
        rawKey(s, r, Keysym.TAB);
        rawKey(s, r, Keysym.forCharacter('b'));
        assertEquals("a\n\tb", r.text.toString());
        assertEquals("a\n\tb", s.text().toString());
    }

    @Test
    public void unchangedSelectionDuringCompositionKeepsStreamingRevisions() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        final String[] partials = {"语", "语音", "语音输", "语音输入", "语音输入。"};
        for (String partial : partials) {
            s.setComposingText(partial, 1);
            s.setSelection(s.selectionEnd(), s.selectionEnd());
        }
        s.commitText("语音输入。", 1);
        assertEquals("语音输入。", r.text.toString());
        assertSynced(s, r);
    }

    @Test
    public void rangeSelectionDuringCompositionKeepsComposing() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.setComposingText("ni", 1);
        s.setSelection(0, 2);
        s.setComposingText("你", 1);
        s.commitText("你", 1);
        assertEquals("你", r.text.toString());
        assertSynced(s, r);
    }

    @Test
    public void secondVoiceSentenceStreamsAfterTheFirstWithoutJumpingBack() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.setComposingText("第一句", 1);
        s.setSelection(s.selectionEnd(), s.selectionEnd());
        s.commitText("第一句。", 1);
        assertEquals(4, s.selectionEnd());

        s.setComposingText("第", 1);
        s.setSelection(s.selectionEnd(), s.selectionEnd());
        s.setComposingText("第二", 1);
        s.setSelection(s.selectionEnd(), s.selectionEnd());
        s.setComposingText("第二句", 1);
        s.commitText("第二句。", 1);
        assertEquals("第一句。第二句。", r.text.toString());
        assertSynced(s, r);
    }

    @Test
    public void rangeSelectionQueriesUseTheSelectionEdges() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("hello world", 1);
        s.setSelection(2, 5);
        assertEquals("he", s.getTextBeforeCursor(10).toString());
        assertEquals(" world", s.getTextAfterCursor(10).toString());
        assertEquals("llo", s.getSelectedText().toString());
    }

    @Test
    public void outOfRangeSelectionIsIgnored() {
        final FakeRemote r = new FakeRemote();
        final TextSession s = new TextSession(r);
        s.commitText("abc", 1);
        s.setSelection(1, 1);
        r.log.setLength(0);
        s.setSelection(10, 10);
        assertEquals(1, s.selectionStart());
        assertEquals(1, s.selectionEnd());
        assertEquals("", r.log.toString());
        assertSynced(s, r);
    }
}
