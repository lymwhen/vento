// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.graphics.shapes.Shapes_androidKt;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.shape.MaterialShapes;

/**
 * The Material 3 Expressive pentagon, rotating as a loading indicator.
 *
 * <p>The stock {@code LoadingIndicator} morphs through the whole shape set,
 * while the connecting screen wants a single stable shape: the rounded
 * pentagon from {@link MaterialShapes}, filled with the theme's primary colour
 * and turned at a constant speed.
 */
public final class PentagonLoadingIndicator extends View {

    private static final long PERIOD_MS = 1400;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path pentagon = Shapes_androidKt.toPath(MaterialShapes.PENTAGON.normalized());
    private final ValueAnimator animator;
    private float angle;

    public PentagonLoadingIndicator(Context context) {
        this(context, null);
    }

    public PentagonLoadingIndicator(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MaterialColors.getColor(this,
                androidx.appcompat.R.attr.colorPrimary, 0xff000000));
        animator = ValueAnimator.ofFloat(0f, 360f);
        animator.setDuration(PERIOD_MS);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            angle = (float) a.getAnimatedValue();
            invalidate();
        });
    }

    private void start() {
        if (!animator.isStarted()) {
            animator.start();
        }
    }

    private void stop() {
        animator.cancel();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isShown()) {
            start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            start();
        } else {
            stop();
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE && isShown()) {
            start();
        } else {
            stop();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        final float half = Math.min(w, h) * 0.96f / 2f;
        canvas.save();
        canvas.rotate(angle, w / 2f, h / 2f);
        canvas.translate(w / 2f, h / 2f);
        canvas.scale(half, half);
        canvas.drawPath(pentagon, paint);
        canvas.restore();
    }
}
