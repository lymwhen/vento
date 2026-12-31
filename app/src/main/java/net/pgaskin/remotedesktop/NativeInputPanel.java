// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;

/**
 * The native input panel, laid over the session in its own window.
 *
 * <p>Not a dialog window: keeping the session window focused means held remote
 * keys and modifiers stay as the user left them, and the system IME simply
 * moves from the session's InputConnection to this panel's EditText and back.
 * Confirming hands the text to the host, which copies it to the clipboard and
 * types it at the remote's current focus.
 *
 * <p>The card can be dragged by its header and resized from its bottom-right
 * corner, so a floating IME, which does not report an inset, cannot keep it
 * covered. Position and size are saved per session key, so reconnecting to the
 * same target restores the last panel. The default avoids the IME: top-centred
 * when no docked IME inset is present, otherwise bottom-centred above it.
 */
final class NativeInputPanel {

    interface Host {
        /** The user confirmed; {@code text} is non-empty. */
        void nativeInputConfirmed(String text);

        /** The panel closed, whether confirmed, cancelled or dismissed. */
        void nativeInputDismissed();
    }

    /** Position and size remembered for one session target. */
    private static final class State {
        boolean positioned;
        float xFraction;
        float yFraction;
        float widthDp;
        float heightDp;
    }

    private static final String PREFS = "native_input";
    private static final int MAX_WIDTH_DP = 560;
    private static final int DEFAULT_HEIGHT_DP = 124;
    private static final int MIN_WIDTH_DP = 260;
    private static final int SIDE_MARGIN_DP = 12;
    private static final int VERTICAL_MARGIN_DP = 8;

    private final Activity activity;
    private final Host host;
    private final State state;
    private final String sessionKey;
    private final ViewGroup root;
    private final View overlay;
    private final View content;
    private final View header;
    private final View inputLayout;
    private final MaterialCardView card;
    private final TextInputEditText field;
    private final MaterialButton clear;
    private final MaterialButton confirm;
    private final FrameLayout.LayoutParams cardParams;
    private final float density;
    private final int touchSlop;
    private boolean showing;
    private int imeInset;
    private boolean dockedImeSeen;
    private int cardLeft, cardTop, cardWidth, cardHeight;

    static NativeInputPanel show(Activity activity, Host host, String sessionKey) {
        final NativeInputPanel panel = new NativeInputPanel(activity, host,
                load(activity, sessionKey), sessionKey);
        panel.open();
        return panel;
    }

    private NativeInputPanel(Activity activity, Host host, State state, String sessionKey) {
        this.activity = activity;
        this.host = host;
        this.state = state;
        this.sessionKey = sessionKey;
        density = activity.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        root = activity.findViewById(android.R.id.content);
        overlay = LayoutInflater.from(activity)
                .inflate(R.layout.panel_native_input, root, false);
        content = overlay.findViewById(R.id.native_input_content);
        header = overlay.findViewById(R.id.native_input_header);
        inputLayout = overlay.findViewById(R.id.native_input_field);
        card = overlay.findViewById(R.id.native_input_card);
        field = overlay.findViewById(R.id.native_input_text);
        clear = overlay.findViewById(R.id.native_input_clear);
        confirm = overlay.findViewById(R.id.native_input_confirm);
        final View cancel = overlay.findViewById(R.id.native_input_cancel);
        final View drag = overlay.findViewById(R.id.native_input_drag);
        final View title = overlay.findViewById(R.id.native_input_title);
        final View resize = overlay.findViewById(R.id.native_input_resize);

        cardParams = (FrameLayout.LayoutParams) card.getLayoutParams();
        cardParams.gravity = Gravity.TOP | Gravity.START;
        cardParams.width = dp(MAX_WIDTH_DP);
        cardParams.height = dp(DEFAULT_HEIGHT_DP);
        card.setLayoutParams(cardParams);

        card.setClickable(true);
        card.setOnClickListener(v -> {
        });
        overlay.setOnClickListener(v -> dismiss());
        cancel.setOnClickListener(v -> dismiss());
        clear.setOnClickListener(v -> {
            field.setText("");
            clearDraft();
        });
        confirm.setOnClickListener(v -> confirm());
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                final boolean hasText = s != null && s.length() > 0;
                clear.setEnabled(hasText);
                confirm.setEnabled(hasText);
            }
        });
        final String draft = loadDraft();
        if (!draft.isEmpty()) {
            field.setText(draft);
            field.setSelection(draft.length());
        }
        ViewCompat.setOnApplyWindowInsetsListener(overlay, (v, insets) -> {
            final Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            final int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            if (ime > 0) {
                dockedImeSeen = true;
            }
            imeInset = ime;
            v.setPadding(bars.left + dp(SIDE_MARGIN_DP),
                    bars.top + dp(VERTICAL_MARGIN_DP),
                    bars.right + dp(SIDE_MARGIN_DP),
                    Math.max(bars.bottom, ime) + dp(VERTICAL_MARGIN_DP));
            applyGeometry();
            return insets;
        });
        overlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyGeometry());
        installDrag(drag);
        installDrag(title);
        installDrag(header);
        installResize(resize);
    }

    private static State load(Context ctx, String sessionKey) {
        final State s = new State();
        if (sessionKey == null || sessionKey.isEmpty()) {
            return s;
        }
        final SharedPreferences p = ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final String prefix = sessionKey + ".";
        s.positioned = p.getBoolean(prefix + "positioned", false);
        s.xFraction = p.getFloat(prefix + "x", 0f);
        s.yFraction = p.getFloat(prefix + "y", 0f);
        s.widthDp = p.getFloat(prefix + "w", 0f);
        s.heightDp = p.getFloat(prefix + "h", 0f);
        return s;
    }

    private void persist() {
        if (sessionKey == null || sessionKey.isEmpty()) {
            return;
        }
        final SharedPreferences p = activity.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final String prefix = sessionKey + ".";
        p.edit()
                .putBoolean(prefix + "positioned", state.positioned)
                .putFloat(prefix + "x", state.xFraction)
                .putFloat(prefix + "y", state.yFraction)
                .putFloat(prefix + "w", state.widthDp)
                .putFloat(prefix + "h", state.heightDp)
                .apply();
    }

    private String loadDraft() {
        if (sessionKey == null || sessionKey.isEmpty()) {
            return "";
        }
        return activity.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(sessionKey + ".draft", "");
    }

    private void saveDraft(String text) {
        if (sessionKey == null || sessionKey.isEmpty()) {
            return;
        }
        final SharedPreferences p = activity.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final SharedPreferences.Editor editor = p.edit();
        if (text == null || text.isEmpty()) {
            editor.remove(sessionKey + ".draft");
        } else {
            editor.putString(sessionKey + ".draft", text);
        }
        editor.apply();
    }

    private void clearDraft() {
        saveDraft("");
    }

    private String currentText() {
        final Editable text = field.getText();
        return text == null ? "" : text.toString();
    }

    private void open() {
        showing = true;
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ViewCompat.requestApplyInsets(overlay);
        overlay.post(this::applyGeometry);
        field.post(() -> {
            if (!showing) {
                return;
            }
            field.requestFocus();
            final Editable text = field.getText();
            if (text != null) {
                field.setSelection(text.length());
            }
            final Window window = activity.getWindow();
            if (window != null) {
                final WindowInsetsControllerCompat controller =
                        WindowCompat.getInsetsController(window, field);
                if (controller != null) {
                    controller.show(WindowInsetsCompat.Type.ime());
                }
            }
        });
    }

    private int contentWidth() {
        return Math.max(0, overlay.getWidth() - overlay.getPaddingLeft() - overlay.getPaddingRight());
    }

    private int contentHeight() {
        return Math.max(0, overlay.getHeight() - overlay.getPaddingTop() - overlay.getPaddingBottom());
    }

    /**
     * The smallest card that still shows the header and one full line of the
     * outlined field, including its border and vertical padding.
     */
    private int minCardHeight() {
        final int headerH = header.getHeight() > 0 ? header.getHeight() : dp(32);
        final int fieldPad = field.getTotalPaddingTop() + field.getTotalPaddingBottom();
        final int fieldH = Math.max(field.getLineHeight() + fieldPad, dp(56)) + dp(6);
        final int marginTop = ((ViewGroup.MarginLayoutParams) inputLayout.getLayoutParams()).topMargin;
        return content.getPaddingTop() + headerH + marginTop + fieldH + content.getPaddingBottom();
    }

    private void applyGeometry() {
        if (overlay.getWidth() <= 0 || overlay.getHeight() <= 0) {
            return;
        }
        final int contentW = contentWidth();
        final int contentH = contentHeight();
        if (contentW <= 0 || contentH <= 0) {
            return;
        }
        final int minW = Math.min(dp(MIN_WIDTH_DP), contentW);
        final int minH = Math.min(contentH, minCardHeight());
        final int w;
        if (state.widthDp > 0f) {
            w = clamp(Math.round(state.widthDp * density), minW, contentW);
        } else {
            w = Math.min(contentW, dp(MAX_WIDTH_DP));
        }
        final int h;
        if (state.heightDp > 0f) {
            h = clamp(Math.round(state.heightDp * density), minH, contentH);
        } else {
            h = Math.min(contentH, Math.max(minH, dp(DEFAULT_HEIGHT_DP)));
        }
        final int maxLeft = Math.max(0, contentW - w);
        final int maxTop = Math.max(0, contentH - h);
        final int left;
        final int top;
        if (state.positioned) {
            left = clamp(Math.round(state.xFraction * maxLeft), 0, maxLeft);
            top = clamp(Math.round(state.yFraction * maxTop), 0, maxTop);
        } else if (imeInset > 0 || dockedImeSeen) {
            left = maxLeft / 2;
            top = maxTop;
        } else {
            left = maxLeft / 2;
            top = 0;
        }
        cardLeft = left;
        cardTop = top;
        cardWidth = w;
        cardHeight = h;
        cardParams.width = w;
        cardParams.height = h;
        cardParams.leftMargin = left;
        cardParams.topMargin = top;
        card.setLayoutParams(cardParams);
    }

    private void installDrag(View target) {
        target.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startLeft, startTop;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startLeft = cardLeft;
                        startTop = cardTop;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        final float dx = e.getRawX() - downX;
                        final float dy = e.getRawY() - downY;
                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                        }
                        if (dragging) {
                            moveCard(startLeft, startTop, dx, dy);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragging) {
                            rememberPosition();
                            persist();
                        }
                        dragging = false;
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void moveCard(int startLeft, int startTop, float dx, float dy) {
        final int maxLeft = Math.max(0, contentWidth() - cardWidth);
        final int maxTop = Math.max(0, contentHeight() - cardHeight);
        cardLeft = clamp(startLeft + Math.round(dx), 0, maxLeft);
        cardTop = clamp(startTop + Math.round(dy), 0, maxTop);
        cardParams.leftMargin = cardLeft;
        cardParams.topMargin = cardTop;
        card.setLayoutParams(cardParams);
        rememberPosition();
    }

    private void installResize(View target) {
        target.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startW, startH, startLeft, startTop;
            private boolean resizing;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startW = cardWidth;
                        startH = cardHeight;
                        startLeft = cardLeft;
                        startTop = cardTop;
                        resizing = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        final float dx = e.getRawX() - downX;
                        final float dy = e.getRawY() - downY;
                        if (!resizing && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            resizing = true;
                        }
                        if (resizing) {
                            resizeCard(startW, startH, startLeft, startTop, dx, dy);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (resizing) {
                            rememberSizeAndPosition();
                            persist();
                        }
                        resizing = false;
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void resizeCard(int startW, int startH, int startLeft, int startTop,
                            float dx, float dy) {
        final int contentW = contentWidth();
        final int contentH = contentHeight();
        final int minW = Math.min(dp(MIN_WIDTH_DP), contentW);
        final int minH = Math.min(contentH, minCardHeight());
        final int maxW = Math.max(minW, contentW - startLeft);
        final int maxH = Math.max(minH, contentH - startTop);
        final int w = clamp(startW + Math.round(dx), minW, maxW);
        final int h = clamp(startH + Math.round(dy), minH, maxH);
        cardLeft = startLeft;
        cardTop = startTop;
        cardWidth = w;
        cardHeight = h;
        cardParams.width = w;
        cardParams.height = h;
        cardParams.leftMargin = cardLeft;
        cardParams.topMargin = cardTop;
        card.setLayoutParams(cardParams);
        rememberSizeAndPosition();
    }

    private void rememberPosition() {
        final int maxLeft = Math.max(0, contentWidth() - cardWidth);
        final int maxTop = Math.max(0, contentHeight() - cardHeight);
        state.positioned = true;
        state.xFraction = maxLeft > 0 ? (float) cardLeft / maxLeft : 0f;
        state.yFraction = maxTop > 0 ? (float) cardTop / maxTop : 0f;
    }

    private void rememberSizeAndPosition() {
        state.widthDp = cardWidth / density;
        state.heightDp = cardHeight / density;
        rememberPosition();
    }

    private void confirm() {
        final String value = currentText();
        if (value.isEmpty()) {
            return;
        }
        clearDraft();
        hide();
        host.nativeInputDismissed();
        host.nativeInputConfirmed(value);
    }

    /** Close from the user: cancel, scrim tap or back. */
    void dismiss() {
        if (!showing) {
            return;
        }
        saveDraft(currentText());
        hide();
        host.nativeInputDismissed();
    }

    /** Close without calling the host, for the activity's teardown. */
    void dispose() {
        if (showing) {
            saveDraft(currentText());
            hide();
        }
    }

    boolean isShowing() {
        return showing;
    }

    private void hide() {
        if (!showing) {
            return;
        }
        showing = false;
        persist();
        if (overlay.getParent() instanceof ViewGroup parent) {
            parent.removeView(overlay);
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }

    private static int clamp(int value, int lo, int hi) {
        return value < lo ? lo : Math.min(value, hi);
    }
}
