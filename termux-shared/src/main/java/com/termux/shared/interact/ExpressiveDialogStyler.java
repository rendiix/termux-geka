package com.termux.shared.interact;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;

import androidx.appcompat.app.AlertDialog;

import com.termux.shared.theme.NightMode;
import com.termux.shared.theme.ThemeUtils;

/**
 * Applies Material 3 Expressive surface, corner radius, border, and button styling
 * to AppCompat AlertDialogs without requiring a Material3 Activity theme.
 */
public final class ExpressiveDialogStyler {

    private ExpressiveDialogStyler() {}

    public static boolean isDark(Context context) {
        return ThemeUtils.shouldEnableDarkTheme(context, NightMode.getAppNightMode().getName());
    }

    public static int dialogThemeResId(Context context) {
        return isDark(context)
            ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
            : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert;
    }

    public static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }

    public static int primaryAccentColor(Context context) {
        return isDark(context) ? Color.parseColor("#80D4FF") : Color.parseColor("#00678A");
    }

    public static int surfaceTextColor(Context context) {
        return isDark(context) ? Color.parseColor("#E6EDF3") : Color.parseColor("#1A1C1E");
    }

    public static int secondaryTextColor(Context context) {
        return isDark(context) ? Color.parseColor("#A7B3C0") : Color.parseColor("#4B5563");
    }

    public static void applySurfaceAndButtons(Context context, AlertDialog dialog) {
        if (context == null || dialog == null) return;
        boolean dark = isDark(context);

        Window window = dialog.getWindow();
        if (window != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(context, 24));
            bg.setColor(dark ? Color.parseColor("#21262D") : Color.parseColor("#FFFFFF"));
            bg.setStroke(Math.max(1, dp(context, 0.8f)),
                dark ? Color.parseColor("#30363D") : Color.parseColor("#D0D7DE"));
            window.setBackgroundDrawable(bg);
        }

        int accent = primaryAccentColor(context);
        int muted = secondaryTextColor(context);

        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) positive.setTextColor(accent);

        Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutral != null) neutral.setTextColor(accent);

        Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) negative.setTextColor(muted);
    }

    public static void styleTextInput(Context context, EditText input) {
        if (context == null || input == null) return;
        boolean dark = isDark(context);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(context, 14));
        bg.setColor(dark ? Color.parseColor("#161B22") : Color.parseColor("#F0F2F5"));
        bg.setStroke(Math.max(1, dp(context, 1)),
            dark ? Color.parseColor("#30363D") : Color.parseColor("#CBD5E1"));
        input.setBackground(bg);
        int padH = dp(context, 14);
        int padV = dp(context, 12);
        input.setPadding(padH, padV, padH, padV);
        input.setTextColor(surfaceTextColor(context));
        input.setHintTextColor(secondaryTextColor(context));
    }
}
