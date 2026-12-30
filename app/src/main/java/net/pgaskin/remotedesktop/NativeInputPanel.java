// SPDX-FileCopyrightText: 2026 Patrick Gaskin
// SPDX-License-Identifier: GPL-3.0-or-later

package net.pgaskin.remotedesktop;

import android.app.Activity;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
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
 * types it at the remote's current focus. The panel sits above the IME, and the
 * card width is capped like the connection panel.
 */
final class NativeInputPanel {

    interface Host {
        /** The user confirmed; {@code text} is non-empty. */
        void nativeInputConfirmed(String text);

        /** The panel closed, whether confirmed, cancelled or dismissed. */
        void nativeInputDismissed();
    }

    private static final int MAX_WIDTH_DP = 560;

    private final Activity activity;
    private final Host host;
    private final ViewGroup root;
    private final View overlay;
    private final MaterialCardView card;
    private final TextInputEditText field;
    private final MaterialButton confirm;
    private boolean showing;

    static NativeInputPanel show(Activity activity, Host host) {
        final NativeInputPanel panel = new NativeInputPanel(activity, host);
        panel.open();
        return panel;
    }

    private NativeInputPanel(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        root = activity.findViewById(android.R.id.content);
        overlay = LayoutInflater.from(activity)
                .inflate(R.layout.panel_native_input, root, false);
        card = overlay.findViewById(R.id.native_input_card);
        field = overlay.findViewById(R.id.native_input_text);
        confirm = overlay.findViewById(R.id.native_input_confirm);
        final View cancel = overlay.findViewById(R.id.native_input_cancel);

        card.setClickable(true);
        card.setOnClickListener(v -> {
        });
        overlay.setOnClickListener(v -> dismiss());
        cancel.setOnClickListener(v -> dismiss());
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
                confirm.setEnabled(s != null && s.length() > 0);
            }
        });
        ViewCompat.setOnApplyWindowInsetsListener(overlay, (v, insets) -> {
            final Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            final int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            final int side = Math.max(bars.left, bars.right) + dp(12);
            v.setPadding(side, bars.top + dp(8), side, Math.max(bars.bottom, ime) + dp(8));
            fitCard();
            return insets;
        });
        overlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitCard());
    }

    private void open() {
        showing = true;
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ViewCompat.requestApplyInsets(overlay);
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

    private void fitCard() {
        final int width = overlay.getWidth();
        if (width <= 0) {
            return;
        }
        final int available = width - overlay.getPaddingLeft() - overlay.getPaddingRight();
        final int wanted = Math.min(available, dp(MAX_WIDTH_DP));
        final ViewGroup.LayoutParams lp = card.getLayoutParams();
        if (wanted > 0 && lp.width != wanted) {
            lp.width = wanted;
            card.setLayoutParams(lp);
        }
    }

    private void confirm() {
        final Editable text = field.getText();
        final String value = text == null ? "" : text.toString();
        if (value.isEmpty()) {
            return;
        }
        hide();
        host.nativeInputDismissed();
        host.nativeInputConfirmed(value);
    }

    /** Close from the user: cancel, scrim tap or back. */
    void dismiss() {
        if (!showing) {
            return;
        }
        hide();
        host.nativeInputDismissed();
    }

    /** Close without calling the host, for the activity's teardown. */
    void dispose() {
        if (showing) {
            hide();
        }
    }

    boolean isShowing() {
        return showing;
    }

    private void hide() {
        showing = false;
        if (overlay.getParent() instanceof ViewGroup parent) {
            parent.removeView(overlay);
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }
}
