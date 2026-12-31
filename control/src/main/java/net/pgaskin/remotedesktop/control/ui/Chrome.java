// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: MIT

package net.pgaskin.remotedesktop.control.ui;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;

import net.pgaskin.remotedesktop.control.input.Config;
import net.pgaskin.remotedesktop.control.input.ExtensionKeyboard;
import net.pgaskin.remotedesktop.control.input.Joystick;
import net.pgaskin.remotedesktop.control.input.TapRegions;
import net.pgaskin.remotedesktop.control.input.Toolbar;

import java.util.List;
import java.util.function.Function;

/**
 * Draws the on-screen controls (the extension keyboard and its info bar, the
 * toolbar, the tap regions) and the cursor from the geometry those models
 * compute.
 *
 * <p>Those are models, not views: they decide where every part is and what
 * state it is in, and know nothing about a {@code Canvas}, which is what lets
 * them run under the JVM test harness. Something still has to put ink on the
 * screen, and two screens need the same ink (a test surface and a real
 * session), so it lives here rather than in either.
 */
public final class Chrome {

    private static final float RIPPLE_NANOS = 260e6f; // a key's ripple, start to finish
    private static final float BAR_FADE_DP = 40f;     // where the cursor starts pushing the bar out
    private static final float BAR_FADE_MIN = 0.1f;   // what is left of it: a hint, not a panel

    private final Config cfg;

    private final Paint panel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint marker = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    // keyPaint is also the label measurer, so its size must not change elsewhere.
    private final Paint keyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final LinearGradient shadowLeft;
    private final LinearGradient shadowRight;
    private final float shadowWidth;

    private final RectF box = new RectF();
    private final Path path = new Path();       // per-corner rounding
    private final float[] corners = new float[8];
    private final Rect bounds = new Rect();
    private final Matrix matrix = new Matrix();

    // The ripple: what was pressed, from where, and when. Both widgets claim
    // their own pointers, so no view ever sees the touch and has to be told.
    private Object lastPressed;
    private Object rippleOwner;
    private long rippleStartNanos;
    private float rippleX, rippleY;

    public Chrome(Config cfg) {
        this.cfg = cfg;
        marker.setStyle(Paint.Style.STROKE);
        marker.setStrokeWidth(1f);
        marker.setColor(0x66ffffff);
        text.setColor(0xffe8f0ff);
        keyPaint.setTextSize(cfg.dp(12.5f));
        keyPaint.setTextAlign(Paint.Align.CENTER);
        barPaint.setTextAlign(Paint.Align.CENTER);
        shadowWidth = cfg.dp(14);
        shadowLeft = new LinearGradient(0, 0, shadowWidth, 0,
                0x99000000, 0x00000000, android.graphics.Shader.TileMode.CLAMP);
        shadowRight = new LinearGradient(0, 0, shadowWidth, 0,
                0x00000000, 0x99000000, android.graphics.Shader.TileMode.CLAMP);
    }

    /** The keyboard measures its labels with our font, so it must be ours. */
    public void attach(ExtensionKeyboard keyboard) {
        keyboard.setLabelWidth(keyPaint::measureText);
    }

    /**
     * Call from the keyboard's own change notification: a new press starts a
     * ripple, and the press is the only moment its origin is known.
     */
    public void keyboardChanged(ExtensionKeyboard keyboard) {
        final ExtensionKeyboard.Key pressed = keyboard.pressedKey();
        if (pressed == lastPressed) {
            return;
        }
        lastPressed = pressed;
        if (pressed == null) {
            return;
        }
        startRipple(pressed, keyboard.pressedX(), keyboard.pressedY());
    }

    /** The same, from the toolbar's change notification. */
    public void toolbarChanged(Toolbar toolbar) {
        final Toolbar.Item pressed = toolbar.pressedItem();
        if (pressed == lastPressed) {
            return;
        }
        lastPressed = pressed;
        if (pressed == null) {
            return;
        }
        // The press position is not reported: a 44 dp button pressed from its
        // middle is what the ripple looks like either way, and the toolbar has
        // no reason to carry the coordinate the row does.
        for (Toolbar.Bounds b : toolbar.items()) {
            if (b.item() == pressed) {
                startRipple(pressed, b.centreX(), b.centreY());
                return;
            }
        }
    }

    private void startRipple(Object owner, float x, float y) {
        rippleOwner = owner;
        rippleStartNanos = System.nanoTime();
        rippleX = x;
        rippleY = y;
    }

    /**
     * Round {@link #path} into a rounded rectangle whose corners against the
     * edge of {@code (wl, wt, wr, wb)} (the window, or whatever the thing is
     * flush against) are square.
     *
     * <p>The button row is flush with the bottom of the screen and the wheel
     * strip with the right of it, and a 3 dp arc against a screen edge reads as
     * a slip rather than as a corner, with a sliver of desktop in it. The
     * inner corners keep the radius, so the parts still read as separate
     * targets. The ✕ and the wheel's handle are inset from everything and so
     * come out fully round, which is the same rule and not an exception to it.
     */
    private void edged(RectF r, float radius, float wl, float wt, float wr, float wb) {
        final boolean l = r.left <= wl, t = r.top <= wt;
        final boolean b = r.bottom >= wb;
        final boolean g = r.right >= wr;
        final float tl = (l || t) ? 0 : radius;
        final float tr = (g || t) ? 0 : radius;
        final float br = (g || b) ? 0 : radius;
        final float bl = (l || b) ? 0 : radius;
        corners[0] = corners[1] = tl;
        corners[2] = corners[3] = tr;
        corners[4] = corners[5] = br;
        corners[6] = corners[7] = bl;
        path.rewind();
        path.addRoundRect(r, corners, Path.Direction.CW);
    }

    // ---- the extension keyboard --------------------------------------------

    /**
     * The key row. Scrolling keys and their group dividers are clipped at the
     * fixed area; fixed keys are drawn after them, unclipped. A small edge
     * shadow at either end of the scrolling area marks hidden content there.
     *
     * @return whether another frame is wanted (a ripple is mid-flight)
     */
    public boolean drawKeyboard(Canvas c, ExtensionKeyboard keyboard, int viewWidth) {
        final float rowTop = keyboard.keyRowTop();
        final float rowBottom = keyboard.keyRowBottom();

        // ---- the key row ---------------------------------------------------
        // Translucent enough to keep the desktop visible underneath, dark enough
        // that the glyphs still read over a light window. The background reaches
        // the IME's top, or the window's bottom without one, so it also fills
        // under the navigation bar when the row is raised above it.
        panel.setColor(0x80000000);
        final float backgroundBottom = keyboard.backgroundBottomPx();
        box.set(0, rowTop, viewWidth, backgroundBottom);
        c.drawRect(box, panel);
        if (keyboard.navigationBarHeight() > 0) {
            final float viewHeight = keyboard.viewHeight();
            // Only fill the part of the bar not already covered by the row's
            // translucent background: painting it twice darkens the strip.
            final float navTop = Math.max(backgroundBottom,
                    viewHeight - keyboard.navigationBarHeight());
            if (navTop < viewHeight) {
                box.set(0, navTop, viewWidth, viewHeight);
                c.drawRect(box, panel);
            }
        }

        boolean animating = false;
        final float scrollRight = keyboard.scrollAreaRight();
        final List<ExtensionKeyboard.Key> fixed = keyboard.fixedKeys();

        final int save = c.save();
        c.clipRect(0, rowTop, scrollRight, rowBottom);
        for (ExtensionKeyboard.Bounds b : keyboard.keys()) {
            if (fixed.contains(b.key()) || b.right() <= 0 || b.left() >= scrollRight) {
                continue;
            }
            animating |= drawKey(c, keyboard, b);
        }
        drawGroupDividers(c, keyboard, rowTop, rowBottom, scrollRight);
        c.restoreToCount(save);

        for (ExtensionKeyboard.Bounds b : keyboard.keys()) {
            if (!fixed.contains(b.key()) || b.right() <= 0 || b.left() >= viewWidth) {
                continue;
            }
            animating |= drawKey(c, keyboard, b);
        }
        drawScrollShadows(c, keyboard, rowTop, rowBottom, scrollRight);
        return animating;
    }

    private boolean drawKey(Canvas c, ExtensionKeyboard keyboard, ExtensionKeyboard.Bounds b) {
        final boolean down = keyboard.pressedKey() == b.key();
        final ExtensionKeyboard.Sticky s = keyboard.sticky(b.key());
        // The key's own bounds, not the row's: a list of more than one line
        // puts them on different lines, and the two are the same rectangle
        // only while there is one.
        box.set(b.left(), b.top(), b.right(), b.bottom());

        // Flush rectangles with no chrome of their own, as the original draws
        // them: borders and margins turn forty keys into forty slabs, and the
        // group dividers are the only division the row needs.
        int colour = 0xe6ffffff;
        if (down) {
            panel.setColor(0xcc4a8cff);
            c.drawRect(box, panel);
            colour = 0xff0b0f14;
        } else if (s == ExtensionKeyboard.Sticky.LOCKED) {
            panel.setColor(0x804a8cff);
            c.drawRect(box, panel);
            colour = 0xffffffff;
        } else if (s == ExtensionKeyboard.Sticky.ONESHOT) {
            panel.setColor(0x404a8cff);
            c.drawRect(box, panel);
            colour = 0xffffffff;
        }

        boolean animating = drawRipple(c, b.key(), b.left(), b.top(), b.right(), b.bottom());

        final KeyIcons.Icon icon = KeyIcons.of(b.key().icon());
        final float underlineHalf;
        if (icon != null) {
            final float size = cfg.keyboardIconWidthPx;
            drawIcon(c, icon, b.centreX() - size / 2, b.centreY() - size / 2, size, colour);
            underlineHalf = size / 2;
        } else {
            keyPaint.setColor(colour);
            c.drawText(b.key().label(), b.centreX(), b.centreY() + cfg.dp(4.5f), keyPaint);
            underlineHalf = keyPaint.measureText(b.key().label()) / 2;
        }
        if (s == ExtensionKeyboard.Sticky.LOCKED) {
            panel.setColor(colour);
            c.drawRect(b.centreX() - underlineHalf, b.centreY() + cfg.dp(8),
                    b.centreX() + underlineHalf, b.centreY() + cfg.dp(9.2f), panel);
        }
        return animating;
    }

    private void drawGroupDividers(Canvas c, ExtensionKeyboard keyboard,
                                   float rowTop, float rowBottom, float scrollRight) {
        final float half = cfg.keyboardGroupDividerWidthPx / 2.0f;
        final float top = rowTop + cfg.keyboardGroupDividerInsetPx;
        final float bottom = rowBottom - cfg.keyboardGroupDividerInsetPx;
        if (bottom <= top) {
            return;
        }
        panel.setColor(0x40ffffff);
        for (float x : keyboard.dividers()) {
            if (x + half < 0 || x - half > scrollRight) {
                continue;
            }
            box.set(x - half, top, x + half, bottom);
            c.drawRect(box, panel);
        }
    }

    private void drawScrollShadows(Canvas c, ExtensionKeyboard keyboard,
                                   float rowTop, float rowBottom, float scrollRight) {
        final float w = Math.min(shadowWidth, scrollRight);
        if (w <= 0f) {
            return;
        }
        if (keyboard.overflowLeft()) {
            shadowPaint.setShader(shadowLeft);
            final int save = c.save();
            c.translate(0, rowTop);
            c.drawRect(0, 0, w, rowBottom - rowTop, shadowPaint);
            c.restoreToCount(save);
        }
        if (keyboard.overflowRight()) {
            shadowPaint.setShader(shadowRight);
            final int save = c.save();
            c.translate(scrollRight - w, rowTop);
            c.drawRect(0, 0, w, rowBottom - rowTop, shadowPaint);
            c.restoreToCount(save);
        }
    }

    /**
     * How opaque a thing floating over the desktop should be, given how far the
     * cursor is from it.
     *
     * <p>The toolbar floats over the desktop and would swallow the cursor once
     * it is pushed to the edge. The chrome is drawn after the cursor, so fading
     * rather than reordering keeps both visible; ramped rather than switched,
     * so it does not blink as the cursor grazes the boundary.
     */
    private float barFade(float l, float t, float r, float b, float cursorX, float cursorY) {
        final float d = Math.max(Math.max(l - cursorX, cursorX - r),
                Math.max(t - cursorY, cursorY - b));
        if (d <= 0) {
            return BAR_FADE_MIN;
        }
        final float ramp = cfg.dp(BAR_FADE_DP);
        if (d >= ramp) {
            return 1f;
        }
        return BAR_FADE_MIN + (1f - BAR_FADE_MIN) * (d / ramp);
    }

    // ---- the joystick ------------------------------------------------------

    /** The floating joystick or origin point, depending on the pan mode. */
    public void drawJoystick(Canvas c, Joystick joystick) {
        if (!joystick.visible()) {
            return;
        }
        final float bx = joystick.baseX(), by = joystick.baseY();
        final float br = joystick.baseRadius();
        if (joystick.mode() == Joystick.Mode.ORIGIN) {
            panel.setColor(joystick.repositioning() ? 0x664a5a70 : 0x40151a20);
            c.drawCircle(bx, by, br, panel);
            final KeyIcons.Icon glyph = KeyIcons.of(KeyIcons.ORIGIN);
            if (glyph != null) {
                final float size = br * 1.15f;
                drawIcon(c, glyph, bx - size / 2f, by - size / 2f, size,
                        joystick.panning() ? 0xffffffff
                                : joystick.repositioning() ? 0xccffffff : 0x99ffffff);
            }
            return;
        }
        final float kr = joystick.knobRadius();
        panel.setColor(joystick.repositioning() ? 0x664a5a70 : 0x40151a20);
        c.drawCircle(bx, by, br, panel);
        panel.setColor(joystick.panning() ? 0xcc6a7a90 : 0x994a5a70);
        c.drawCircle(joystick.knobX(), joystick.knobY(), kr, panel);
    }

    // ---- the toolbar --------------------------------------------------------

    /**
     * The column of buttons on the left edge.
     *
     * <p>Two rules the info bar does not have. <b>The hit test does not fade</b>:
     * a toolbar at a tenth is still a target at full size, which is the answer
     * to "can I press what I can barely see". And <b>a finger on it cancels the
     * fade</b>, since the widget under the finger must not be the faintest thing
     * on the screen.
     *
     * @return whether another frame is wanted (a ripple is mid-flight)
     */
    public boolean drawToolbar(Canvas c, Toolbar toolbar, int viewWidth, int viewHeight,
                               float cursorX, float cursorY) {
        if (!toolbar.visible() || toolbar.items().isEmpty()) {
            return false;
        }
        final float fade = toolbar.touched() ? 1f
                : barFade(toolbar.left(), toolbar.top(), toolbar.right(), toolbar.bottom(),
                        cursorX, cursorY);

        // Fainter than the info bar, which is a readout with nothing behind it:
        // this covers the picture, and what it has to do is be findable rather
        // than be looked at.
        final float l = toolbar.left(), top = toolbar.top();
        final float r = toolbar.right(), bottom = toolbar.bottom();
        final float radius = cfg.dp(8);
        box.set(l, top, r, bottom);
        panel.setColor(alpha(0x80000000, fade));
        edged(box, radius, 0, 0, viewWidth, viewHeight);
        c.drawPath(path, panel);

        boolean animating = false;
        final float icon = cfg.dp(22);
        for (Toolbar.Bounds b : toolbar.items()) {
            if (toolbar.pressedItem() == b.item()) {
                panel.setColor(alpha(0x1affffff, fade));
                c.drawRect(b.left(), b.top(), b.right(), b.bottom(), panel);
            }
            animating |= drawRipple(c, b.item(), b.left(), b.top(), b.right(), b.bottom());
            final KeyIcons.Icon glyph = KeyIcons.of(b.item().icon());
            if (glyph != null) {
                // A button whose thing is on reads like an armed modifier in the
                // info bar, and for the same reason: it is the one piece of
                // state this widget has to show.
                drawIcon(c, glyph, b.centreX() - icon / 2, b.centreY() - icon / 2, icon,
                        alpha(toolbar.active(b.item()) ? 0xffe8f0ff : 0x66ffffff, fade));
            }
        }

        return animating;
    }

    /** {@code argb} with its alpha scaled by {@code f}. */
    private static int alpha(int argb, float f) {
        final int a = Math.round(((argb >>> 24) & 0xff) * f);
        return (a << 24) | (argb & 0xffffff);
    }

    /**
     * A material-style ripple from where the finger landed, on the one thing it
     * belongs to. Hand-drawn because neither widget is a view per target (which
     * is the whole point of the claim-based routing), so there is no
     * {@code Drawable} to hang a {@code RippleDrawable} on.
     *
     * <p>Keyed on the object rather than on a key, so a toolbar button and an
     * extension key are the same case: whichever was last reported pressed owns
     * it.
     */
    private boolean drawRipple(Canvas c, Object owner,
                               float left, float top, float right, float bottom) {
        if (rippleStartNanos == 0 || rippleOwner == null || rippleOwner != owner) {
            return false;
        }
        final float t = (System.nanoTime() - rippleStartNanos) / RIPPLE_NANOS;
        if (t >= 1f) {
            rippleStartNanos = 0;
            return false;
        }
        // Fast out, slow in on the radius; linear fade, so a quick tap still
        // leaves a visible mark and a long hold does not glow for ever.
        final float grow = 1f - (1f - t) * (1f - t);
        final float max = Math.max(right - left, bottom - top);
        final int save = c.save();
        box.set(left, top, right, bottom);
        c.clipRect(box);
        panel.setColor((int) (0x2e * (1f - t)) << 24 | 0xffffff);
        c.drawCircle(rippleX, rippleY, max * (0.35f + 0.65f * grow), panel);
        c.restoreToCount(save);
        return true;
    }

    /**
     * A {@link KeyIcons} glyph, scaled from its unit box into a {@code size}
     * square at {@code (left, top)}. Stroked icons keep their weight relative to
     * the box, so ⇧ at 13 px and ⇧ at 18 px look like the same glyph.
     */
    private void drawIcon(Canvas c, KeyIcons.Icon icon, float left, float top,
                          float size, int colour) {
        final int save = c.save();
        c.translate(left, top);
        c.scale(size, size);
        if (icon.stroke() > 0) {
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(icon.stroke());
            // Round ends and corners: these are line drawings at 13–18 dp, where
            // a mitred corner on a 2 px stroke is a spike.
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
        } else {
            iconPaint.setStyle(Paint.Style.FILL);
        }
        iconPaint.setColor(colour);
        c.drawPath(icon.path(), iconPaint);
        c.restoreToCount(save);
    }

    // ---- the tap regions ---------------------------------------------------

    /**
     * The tap regions, which are otherwise invisible, drawn only so that "did
     * my finger land in the band?" is answerable while testing. Screen
     * coordinates, so this goes outside the viewport transform.
     */
    public void drawRegions(Canvas c, TapRegions regions, int viewWidth, int viewHeight) {
        text.setTextSize(cfg.dp(10));
        text.setColor(0xffe8f0ff);
        for (TapRegions.Region r : regions.regions()) {
            box.set(r.left() * viewWidth, r.top() * viewHeight,
                    r.right() * viewWidth, r.bottom() * viewHeight);
            c.drawRect(box, marker);
            // Labelled at the top of the band, not the middle: the bottom band
            // is where a HUD tends to live.
            c.drawText(r.name(), box.left + cfg.dp(6),
                    box.top + text.getTextSize() + cfg.dp(4), text);
        }
    }

    /**
     * The tap regions shown as a hint to a user who does not know they are
     * there.
     *
     * <p>The bands are the whole affordance this surface has: there is no
     * toolbar to notice and no button to find, which is the point of them and
     * also the one thing wrong with them. So they are drawn once, over a
     * desktop that is already up, with each band saying what it does.
     *
     * <p>Names are the region's, which are the caller's; {@code label} turns one
     * into the words a person reads, and a region it has nothing to say about is
     * outlined without one.
     *
     * @param alpha 0 to 1, so the caller owns the fade
     */
    public void drawRegionHints(Canvas c, TapRegions regions, int viewWidth, int viewHeight,
                                float alpha, Function<String, String> label) {
        final int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f);
        if (a == 0) {
            return;
        }
        final float inset = cfg.dp(3);
        final float radius = cfg.dp(8);
        text.setTextSize(cfg.dp(15));
        text.setTextAlign(Paint.Align.CENTER);
        for (TapRegions.Region r : regions.regions()) {
            box.set(r.left() * viewWidth + inset, r.top() * viewHeight + inset,
                    r.right() * viewWidth - inset, r.bottom() * viewHeight - inset);
            panel.setColor(0x151a20 | (a * 0xaa / 255) << 24);
            c.drawRoundRect(box, radius, radius, panel);
            marker.setColor(0xffffff | (a * 0x80 / 255) << 24);
            c.drawRoundRect(box, radius, radius, marker);

            final String words = label == null ? null : label.apply(r.name());
            if (words != null && !words.isEmpty()) {
                text.setColor(0xe8f0ff | a << 24);
                c.drawText(words, box.centerX(), box.centerY() + text.getTextSize() / 3f, text);
            }
        }
        marker.setColor(0x66ffffff);
        text.setTextAlign(Paint.Align.LEFT);
    }

    // ---- the cursor --------------------------------------------------------

    /**
     * Draw the remote cursor at its hotspot. A 32 px Windows pointer is not
     * multiplied by the whole display density, which would blow it up to 32 dp
     * and make every edge blurry: the longest side is capped at
     * {@link Config#cursorMaxDp} instead, while smaller shapes keep their own
     * size up to that cap.
     *
     * <p>The hotspot arrives here as a positive offset into the bitmap. The
     * original translates by {@code pos + hot*scale} with a <em>negated</em>
     * hotspot, because its native parser rewrites the cursor's rect to
     * {@code Rect(-hot, size - hot)}; subtracting the positive one gives the
     * same result.
     */
    public void drawCursor(Canvas c, android.graphics.Bitmap shape, float hotX, float hotY,
                           float screenX, float screenY, Paint bitmapPaint) {
        if (shape == null || shape.isRecycled()) {
            return;
        }
        final int longest = Math.max(shape.getWidth(), shape.getHeight());
        if (longest <= 0) {
            return;
        }
        final float cap = cfg.dp(Math.max(cfg.cursorMaxDp, 1.0f));
        float k = Math.max(cfg.density, 1.0f);
        if (longest * k > cap) {
            k = cap / longest;
        }
        matrix.reset();
        matrix.preScale(k, k);
        matrix.postTranslate(screenX - hotX * k, screenY - hotY * k);
        c.drawBitmap(shape, matrix, bitmapPaint);
    }
}
