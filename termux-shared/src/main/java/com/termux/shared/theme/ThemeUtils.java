package com.termux.shared.theme;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

public class ThemeUtils {

    public static final int ATTR_TEXT_COLOR_PRIMARY = android.R.attr.textColorPrimary;
    public static final int ATTR_TEXT_COLOR_SECONDARY = android.R.attr.textColorSecondary;
    public static final int ATTR_TEXT_COLOR = android.R.attr.textColor;
    public static final int ATTR_TEXT_COLOR_LINK = android.R.attr.textColorLink;

    /**
     * Will return true if system has enabled night mode.
     * https://developer.android.com/guide/topics/resources/providing-resources#NightQualifier
     */
    public static boolean isNightModeEnabled(Context context) {
        if (context == null) return false;
        Resources res = context.getResources();
        Configuration config = res != null ? res.getConfiguration() : null;
        return resolveSystemDarkTheme(config, context);
    }

    /**
     * Resolves whether dark mode should be active for {@link NightMode#SYSTEM}.
     * Checks the local configuration, application configuration, system configuration, and
     * {@link UiModeManager}.
     *
     * <p>Authoritative system sources ({@code Resources.getSystem()} and {@link UiModeManager})
     * take precedence over stale or inverted local/app configuration values. This protects Follow
     * System from battery-saver dark mode and OEM quirks where an {@link Activity} configuration
     * retains stale {@code UI_MODE_NIGHT_NO}/{@code UNDEFINED} (or leftover
     * {@code setLocalNightMode(MODE_NIGHT_YES)}) after switching back to {@link NightMode#SYSTEM}.
     */
    public static boolean resolveSystemDarkTheme(@Nullable Configuration localConfig, @Nullable Context context) {
        int localNight = localConfig != null
            ? (localConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK)
            : Configuration.UI_MODE_NIGHT_UNDEFINED;
        int appNight = Configuration.UI_MODE_NIGHT_UNDEFINED;
        int sysNight = Configuration.UI_MODE_NIGHT_UNDEFINED;
        int uiModeManagerNight = -1;

        if (context != null) {
            Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            Resources appRes = appCtx.getResources();
            Configuration appConfig = appRes != null ? appRes.getConfiguration() : null;
            if (appConfig != null) {
                appNight = appConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
            }
            try {
                UiModeManager uiModeManager = (UiModeManager) appCtx.getSystemService(Context.UI_MODE_SERVICE);
                if (uiModeManager != null) {
                    uiModeManagerNight = uiModeManager.getNightMode();
                }
            } catch (Exception ignored) {
                // Ignore service lookup failures on restricted/mocked contexts
            }
        }

        try {
            Resources sysRes = Resources.getSystem();
            Configuration sysConfig = sysRes != null ? sysRes.getConfiguration() : null;
            if (sysConfig != null) {
                sysNight = sysConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
            }
        } catch (Exception ignored) {
            // Ignore in unusual environments
        }

        return resolveSystemDarkThemeFlags(localNight, appNight, sysNight, uiModeManagerNight);
    }

    /** Pure flag evaluation for unit testing Follow System dark mode resolution. */
    public static boolean resolveSystemDarkThemeFlags(
        int localNightMask,
        int appNightMask,
        int systemNightMask,
        int uiModeManagerNight
    ) {
        // Authoritative system sources take precedence so stale/inverted local or app values
        // cannot flip Follow System from dark to light (or stick dark after switching from TRUE).
        if (systemNightMask == Configuration.UI_MODE_NIGHT_YES
            || uiModeManagerNight == UiModeManager.MODE_NIGHT_YES) {
            return true;
        }

        if (systemNightMask == Configuration.UI_MODE_NIGHT_NO
            && uiModeManagerNight == UiModeManager.MODE_NIGHT_NO) {
            return false;
        }

        // If system config and either app or local config agree on Light mode (e.g., scheduled
        // AUTO/CUSTOM during daytime), ignore a stale override on the other config.
        if (systemNightMask == Configuration.UI_MODE_NIGHT_NO
            && (appNightMask == Configuration.UI_MODE_NIGHT_NO
                || localNightMask == Configuration.UI_MODE_NIGHT_NO)) {
            return false;
        }

        // When system configuration is undefined, prefer explicit app Light mode over a stale
        // activity-local dark override (e.g., leftover setLocalNightMode(MODE_NIGHT_YES)).
        if (systemNightMask == Configuration.UI_MODE_NIGHT_UNDEFINED
            && appNightMask == Configuration.UI_MODE_NIGHT_NO) {
            return false;
        }

        // Fall back to app/local configuration (covers AUTO/CUSTOM schedules and unit test overrides).
        if (appNightMask == Configuration.UI_MODE_NIGHT_YES
            || localNightMask == Configuration.UI_MODE_NIGHT_YES) {
            return true;
        }

        if (localNightMask == Configuration.UI_MODE_NIGHT_NO
            || appNightMask == Configuration.UI_MODE_NIGHT_NO
            || systemNightMask == Configuration.UI_MODE_NIGHT_NO
            || uiModeManagerNight == UiModeManager.MODE_NIGHT_NO) {
            return false;
        }

        // Default to dark when all sources are undefined/unresolved (dark-first terminal UI).
        return true;
    }

    /**
     * Returns {@code true} if mode is set to {@link NightMode#TRUE}, {@code false} if set to
     * {@link NightMode#FALSE}, or {@link #isNightModeEnabled(Context)} for {@link NightMode#SYSTEM}
     * and unknown/{@code null} mode names (matching the {@link NightMode#SYSTEM} default).
     */
    public static boolean shouldEnableDarkTheme(Context context, String name) {
        if (NightMode.TRUE.getName().equals(name))
            return true;
        else if (NightMode.FALSE.getName().equals(name))
            return false;
        else
            return isNightModeEnabled(context);
    }


    /** Get {@link #ATTR_TEXT_COLOR_PRIMARY} value being used by current theme. */
    public static int getTextColorPrimary(Context context) {
        return getSystemAttrColor(context, ATTR_TEXT_COLOR_PRIMARY);
    }

    /** Get {@link #ATTR_TEXT_COLOR_SECONDARY} value being used by current theme. */
    public static int getTextColorSecondary(Context context) {
        return getSystemAttrColor(context, ATTR_TEXT_COLOR_SECONDARY);
    }

    /** Get {@link #ATTR_TEXT_COLOR} value being used by current theme. */
    public static int getTextColor(Context context) {
        return getSystemAttrColor(context, ATTR_TEXT_COLOR);
    }

    /** Get {@link #ATTR_TEXT_COLOR_LINK} value being used by current theme. */
    public static int getTextColorLink(Context context) {
        return getSystemAttrColor(context, ATTR_TEXT_COLOR_LINK);
    }



    /** Wrapper for {@link #getSystemAttrColor(Context, int, int)} with {@code def} value {@code 0}. */
    public static int getSystemAttrColor(Context context, int attr) {
        return getSystemAttrColor(context, attr, 0);
    }

    /**
     * Get a values defined by the current heme listed in attrs.
     *
     * @param context The context for operations. It must be an instance of {@link Activity} or
     *               {@link AppCompatActivity} or one with which a theme attribute can be got.
     *                Do no use application context.
     * @param attr The attr id.
     * @param def The def value to return.
     * @return Returns the {@code attr} value if found, otherwise {@code def}.
     */
    public static int getSystemAttrColor(Context context, int attr, int def) {
        TypedArray typedArray = context.getTheme().obtainStyledAttributes(new int[] { attr });
        int color = typedArray.getColor(0, def);
        typedArray.recycle();
        return color;
    }

}
