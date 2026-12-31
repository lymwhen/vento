// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.content.Context;
import android.content.res.Configuration;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatImageView;

/**
 * The desktop preview on a home card: as wide as the column, and a fixed
 * fraction of that tall.
 *
 * <p>The cards are in a grid, so the picture cannot have a height in dp: the
 * column width depends on how many columns fit on the screen. It has a ratio
 * instead, chosen so that the picture plus the two lines of text under it is
 * roughly square at any column width.
 *
 * <p>Deliberately not the desktop's own aspect ratio: a 16:9 card beside a 4:3
 * one would look like two sizes of card rather than two desktops.
 *
 * <p>In a short window (a phone in landscape, or a split screen) the preview
 * is also capped by the available screen height, so the card stays compact
 * and leaves the next row in view.
 */
public final class PreviewImageView extends AppCompatImageView {

    /** Height as a fraction of width: the large card's 16:9 preview. */
    private static final float RATIO = 0.5625f;

    /** Cap on the preview's height as a fraction of the available screen height. */
    private static final float MAX_HEIGHT_FRACTION = 0.45f;

    public PreviewImageView(Context context) {
        super(context);
    }

    public PreviewImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public PreviewImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        final int width = getMeasuredWidth();
        float height = width * RATIO;
        final Configuration config = getResources().getConfiguration();
        if (config.screenHeightDp > 0) {
            final float available = config.screenHeightDp
                    * getResources().getDisplayMetrics().density;
            height = Math.min(height, available * MAX_HEIGHT_FRACTION);
        }
        setMeasuredDimension(width, Math.round(height));
    }
}
