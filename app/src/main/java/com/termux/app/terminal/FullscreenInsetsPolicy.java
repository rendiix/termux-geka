package com.termux.app.terminal;

import android.graphics.Rect;
import android.os.Build;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;

/**
 * Stateless, capability-based policy for fullscreen system bars, display cutouts,
 * and IME insets across Android API 26–36+.
 *
 * <p>Centralizing these decisions avoids scattering SDK checks and OEM workarounds
 * across {@code TermuxActivity}, {@code TermuxActivityRootView}, and {@code FullScreenWorkAround}.
 */
public final class FullscreenInsetsPolicy {

    /** Strategy for system bar visibility in the current window state. */
    public enum SystemBarStrategy {
        /** Normal non-fullscreen window: show all system bars and let decor fit insets. */
        NON_FULLSCREEN,
        /** Full immersive mode: hide status bar, navigation bar, and caption bar. */
        HIDE_ALL,
        /**
         * Edge-to-edge fullscreen with status bar kept transparently visible while
         * navigation and caption bars stay hidden. Used consistently on Android 15+
         * (API 35+) in fullscreen mode to avoid both the resting black status-bar/cutout
         * strip when the IME is hidden and the 2x flashing caused by toggling status bar
         * visibility on IME show/hide.
         */
        KEEP_STATUS_BAR_TRANSPARENT
    }

    /** Follow-up action for re-enforcing fullscreen system bars from an inset callback. */
    public enum RehideAction {
        NONE,
        IMMEDIATE,
        IMMEDIATE_WITH_FOLLOWUP
    }

    private FullscreenInsetsPolicy() {}

    /**
     * Resolves {@link WindowManager.LayoutParams#layoutInDisplayCutoutMode} for the given SDK level.
     */
    public static int resolveCutoutMode(int sdkInt, boolean fullscreen) {
        if (!fullscreen || sdkInt < Build.VERSION_CODES.P) {
            return WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        }
        if (sdkInt >= Build.VERSION_CODES.R) {
            return WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        return WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    }

    /**
     * Returns whether status bars should remain transparently visible to avoid Android 15+
     * (API 35+) opt-out edge-to-edge IME/status-bar transition bugs.
     */
    public static boolean shouldKeepStatusBarVisibleForIme(int sdkInt, boolean imeActiveOrKept) {
        return sdkInt >= Build.VERSION_CODES.VANILLA_ICE_CREAM && imeActiveOrKept;
    }

    /**
     * Resolves the system bar visibility strategy for the current fullscreen state.
     */
    @NonNull
    public static SystemBarStrategy resolveSystemBarStrategy(int sdkInt, boolean fullscreen) {
        if (!fullscreen) {
            return SystemBarStrategy.NON_FULLSCREEN;
        }
        if (sdkInt >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            return SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT;
        }
        return SystemBarStrategy.HIDE_ALL;
    }

    /**
     * Resolves the system bar visibility strategy for the current fullscreen and IME state.
     *
     * <p>On API 35+, {@link SystemBarStrategy#KEEP_STATUS_BAR_TRANSPARENT} is used unconditionally
     * in fullscreen mode, so {@code imeActive} and {@code statusBarAlreadyKeptForIme} do not
     * change the selected strategy.
     */
    @NonNull
    public static SystemBarStrategy resolveSystemBarStrategy(int sdkInt,
                                                             boolean fullscreen,
                                                             boolean imeActive,
                                                             boolean statusBarAlreadyKeptForIme) {
        return resolveSystemBarStrategy(sdkInt, fullscreen);
    }

    /**
     * Computes root-view padding in true edge-to-edge fullscreen mode: zero padding for
     * cutouts and system bars, reserving bottom padding only for the active soft keyboard.
     */
    @NonNull
    public static Rect computeFullscreenPadding(int imeBottomPx) {
        return new Rect(0, 0, 0, Math.max(0, imeBottomPx));
    }

    /**
     * Computes the effective IME bottom inset on API &lt; 30 using system and stable insets.
     */
    public static int computeLegacyImeBottom(int systemWindowInsetBottom,
                                             int stableBottom,
                                             int cachedNavBarHeight) {
        int effectiveStable = Math.max(Math.max(0, cachedNavBarHeight), Math.max(0, stableBottom));
        return systemWindowInsetBottom > effectiveStable ? systemWindowInsetBottom : 0;
    }

    /**
     * Resolves whether the legacy resize workaround ({@code FullScreenWorkAround}) should run.
     */
    public static boolean shouldUseFullScreenWorkAround(int sdkInt,
                                                        boolean fullscreen,
                                                        boolean workAroundEnabled,
                                                        boolean inMultiWindowMode) {
        return sdkInt < Build.VERSION_CODES.R
            && fullscreen
            && workAroundEnabled
            && !inMultiWindowMode;
    }

    /**
     * Resolves display cutout safe insets safely across API levels:
     * API &lt; 28 has no cutout support; API 28–29 reads the direct cutout from the incoming
     * {@code WindowInsets} (avoiding stale {@code mRootWindowInsets} cache); API 30+ prefers
     * {@code Type.displayCutout()} with a direct-cutout fallback when zero.
     */
    @NonNull
    public static Insets resolveCutoutSafeInsets(int sdkInt,
                                                 @Nullable Insets typeCutoutInsets,
                                                 boolean hasDirectCutout,
                                                 int safeLeft,
                                                 int safeTop,
                                                 int safeRight,
                                                 int safeBottom) {
        if (sdkInt < Build.VERSION_CODES.P) {
            return Insets.NONE;
        }
        if (sdkInt >= Build.VERSION_CODES.R) {
            if (typeCutoutInsets != null
                && (typeCutoutInsets.left != 0 || typeCutoutInsets.top != 0
                    || typeCutoutInsets.right != 0 || typeCutoutInsets.bottom != 0)) {
                return typeCutoutInsets;
            }
            if (hasDirectCutout) {
                return Insets.of(
                    Math.max(0, safeLeft),
                    Math.max(0, safeTop),
                    Math.max(0, safeRight),
                    Math.max(0, safeBottom)
                );
            }
            return Insets.NONE;
        }
        if (hasDirectCutout) {
            return Insets.of(
                Math.max(0, safeLeft),
                Math.max(0, safeTop),
                Math.max(0, safeRight),
                Math.max(0, safeBottom)
            );
        }
        return Insets.NONE;
    }

    /**
     * Decides whether to re-apply hidden system bars when an inset dispatch observes
     * visible bars in fullscreen mode.
     */
    @NonNull
    public static RehideAction resolveRehideAction(@NonNull SystemBarStrategy strategy,
                                                   boolean imeJustHidden,
                                                   boolean imeJustShownWithStatusBar,
                                                   boolean systemBarsJustBecameVisible,
                                                   long nowUptimeMs,
                                                   long lastRehideUptimeMs,
                                                   long minIntervalMs) {
        if (strategy != SystemBarStrategy.HIDE_ALL) {
            return RehideAction.NONE;
        }
        if (imeJustHidden || imeJustShownWithStatusBar) {
            return RehideAction.IMMEDIATE_WITH_FOLLOWUP;
        }
        if (systemBarsJustBecameVisible) {
            if (lastRehideUptimeMs == 0L || (nowUptimeMs - lastRehideUptimeMs) >= minIntervalMs) {
                return RehideAction.IMMEDIATE;
            }
        }
        return RehideAction.NONE;
    }

    /**
     * Decides whether {@link SystemBarStrategy#KEEP_STATUS_BAR_TRANSPARENT} should re-issue
     * system-bar visibility calls from an inset dispatch.
     *
     * <p>Never re-issues {@code controller.show/hide} while an IME animation is in progress
     * (prevents mid-animation flicker at 120–165Hz), and never loops {@code controller.show(statusBars())}
     * when the strategy is already applied and {@code navBarVisibleWhenImeHidden} is {@code false}
     * (e.g., landscape fullscreen where the OS intentionally reports {@code statusBars()} invisible).
     */
    public static boolean shouldReapplyKeepStatusBarStrategy(boolean strategyAlreadyApplied,
                                                             boolean imeAnimating,
                                                             boolean navBarVisibleWhenImeHidden,
                                                             long nowUptimeMs,
                                                             long lastReapplyUptimeMs,
                                                             long minIntervalMs) {
        if (imeAnimating) {
            return false;
        }
        if (!strategyAlreadyApplied) {
            return true;
        }
        if (!navBarVisibleWhenImeHidden) {
            return false;
        }
        return lastReapplyUptimeMs == 0L || (nowUptimeMs - lastReapplyUptimeMs) >= minIntervalMs;
    }

    /**
     * Decides whether {@code onWindowFocusChanged(true)} should re-apply fullscreen system bar
     * hiding. Always reapplies after focus loss / stop / config change (when decor fits or strategy
     * is not applied). When the strategy is already applied (e.g. cold launch after
     * {@code prepareFullscreenWindowBeforeContent()}) and an initial inset dispatch transiently
     * reported visible system bars, skips re-issuing {@code controller.hide()} until the cooldown
     * interval has elapsed so the in-flight transition is not interrupted.
     */
    public static boolean shouldReapplyOnWindowFocusGain(boolean decorFitsApplied,
                                                         @Nullable SystemBarStrategy appliedStrategy,
                                                         boolean systemBarsVisibleInFullscreen,
                                                         long nowUptimeMs,
                                                         long lastRehideUptimeMs,
                                                         long minIntervalMs) {
        if (!decorFitsApplied || appliedStrategy == null) {
            return true;
        }
        if (!systemBarsVisibleInFullscreen) {
            return false;
        }
        return lastRehideUptimeMs == 0L || (nowUptimeMs - lastRehideUptimeMs) >= minIntervalMs;
    }

    /**
     * Computes the remaining cooldown delay in milliseconds before a deferred fullscreen
     * re-hide should run, or {@code 0L} when no cooldown remains.
     */
    public static long computeRemainingRehideDelayMs(long nowUptimeMs,
                                                     long lastRehideUptimeMs,
                                                     long minIntervalMs) {
        if (lastRehideUptimeMs == 0L || minIntervalMs <= 0L) {
            return 0L;
        }
        long elapsed = nowUptimeMs - lastRehideUptimeMs;
        if (elapsed < 0L || elapsed >= minIntervalMs) {
            return 0L;
        }
        return minIntervalMs - elapsed;
    }
}
