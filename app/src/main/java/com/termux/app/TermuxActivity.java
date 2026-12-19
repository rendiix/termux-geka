package com.termux.app;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import com.termux.R;
import com.termux.app.api.file.FileReceiverActivity;
import com.termux.app.terminal.FullscreenInsetsPolicy;
import com.termux.app.terminal.TermuxActivityRootView;
import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.app.terminal.io.FullScreenWorkAround;
import com.termux.app.terminal.io.TermuxTerminalExtraKeys;
import com.termux.shared.activities.ReportActivity;
import com.termux.shared.activity.ActivityUtils;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.data.IntentUtils;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.data.DataUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY;
import com.termux.app.activities.SettingsActivity;
import com.termux.app.styling.TermuxBackgroundRepository;
import com.termux.app.styling.TermuxStylingManager;
import com.termux.app.terminal.TerminalBackgroundView;
import com.termux.shared.termux.crash.TermuxCrashUtils;
import com.termux.app.settings.TermuxPropertiesRepository;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.app.terminal.io.TerminalToolbarViewPager;
import com.termux.app.terminal.TermuxTerminalViewClient;
import com.termux.app.terminal.split.SplitLayoutPreset;
import com.termux.app.terminal.split.SplitPaneLayoutEngine;
import com.termux.app.terminal.split.SplitPaneState;
import com.termux.app.terminal.split.SplitPlanResult;
import com.termux.app.terminal.split.TerminalSplitContainerView;
import com.termux.shared.termux.extrakeys.ExtraKeysView;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.termux.theme.TermuxThemeUtils;
import com.termux.shared.theme.NightMode;
import com.termux.shared.view.ViewUtils;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.terminal.TextStyle;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.customview.widget.ViewDragHelper;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.viewpager.widget.ViewPager;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * A terminal emulator activity.
 * <p/>
 * See
 * <ul>
 * <li>http://www.mongrel-phones.com.au/default/how_to_make_a_local_service_and_bind_to_it_in_android</li>
 * <li>https://code.google.com/p/android/issues/detail?id=6426</li>
 * </ul>
 * about memory leaks.
 */
public final class TermuxActivity extends AppCompatActivity implements ServiceConnection {

    /**
     * The connection to the {@link TermuxService}. Requested in {@link #onCreate(Bundle)} with a call to
     * {@link #bindService(Intent, ServiceConnection, int)}, and obtained and stored in
     * {@link #onServiceConnected(ComponentName, IBinder)}.
     */
    TermuxService mTermuxService;

    /**
     * The {@link TerminalView} shown in  {@link TermuxActivity} that displays the terminal.
     */
    TerminalView mTerminalView;

    /**
     * Multi-pane split container managing 1..4 visible {@link TerminalView} panes.
     */
    private TerminalSplitContainerView mSplitContainer;
    private SplitPaneState mSplitState = new SplitPaneState();
    private final Set<TerminalView> mConfiguredTerminalViews = Collections.newSetFromMap(new WeakHashMap<>());
    private SplitLayoutPreset mPendingSplitPreset;
    private ArrayList<String> mPendingSplitHandles;
    private int mPendingSplitActiveSlot = 0;
    private float mPendingSplitPrimaryRatio = Float.NaN;
    private float mPendingSplitSecondaryRatio = Float.NaN;
    private SplitPaneState mPendingPreZoomSplitState = null;
    private boolean mBroadcastInputEnabled = false;
    private final TerminalView.InputMirror mBroadcastInputMirror = new TerminalView.InputMirror() {
        @Override
        public void onMirrorWrite(TerminalSession source, String data) {
            mirrorBroadcastInput(source, data, false, 0);
        }

        @Override
        public void onMirrorCodePoint(TerminalSession source, boolean altDown, int codePoint) {
            mirrorBroadcastInput(source, null, altDown, codePoint);
        }
    };

    /**
     *  The {@link TerminalViewClient} interface implementation to allow for communication between
     *  {@link TerminalView} and {@link TermuxActivity}.
     */
    TermuxTerminalViewClient mTermuxTerminalViewClient;

    /**
     *  The {@link TerminalSessionClient} interface implementation to allow for communication between
     *  {@link TerminalSession} and {@link TermuxActivity}.
     */
    TermuxTerminalSessionActivityClient mTermuxTerminalSessionActivityClient;

    /**
     * Termux app shared preferences manager.
     */
    private TermuxAppSharedPreferences mPreferences;

    /**
     * Termux app SharedProperties loaded from termux.properties
     */
    private TermuxAppSharedProperties mProperties;

    /**
     * The root view of the {@link TermuxActivity}.
     */
    TermuxActivityRootView mTermuxActivityRootView;

    /**
     * The space at the bottom of {@link @mTermuxActivityRootView} of the {@link TermuxActivity}.
     */
    View mTermuxActivityBottomSpaceView;

    /**
     * The terminal extra keys view.
     */
    ExtraKeysView mExtraKeysView;

    /**
     * The client for the {@link #mExtraKeysView}.
     */
    TermuxTerminalExtraKeys mTermuxTerminalExtraKeys;

    /**
     * Modern Material 3 Expressive Session Drawer bridge.
     */
    com.termux.app.ui.drawer.SessionDrawerBridge mSessionDrawerBridge;

    /**
     * Material 3 Expressive floating pills, bottom sheet, and dialogs overlay bridge.
     */
    com.termux.app.ui.terminal.TerminalUiOverlayBridge mTerminalUiOverlayBridge;

    /**
     * The {@link TermuxActivity} broadcast receiver for various things like terminal style configuration changes.
     */
    private final BroadcastReceiver mTermuxActivityBroadcastReceiver = new TermuxActivityBroadcastReceiver();

    /**
     * If between onResume() and onStop(). Note that only one session is in the foreground of the terminal view at the
     * time, so if the session causing a change is not in the foreground it should probably be treated as background.
     */
    private boolean mIsVisible;

    /**
     * If onResume() was called after onCreate().
     */
    private boolean mIsOnResumeAfterOnCreate = false;

    /**
     * If activity was restarted like due to call to {@link #recreate()} after receiving
     * {@link TERMUX_ACTIVITY#ACTION_RELOAD_STYLE}, system dark night mode was changed or activity
     * was killed by android.
     */
    private boolean mIsActivityRecreated = false;

    /**
     * The {@link TermuxActivity} is in an invalid state and must not be run.
     */
    private boolean mIsInvalidState;

    private boolean mIsBroadcastReceiverRegistered = false;
    private boolean mIsRootViewGlobalLayoutListenerRegistered = false;
    private static final AtomicBoolean sCrashLogCheckedForProcess = new AtomicBoolean(false);

    private int mNavBarHeight;

    private float mTerminalToolbarDefaultHeight;
    private float mLastConfigDensity = -1f;
    private ValueAnimator mToolbarHeightAnimator;
    private DrawerLayout mDrawerLayout;
    private ViewPager mTerminalToolbarViewPager;
    private long mAppliedColorGeneration = -1L;
    private long mAppliedFontGeneration = -1L;
    private long mAppliedExtraKeysGeneration = -1L;
    private long mAppliedPropertiesGeneration = -1L;
    private long mAppliedBackgroundGeneration = -1L;
    private long mAppliedBackgroundImageGeneration = -1L;
    private TerminalBackgroundView mTerminalBackgroundView;
    private int mLastBackgroundOrientation = Configuration.ORIENTATION_UNDEFINED;
    private boolean mHasActiveBackgroundImage = false;
    private int mActiveBackgroundAlpha = 255;
    private String mLoadedBackgroundFilePath = null;
    private long mLoadedBackgroundFileStamp = 0L;
    private final AtomicInteger mBackgroundLoadGeneration = new AtomicInteger(0);
    private static final ExecutorService sBackgroundLoadExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TermuxBgLoader");
        t.setDaemon(true);
        return t;
    });
    private boolean mLastImeVisibleInFullscreen = false;
    private boolean mStatusBarKeptVisibleForImeInFullscreen = false;
    private FullscreenInsetsPolicy.SystemBarStrategy mLastAppliedSystemBarStrategy = null;
    private boolean mFullscreenDecorFitsApplied = false;
    private Boolean mLastAppliedLightStatusBars = null;
    private boolean mAppliedFullscreenPadding = false;
    private final Rect mLastFullscreenPadding = new Rect();
    private boolean mHasWindowFocus = true;
    private boolean mLastSystemBarsVisibleInFullscreen = false;
    private long mLastFullscreenRehideUptimeMs = 0L;
    private LegacyBarBackgroundState mSavedLegacyStatusBarState = null;
    private LegacyBarBackgroundState mSavedLegacyNavBarState = null;
    private int mLastTerminalBackgroundColor = Color.BLACK;
    private Runnable mPendingFullscreenRehideRunnable = null;
    private Runnable mPendingFullscreenFollowupRehideRunnable = null;
    private static final long MIN_FULLSCREEN_INSET_REHIDE_INTERVAL_MS = 250L;
    private static final long FULLSCREEN_IME_SETTLE_REHIDE_DELAY_MS = 180L;

    private static final class LegacyBarBackgroundState {
        final WeakReference<View> viewRef;
        final Drawable background;
        final float alpha;
        final int visibility;

        LegacyBarBackgroundState(View view, Drawable background, float alpha, int visibility) {
            this.viewRef = new WeakReference<>(view);
            this.background = background;
            this.alpha = alpha;
            this.visibility = visibility;
        }

        boolean matches(View view) {
            return view != null && viewRef.get() == view;
        }
    }
    private SplitPaneState mPreZoomSplitState = null;

    private static final String ARG_TERMINAL_TOOLBAR_TEXT_INPUT = "terminal_toolbar_text_input";
    private static final String ARG_ACTIVITY_RECREATED = "activity_recreated";
    private static final String ARG_SPLIT_PRESET = "split_preset";
    private static final String ARG_SPLIT_HANDLES = "split_handles";
    private static final String ARG_SPLIT_ACTIVE_SLOT = "split_active_slot";
    private static final String ARG_SPLIT_PRIMARY_RATIO = "split_primary_ratio";
    private static final String ARG_SPLIT_SECONDARY_RATIO = "split_secondary_ratio";
    private static final String ARG_PRE_ZOOM_SPLIT_STATE = "pre_zoom_split_state";

    private static final String LOG_TAG = "TermuxActivity";

    @Override
    public void onCreate(Bundle savedInstanceState) {
        Logger.logDebug(LOG_TAG, "onCreate");
        mIsOnResumeAfterOnCreate = true;

        if (savedInstanceState != null) {
            mIsActivityRecreated = savedInstanceState.getBoolean(ARG_ACTIVITY_RECREATED, false);
            String savedPresetId = savedInstanceState.getString(ARG_SPLIT_PRESET);
            if (savedPresetId != null) {
                mPendingSplitPreset = SplitLayoutPreset.fromId(savedPresetId);
                mPendingSplitHandles = savedInstanceState.getStringArrayList(ARG_SPLIT_HANDLES);
                mPendingSplitActiveSlot = savedInstanceState.getInt(ARG_SPLIT_ACTIVE_SLOT, 0);
                mPendingSplitPrimaryRatio = savedInstanceState.getFloat(ARG_SPLIT_PRIMARY_RATIO, Float.NaN);
                mPendingSplitSecondaryRatio = savedInstanceState.getFloat(ARG_SPLIT_SECONDARY_RATIO, Float.NaN);
            }
            mPendingPreZoomSplitState = SplitPaneLayoutEngine.deserializeState(
                savedInstanceState.getString(ARG_PRE_ZOOM_SPLIT_STATE)
            );
        }

        // Delete ReportInfo serialized object files from cache older than 14 days
        ReportActivity.deleteReportInfoFilesOlderThanXDays(this, 14, false);

        // Load Termux app SharedProperties from disk unless TermuxApplication just loaded it on cold start
        mProperties = TermuxAppSharedProperties.getProperties();
        if (!mProperties.wasLoadedFromDiskRecently(2000L)) {
            reloadProperties();
        }

        setActivityTheme();

        super.onCreate(savedInstanceState);

        if (mProperties != null && mProperties.isUsingFullScreen()) {
            prepareFullscreenWindowBeforeContent();
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (mTerminalUiOverlayBridge != null && mTerminalUiOverlayBridge.hasContextSheet()) {
                    mTerminalUiOverlayBridge.dismissContextSheet();
                    return;
                }
                if (mTerminalUiOverlayBridge != null && mTerminalUiOverlayBridge.hasLinkTargetPill()) {
                    mTerminalUiOverlayBridge.dismissLinkTargetPill();
                    return;
                }
                if (stopSelectionInVisiblePanes()) {
                    return;
                }
                DrawerLayout drawer = getDrawer();
                if (drawer != null && drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawers();
                } else if (mProperties != null && mProperties.isBackKeyTheEscapeKey()) {
                    TerminalSession currentSession = getCurrentSession();
                    if (currentSession != null) {
                        currentSession.writeCodePoint(false, 27);
                    }
                    if (mTerminalView != null) {
                        mTerminalView.resetCursorBlinker();
                    }
                } else if (isPaneZoomed()) {
                    togglePaneZoom(0);
                } else {
                    finishActivityIfNotFinishing();
                }
            }
        });

        setContentView(R.layout.activity_termux);

        mSessionDrawerBridge = new com.termux.app.ui.drawer.SessionDrawerBridge(this);
        mTerminalUiOverlayBridge = new com.termux.app.ui.terminal.TerminalUiOverlayBridge(this);

        // Load termux shared preferences
        // This will also fail if TermuxConstants.TERMUX_PACKAGE_NAME does not equal applicationId
        mPreferences = TermuxAppSharedPreferences.build(this, true);
        if (mPreferences == null) {
            // An AlertDialog should have shown to kill the app, so we don't continue running activity code
            mIsInvalidState = true;
            return;
        }

        setMargins();
        setupDrawerLayout();

        mTermuxActivityRootView = findViewById(R.id.activity_termux_root_view);
        if (mTermuxActivityRootView != null) {
            if (mProperties != null && mProperties.isUsingFullScreen()) {
                mTermuxActivityRootView.setFitsSystemWindows(false);
                clearStaleContentPadding(mTermuxActivityRootView);
                if (getWindow() != null) {
                    clearLegacySystemBarBackgroundViews(getWindow().getDecorView());
                }
            }
            mTermuxActivityRootView.setActivity(this);
            mTermuxActivityRootView.setOnApplyWindowInsetsListener((v, insets) -> {
                WindowInsetsCompat compat = WindowInsetsCompat.toWindowInsetsCompat(insets, v);
                int statusBarTop;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    statusBarTop = Math.max(
                        compat.getInsets(WindowInsetsCompat.Type.statusBars()).top,
                        compat.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars()).top
                    );
                    mNavBarHeight = compat.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars()).bottom;
                } else {
                    @SuppressWarnings("deprecation")
                    int sysTop = compat.getSystemWindowInsetTop();
                    @SuppressWarnings("deprecation")
                    int stableTop = compat.getStableInsetTop();
                    @SuppressWarnings("deprecation")
                    int stableBottom = compat.getStableInsetBottom();
                    statusBarTop = Math.max(sysTop, stableTop);
                    mNavBarHeight = stableBottom;
                }
                TermuxActivityRootView.setStatusBarHeight(statusBarTop);

                Insets ime = compat.getInsets(WindowInsetsCompat.Type.ime());
                boolean imeVisible = compat.isVisible(WindowInsetsCompat.Type.ime()) || ime.bottom > 0;
                boolean isFullScreen = mProperties != null && mProperties.isUsingFullScreen();

                if (isFullScreen) {
                    int imeBottom;
                    boolean effectiveImeVisible;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        imeBottom = ime.bottom;
                        effectiveImeVisible = imeVisible;
                    } else {
                        @SuppressWarnings("deprecation")
                        int sysBottom = compat.getSystemWindowInsetBottom();
                        @SuppressWarnings("deprecation")
                        int stableBottom = compat.getStableInsetBottom();
                        imeBottom = FullscreenInsetsPolicy.computeLegacyImeBottom(sysBottom, stableBottom, mNavBarHeight);
                        effectiveImeVisible = imeBottom > 0;
                    }

                    Rect pad = TermuxActivityRootView.computeFullscreenPadding(imeBottom);
                    mLastFullscreenPadding.set(pad);
                    if (v.getPaddingLeft() != pad.left
                        || v.getPaddingTop() != pad.top
                        || v.getPaddingRight() != pad.right
                        || v.getPaddingBottom() != pad.bottom) {
                        v.setPadding(pad.left, pad.top, pad.right, pad.bottom);
                    }
                    // Clear stale OEM content padding and legacy bar backgrounds BEFORE setImeInsets
                    // so physical-overflow reconciliation sees zeroed parent padding immediately.
                    clearStaleContentPadding(mTermuxActivityRootView);
                    if (getWindow() != null) {
                        clearLegacySystemBarBackgroundViews(getWindow().getDecorView());
                    }
                    // Apply root padding BEFORE setImeInsets so physical-overflow reconciliation sees
                    // the updated bottom padding rather than stale IME padding.
                    mTermuxActivityRootView.setImeInsets(effectiveImeVisible, imeBottom);

                    final boolean statusBarVisible;
                    final boolean navBarVisibleWhenImeHidden;
                    final boolean systemBarsVisible;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        statusBarVisible = compat.isVisible(WindowInsetsCompat.Type.statusBars())
                            || compat.getInsets(WindowInsetsCompat.Type.statusBars()).top > 0;
                        navBarVisibleWhenImeHidden = !effectiveImeVisible
                            && (compat.isVisible(WindowInsetsCompat.Type.navigationBars())
                                || compat.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom > 0);
                        systemBarsVisible = statusBarVisible || navBarVisibleWhenImeHidden;
                    } else {
                        @SuppressWarnings("deprecation")
                        int insetTop = compat.getSystemWindowInsetTop();
                        @SuppressWarnings("deprecation")
                        int insetBottom = compat.getSystemWindowInsetBottom();
                        statusBarVisible = insetTop > 0;
                        navBarVisibleWhenImeHidden = !effectiveImeVisible && insetBottom > 0;
                        systemBarsVisible = statusBarVisible || navBarVisibleWhenImeHidden;
                    }

                    boolean prevImeVisible = mLastImeVisibleInFullscreen;
                    mLastImeVisibleInFullscreen = effectiveImeVisible;
                    boolean imeAnimating = mTermuxActivityRootView.isImeAnimationInProgress();
                    boolean imeActive = effectiveImeVisible || imeAnimating;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                        || FullscreenInsetsPolicy.shouldKeepStatusBarVisibleForIme(Build.VERSION.SDK_INT, imeActive)) {
                        mStatusBarKeptVisibleForImeInFullscreen = true;
                    } else if (!imeActive) {
                        mStatusBarKeptVisibleForImeInFullscreen = false;
                    }
                    FullscreenInsetsPolicy.SystemBarStrategy strategy = FullscreenInsetsPolicy.resolveSystemBarStrategy(
                        Build.VERSION.SDK_INT,
                        true,
                        imeActive,
                        mStatusBarKeptVisibleForImeInFullscreen
                    );
                    if (strategy == FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT) {
                        boolean strategyAlreadyApplied =
                            mLastAppliedSystemBarStrategy == FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT;
                        long nowUptimeMs = SystemClock.uptimeMillis();
                        if (FullscreenInsetsPolicy.shouldReapplyKeepStatusBarStrategy(
                            strategyAlreadyApplied,
                            imeAnimating,
                            navBarVisibleWhenImeHidden,
                            nowUptimeMs,
                            mLastFullscreenRehideUptimeMs,
                            MIN_FULLSCREEN_INSET_REHIDE_INTERVAL_MS
                        )) {
                            hideSystemBarsForFullscreen();
                            mLastSystemBarsVisibleInFullscreen = false;
                        } else if (!imeAnimating && navBarVisibleWhenImeHidden) {
                            // Suppressed by cooldown while nav bar is visible with IME hidden:
                            // schedule a deferred re-hide once cooldown elapses, or latch visible
                            // so onResume()/onWindowFocusChanged(true) retry.
                            if (!scheduleFullscreenRehideAfterCooldown(nowUptimeMs)) {
                                mLastSystemBarsVisibleInFullscreen = true;
                            } else {
                                mLastSystemBarsVisibleInFullscreen = false;
                            }
                        } else {
                            mLastSystemBarsVisibleInFullscreen = false;
                        }
                    } else {
                        boolean imeJustHidden = prevImeVisible && !effectiveImeVisible;
                        boolean imeJustShownWithStatusBar = !prevImeVisible && effectiveImeVisible && statusBarVisible;
                        boolean strategyTransitionedFromKeepStatusBar =
                            mLastAppliedSystemBarStrategy == FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT;
                        boolean systemBarsJustBecameVisible = systemBarsVisible && !mLastSystemBarsVisibleInFullscreen;
                        long nowUptimeMs = SystemClock.uptimeMillis();
                        FullscreenInsetsPolicy.RehideAction rehideAction = FullscreenInsetsPolicy.resolveRehideAction(
                            strategy,
                            imeJustHidden || strategyTransitionedFromKeepStatusBar,
                            imeJustShownWithStatusBar,
                            systemBarsJustBecameVisible,
                            nowUptimeMs,
                            mLastFullscreenRehideUptimeMs,
                            MIN_FULLSCREEN_INSET_REHIDE_INTERVAL_MS
                        );
                        if (rehideAction == FullscreenInsetsPolicy.RehideAction.IMMEDIATE_WITH_FOLLOWUP) {
                            reapplyFullscreenSystemBarsIfNeeded(true);
                            mLastSystemBarsVisibleInFullscreen = systemBarsVisible;
                        } else if (rehideAction == FullscreenInsetsPolicy.RehideAction.IMMEDIATE) {
                            reapplyFullscreenSystemBarsIfNeeded(false);
                            mLastSystemBarsVisibleInFullscreen = systemBarsVisible;
                        } else if (systemBarsJustBecameVisible) {
                            // Suppressed by cooldown: avoid latching mLastSystemBarsVisibleInFullscreen = true
                            // while focused so subsequent dispatches are not deadlocked, and schedule a
                            // deferred re-hide once the cooldown elapses.
                            if (!scheduleFullscreenRehideAfterCooldown(nowUptimeMs)) {
                                // Could not schedule a deferred re-hide (e.g. not visible/focused yet
                                // during cold launch before onStart(), or no anchor view). Remember bars
                                // were observed visible so onResume()/onWindowFocusChanged(true) retry.
                                mLastSystemBarsVisibleInFullscreen = true;
                            }
                        } else {
                            mLastSystemBarsVisibleInFullscreen = systemBarsVisible;
                        }
                    }
                    mAppliedFullscreenPadding = true;
                    android.view.WindowInsets consumed = WindowInsetsCompat.CONSUMED.toWindowInsets();
                    if (consumed != null) {
                        return consumed;
                    }
                    @SuppressWarnings("deprecation")
                    android.view.WindowInsets fallback = insets.consumeSystemWindowInsets().consumeStableInsets();
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        @SuppressWarnings("deprecation")
                        android.view.WindowInsets cutoutConsumed = fallback.consumeDisplayCutout();
                        fallback = cutoutConsumed;
                    }
                    return fallback;
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        mTermuxActivityRootView.setImeInsets(imeVisible, ime.bottom);
                    }
                    mLastImeVisibleInFullscreen = false;
                    mStatusBarKeptVisibleForImeInFullscreen = false;
                    mLastAppliedSystemBarStrategy = null;
                    mFullscreenDecorFitsApplied = false;
                    mLastAppliedLightStatusBars = null;
                    mLastSystemBarsVisibleInFullscreen = false;
                    cancelPendingFullscreenRehideRunnables();
                    mLastFullscreenPadding.setEmpty();
                    if (mAppliedFullscreenPadding) {
                        mAppliedFullscreenPadding = false;
                        if (v.getPaddingLeft() != 0
                            || v.getPaddingTop() != 0
                            || v.getPaddingRight() != 0
                            || v.getPaddingBottom() != 0) {
                            v.setPadding(0, 0, 0, 0);
                        }
                    }
                    return v.onApplyWindowInsets(insets);
                }
            });
        }
        mTermuxActivityBottomSpaceView = findViewById(R.id.activity_termux_bottom_space_view);

        applyFullscreenMode(mProperties != null && mProperties.isUsingFullScreen());

        setTermuxTerminalViewAndClients();

        androidx.compose.ui.platform.ComposeView overlayComposeView = findViewById(R.id.terminal_overlay_compose_view);
        if (overlayComposeView != null && mTerminalUiOverlayBridge != null) {
            mTerminalUiOverlayBridge.attach(overlayComposeView);
        }

        setTerminalToolbarView(savedInstanceState);

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        try {
            // Start the {@link TermuxService} and make it run regardless of who is bound to it
            Intent serviceIntent = new Intent(this, TermuxService.class);
            startService(serviceIntent);

            // Attempt to bind to the service, this will call the {@link #onServiceConnected(ComponentName, IBinder)}
            // callback if it succeeds.
            if (!bindService(serviceIntent, this, 0))
                throw new RuntimeException("bindService() failed");
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG,"TermuxActivity failed to start TermuxService", e);
            Logger.showToast(this,
                getString(e.getMessage() != null && e.getMessage().contains("app is in background") ?
                    R.string.error_termux_service_start_failed_bg : R.string.error_termux_service_start_failed_general),
                true);
            mIsInvalidState = true;
            return;
        }

        // Send the {@link TermuxConstants#BROADCAST_TERMUX_OPENED} broadcast to notify apps that Termux
        // app has been opened.
        TermuxUtils.sendTermuxOpenedBroadcast(this);
    }

    @Override
    public void onStart() {
        super.onStart();

        Logger.logDebug(LOG_TAG, "onStart");

        if (mIsInvalidState) return;

        mIsVisible = true;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStart();

        syncPendingStylingChanges();
        syncToolbarWithTerminalColors();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStart();

        if (mSplitContainer != null)
            mSplitContainer.resumeAllMediaPanes();

        registerTermuxActivityBroadcastReceiver();
    }

    @Override
    public void onResume() {
        super.onResume();

        Logger.logVerbose(LOG_TAG, "onResume");

        if (mIsInvalidState) return;

        if (!mIsOnResumeAfterOnCreate) {
            syncPendingStylingChanges();
        }
        if (mProperties != null && mProperties.isUsingFullScreen()) {
            boolean alreadyAppliedOnCreate = mIsOnResumeAfterOnCreate
                && mFullscreenDecorFitsApplied
                && mLastAppliedSystemBarStrategy != null
                && !mLastSystemBarsVisibleInFullscreen;
            if (!alreadyAppliedOnCreate) {
                mLastAppliedSystemBarStrategy = null;
                mFullscreenDecorFitsApplied = false;
                mLastAppliedLightStatusBars = null;
                hideSystemBarsForFullscreen();
            } else {
                clearStaleContentPadding(mTermuxActivityRootView);
                if (getWindow() != null) {
                    clearLegacySystemBarBackgroundViews(getWindow().getDecorView());
                }
            }
        }

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onResume();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onResume();

        // Check if a crash happened on last run of the app or if a plugin crashed once per process
        if (sCrashLogCheckedForProcess.compareAndSet(false, true)) {
            TermuxCrashUtils.notifyAppCrashFromCrashLogFile(this, LOG_TAG);
        }

        mIsOnResumeAfterOnCreate = false;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mIsInvalidState) return;
        float density = getResources().getDisplayMetrics().density;
        mTerminalToolbarDefaultHeight = 37.5f * density;
        setTerminalToolbarHeight();
        if (mExtraKeysView != null && mTermuxTerminalExtraKeys != null) {
            if (mLastConfigDensity <= 0f || Math.abs(density - mLastConfigDensity) > 0.001f) {
                mLastConfigDensity = density;
                mExtraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(), mTerminalToolbarDefaultHeight);
            } else {
                mExtraKeysView.requestLayout();
            }
        }
        if (newConfig.orientation != mLastBackgroundOrientation) {
            mLastBackgroundOrientation = newConfig.orientation;
            reloadTerminalBackground(false, newConfig);
        }
        if (mProperties != null && mProperties.isUsingFullScreen()) {
            mStatusBarKeptVisibleForImeInFullscreen = false;
            mLastAppliedSystemBarStrategy = null;
            mFullscreenDecorFitsApplied = false;
            mLastAppliedLightStatusBars = null;
            mLastSystemBarsVisibleInFullscreen = false;
            cancelPendingFullscreenRehideRunnables();
            hideSystemBarsForFullscreen();
            if (mTermuxActivityRootView != null) {
                ViewCompat.requestApplyInsets(mTermuxActivityRootView);
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();

        Logger.logDebug(LOG_TAG, "onStop");

        if (mIsInvalidState) return;

        mIsVisible = false;
        mStatusBarKeptVisibleForImeInFullscreen = false;
        mLastAppliedSystemBarStrategy = null;
        mFullscreenDecorFitsApplied = false;
        mLastAppliedLightStatusBars = null;
        cancelPendingFullscreenRehideRunnables();

        SplitPaneState stateToPersist = resolveSplitStateForPersistence();
        if (!stateToPersist.getPaneSessionHandles().isEmpty()) {
            if (mTermuxService != null) {
                mTermuxService.setSavedPreZoomSplitPaneState(mPreZoomSplitState);
                mTermuxService.setSavedSplitPaneState(stateToPersist, true);
            } else if (mPreferences != null) {
                SplitPaneState prefState = (!stateToPersist.isSplitMode() && mPreZoomSplitState != null && mPreZoomSplitState.isSplitMode())
                    ? mPreZoomSplitState : stateToPersist;
                mPreferences.setSplitPaneState(prefState.isSplitMode() ? SplitPaneLayoutEngine.serializeState(prefState) : null, true);
            }
        }

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStop();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStop();

        if (mSplitContainer != null)
            mSplitContainer.pauseAllMediaPanes();

        removeTermuxActivityRootViewGlobalLayoutListener();
        cancelPendingFullscreenRehideRunnables();

        unregisterTermuxActivityBroadcastReceiver();
        DrawerLayout drawer = getDrawer();
        if (drawer != null) {
            drawer.closeDrawers();
        }
        if (mSessionDrawerBridge != null) {
            mSessionDrawerBridge.setDrawerOpen(false);
        }
        if (mTerminalUiOverlayBridge != null) {
            mTerminalUiOverlayBridge.dismissTransientPopups();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (mIsInvalidState) return;
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            for (TerminalView view : getAllPooledTerminalViews()) {
                view.trimMemoryOnBackground(true);
            }
            if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                    && mTermuxTerminalSessionActivityClient != null) {
                mTermuxTerminalSessionActivityClient.releaseBellSoundPool();
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        Logger.logDebug(LOG_TAG, "onDestroy");

        if (mSessionDrawerBridge != null) {
            mSessionDrawerBridge.detach();
        }
        if (mTerminalUiOverlayBridge != null) {
            mTerminalUiOverlayBridge.detach();
        }
        if (mToolbarHeightAnimator != null) {
            mToolbarHeightAnimator.cancel();
            mToolbarHeightAnimator = null;
        }

        removeTermuxActivityRootViewGlobalLayoutListener();
        cancelPendingFullscreenRehideRunnables();
        if (mTermuxActivityRootView != null) {
            mTermuxActivityRootView.setActivity(null);
        }
        if (mSplitContainer != null) {
            mSplitContainer.releaseAllMediaPanes();
            mSplitContainer.setListener(null);
        }
        mBackgroundLoadGeneration.incrementAndGet();
        if (mTerminalBackgroundView != null) {
            mTerminalBackgroundView.setOnAspectOrientationChangedListener(null);
            mTerminalBackgroundView.clearBitmap();
        }

        if (mIsInvalidState) return;

        unregisterTermuxActivityBroadcastReceiver();

        if (mTermuxService != null) {
            // Only detach if this activity's client is still the active one registered with the service.
            mTermuxService.unsetTermuxTerminalSessionClient(mTermuxTerminalSessionActivityClient);
            mTermuxService = null;
        }

        try {
            unbindService(this);
        } catch (Exception e) {
            // ignore.
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle savedInstanceState) {
        Logger.logVerbose(LOG_TAG, "onSaveInstanceState");

        super.onSaveInstanceState(savedInstanceState);
        saveTerminalToolbarTextInput(savedInstanceState);
        savedInstanceState.putBoolean(ARG_ACTIVITY_RECREATED, true);
        SplitPaneState stateToSave = resolveSplitStateForPersistence();
        savedInstanceState.putString(ARG_SPLIT_PRESET, stateToSave.getPreset().getId());
        savedInstanceState.putStringArrayList(ARG_SPLIT_HANDLES, new ArrayList<>(stateToSave.getPaneSessionHandles()));
        savedInstanceState.putInt(ARG_SPLIT_ACTIVE_SLOT, stateToSave.getActiveSlotIndex());
        savedInstanceState.putFloat(ARG_SPLIT_PRIMARY_RATIO, stateToSave.getPrimaryRatio());
        savedInstanceState.putFloat(ARG_SPLIT_SECONDARY_RATIO, stateToSave.getSecondaryRatio());
        SplitPaneState preZoomToSave = mPreZoomSplitState != null ? mPreZoomSplitState : mPendingPreZoomSplitState;
        String serializedPreZoom = (preZoomToSave != null && preZoomToSave.isSplitMode())
            ? SplitPaneLayoutEngine.serializeState(preZoomToSave)
            : null;
        if (serializedPreZoom != null) {
            savedInstanceState.putString(ARG_PRE_ZOOM_SPLIT_STATE, serializedPreZoom);
        }
    }





    /**
     * Part of the {@link ServiceConnection} interface. The service is bound with
     * {@link #bindService(Intent, ServiceConnection, int)} in {@link #onCreate(Bundle)} which will cause a call to this
     * callback method.
     */
    @Override
    public void onServiceConnected(ComponentName componentName, IBinder service) {
        Logger.logDebug(LOG_TAG, "onServiceConnected");

        if (mIsInvalidState || isFinishing() || isDestroyed()) {
            finishActivityIfNotFinishing();
            return;
        }

        if (!(service instanceof TermuxService.LocalBinder)) {
            Logger.logError(LOG_TAG, "Invalid service binder received in onServiceConnected");
            finishActivityIfNotFinishing();
            return;
        }
        mTermuxService = ((TermuxService.LocalBinder) service).service;
        if (mTermuxService == null) {
            finishActivityIfNotFinishing();
            return;
        }

        setTermuxSessionsListView();

        final Intent intent = getIntent();
        setIntent(null);

        if (mTermuxService.isTermuxSessionsEmpty()) {
            if (mIsVisible) {
                TermuxInstaller.setupBootstrapIfNeeded(TermuxActivity.this, () -> {
                    if (mTermuxService == null || mTermuxTerminalSessionActivityClient == null || isFinishing() || isDestroyed()) return; // Activity might have been destroyed.
                    try {
                        syncPendingStylingChanges();
                        mTermuxService.ensurePaneIpcFilesInstalled();
                        boolean launchFailsafe = false;
                        if (intent != null && intent.getExtras() != null) {
                            launchFailsafe = intent.getExtras().getBoolean(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                        }
                        mTermuxTerminalSessionActivityClient.addNewSession(launchFailsafe, null);
                    } catch (WindowManager.BadTokenException e) {
                        // Activity finished - ignore.
                    }
                });
            } else {
                // The service connected while not in foreground - just bail out.
                finishActivityIfNotFinishing();
                return;
            }
        } else if (mTermuxTerminalSessionActivityClient != null) {
            // If termux was started from launcher "New session" shortcut and activity is recreated,
            // then the original intent will be re-delivered, resulting in a new session being re-added
            // each time.
            if (!mIsActivityRecreated && intent != null && Intent.ACTION_RUN.equals(intent.getAction())) {
                // Android 7.1 app shortcut from res/xml/shortcuts.xml.
                restoreSavedSplitStateIfValid();
                boolean isFailSafe = intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                mTermuxTerminalSessionActivityClient.addNewSession(isFailSafe, null);
            } else if (!restoreSavedSplitStateIfValid()) {
                mTermuxTerminalSessionActivityClient.setCurrentSession(mTermuxTerminalSessionActivityClient.getCurrentStoredSessionOrLast());
            }
        }

        // Update the {@link TerminalSession} and {@link TerminalEmulator} clients.
        mTermuxService.setTermuxTerminalSessionClient(mTermuxTerminalSessionActivityClient);
        handleNotificationFocusIntent(intent);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotificationFocusIntent(intent);
    }

    private void handleNotificationFocusIntent(Intent intent) {
        if (intent == null || mTermuxService == null || mTermuxTerminalSessionActivityClient == null) return;
        String handle = intent.getStringExtra(TermuxTerminalSessionActivityClient.EXTRA_NOTIFICATION_SESSION_HANDLE);
        if (handle == null || handle.isEmpty()) return;
        intent.removeExtra(TermuxTerminalSessionActivityClient.EXTRA_NOTIFICATION_SESSION_HANDLE);
        TerminalSession target = mTermuxService.getTerminalSessionForHandle(handle);
        if (target == null) return;
        int splitSlot = mSplitState.getPaneSessionHandles().indexOf(handle);
        if (isSplitModeActive() && splitSlot >= 0) {
            focusSplitPane(splitSlot);
        } else {
            mTermuxTerminalSessionActivityClient.setCurrentSession(target);
        }
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        Logger.logDebug(LOG_TAG, "onServiceDisconnected");

        mTermuxService = null;
        // Respect being stopped from the {@link TermuxService} notification action.
        finishActivityIfNotFinishing();
    }






    private void reloadProperties() {
        mProperties.loadTermuxPropertiesFromDisk();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadProperties();
    }



    private void setActivityTheme() {
        // Update NightMode.APP_NIGHT_MODE
        TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());

        // Set activity night mode. If NightMode.SYSTEM is set, then android will automatically
        // trigger recreation of activity when uiMode/dark mode configuration is changed so that
        // day or night theme takes affect.
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
    }

    private void setMargins() {
        View targetView = findViewById(R.id.terminal_split_container);
        if (targetView == null) {
            targetView = findViewById(R.id.terminal_view);
        }
        int marginHorizontal = mProperties.getTerminalMarginHorizontal();
        int marginVertical = mProperties.getTerminalMarginVertical();
        if (targetView != null) {
            ViewUtils.setLayoutMarginsInDp(targetView, marginHorizontal, marginVertical, marginHorizontal, marginVertical);
        }
    }

    private boolean mIsDrawerLayoutSetup = false;

    private void setupDrawerLayout() {
        DrawerLayout drawer = getDrawer();
        if (drawer == null) return;

        if (!mIsDrawerLayoutSetup) {
            mIsDrawerLayoutSetup = true;
            setDrawerEdgeSize(drawer, 48);

            drawer.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                updateDrawerGestureExclusion(drawer);
            });

            drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
                @Override
                public void onDrawerSlide(View drawerView, float slideOffset) {
                    if (mSessionDrawerBridge != null) {
                        mSessionDrawerBridge.setDrawerOpen(slideOffset > 0f);
                    }
                }

                @Override
                public void onDrawerClosed(View drawerView) {
                    updateDrawerGestureExclusion(drawer);
                    if (mSessionDrawerBridge != null) {
                        mSessionDrawerBridge.setDrawerOpen(false);
                    }
                }

                @Override
                public void onDrawerOpened(View drawerView) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        mLastExclusionRect = null;
                        ViewCompat.setSystemGestureExclusionRects(drawer, Collections.emptyList());
                    }
                    if (mSessionDrawerBridge != null) {
                        mSessionDrawerBridge.setDrawerOpen(true);
                    }
                }

                @Override
                public void onDrawerStateChanged(int newState) {
                    if (newState == DrawerLayout.STATE_IDLE) {
                        boolean open = drawer.isDrawerOpen(GravityCompat.START);
                        if (mSessionDrawerBridge != null) {
                            mSessionDrawerBridge.setDrawerOpen(open);
                        }
                        if (!open) {
                            updateDrawerGestureExclusion(drawer);
                        }
                    }
                }
            });
        }

        updateDrawerGestureExclusion(drawer);
        setDrawerEdgeSize(drawer, 48);
    }

    private Rect mLastExclusionRect = null;

    private void updateDrawerGestureExclusion(DrawerLayout drawer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || drawer == null) return;

        // If drawer is already open, do not exclude system back gestures so back gesture can close it
        if (drawer.isDrawerOpen(GravityCompat.START)) {
            if (mLastExclusionRect != null) {
                mLastExclusionRect = null;
                ViewCompat.setSystemGestureExclusionRects(drawer, Collections.emptyList());
            }
            return;
        }

        int height = drawer.getHeight();
        if (height <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        // Android caps system gesture exclusion at 200dp per edge
        int exclusionHeight = Math.min(height, (int) (200 * density));
        // Center the 200dp exclusion zone vertically where user's thumb rests
        int top = (height - exclusionHeight) / 2;
        int bottom = top + exclusionHeight;

        int width = (int) (48 * density);
        WindowInsetsCompat rootInsets = ViewCompat.getRootWindowInsets(drawer);
        if (rootInsets != null) {
            Insets gestureInsets = rootInsets.getSystemGestureInsets();
            if (gestureInsets.left > width) {
                width = gestureInsets.left;
            }
        }

        Rect leftEdgeRect = new Rect(0, top, width, bottom);
        if (mLastExclusionRect == null || !mLastExclusionRect.equals(leftEdgeRect)) {
            mLastExclusionRect = leftEdgeRect;
            ViewCompat.setSystemGestureExclusionRects(drawer, Collections.singletonList(leftEdgeRect));
        }
    }

    private Field mLeftDraggerField = null;
    private boolean mLeftDraggerFieldResolved = false;

    private void setDrawerEdgeSize(DrawerLayout drawerLayout, int edgeSizeDp) {
        try {
            if (!mLeftDraggerFieldResolved) {
                mLeftDraggerFieldResolved = true;
                mLeftDraggerField = DrawerLayout.class.getDeclaredField("mLeftDragger");
                mLeftDraggerField.setAccessible(true);
            }
            if (mLeftDraggerField != null) {
                ViewDragHelper leftDragger = (ViewDragHelper) mLeftDraggerField.get(drawerLayout);
                if (leftDragger != null) {
                    int newEdgeSize = (int) (edgeSizeDp * getResources().getDisplayMetrics().density + 0.5f);
                    if (newEdgeSize > leftDragger.getEdgeSize()) {
                        leftDragger.setEdgeSize(newEdgeSize);
                    }
                }
            }
        } catch (Throwable t) {
            Logger.logWarn(LOG_TAG, "Failed to set drawer edge size: " + t.getMessage());
        }
    }



    public void addTermuxActivityRootViewGlobalLayoutListener() {
        TermuxActivityRootView rootView = getTermuxActivityRootView();
        if (rootView != null && !mIsRootViewGlobalLayoutListenerRegistered) {
            rootView.getViewTreeObserver().removeOnGlobalLayoutListener(rootView);
            rootView.getViewTreeObserver().addOnGlobalLayoutListener(rootView);
            mIsRootViewGlobalLayoutListenerRegistered = true;
        }
    }

    public void removeTermuxActivityRootViewGlobalLayoutListener() {
        TermuxActivityRootView rootView = getTermuxActivityRootView();
        if (rootView != null) {
            rootView.getViewTreeObserver().removeOnGlobalLayoutListener(rootView);
            rootView.resetTransientImeAnimationState();
        }
        mIsRootViewGlobalLayoutListenerRegistered = false;
    }



    private void setTermuxTerminalViewAndClients() {
        // Set termux terminal view and session clients
        mTermuxTerminalSessionActivityClient = new TermuxTerminalSessionActivityClient(this);
        mTermuxTerminalViewClient = new TermuxTerminalViewClient(this, mTermuxTerminalSessionActivityClient);

        // Set termux terminal view and split container
        mTerminalBackgroundView = findViewById(R.id.terminal_background_view);
        mLastBackgroundOrientation = getResources().getConfiguration().orientation;
        if (mTerminalBackgroundView != null) {
            mTerminalBackgroundView.setOnAspectOrientationChangedListener(isLandscape -> {
                Configuration cfg = getResources().getConfiguration();
                if (cfg == null || cfg.orientation == Configuration.ORIENTATION_UNDEFINED) {
                    reloadTerminalBackground(false, null);
                }
            });
        }
        mSplitContainer = findViewById(R.id.terminal_split_container);
        if (mSplitContainer != null) {
            mSplitContainer.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (mHasActiveBackgroundImage && (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom)) {
                    updateTerminalBackgroundMarginScrim();
                }
            });
            mSplitContainer.setListener(new TerminalSplitContainerView.Listener() {
                @Override
                public void onConfigureNewTerminalView(@NonNull TerminalView view) {
                    configureTerminalView(view);
                }

                @Override
                public void onPaneActivated(int slotIndex, @NonNull TerminalView view) {
                    focusSplitPane(slotIndex);
                }

                @Override
                public void onPaneCloseRequested(int slotIndex) {
                    requestCloseSplitPane(slotIndex);
                }

                @Override
                public void onPaneMaximizeRequested(int slotIndex) {
                    togglePaneZoom(slotIndex);
                }

                @Override
                public void onPaneSwapRequested(int fromSlot, int toSlot) {
                    swapSplitPanes(fromSlot, toSlot);
                }
            });
            mSplitContainer.setOnDividerRatiosChangedListener((primaryRatio, secondaryRatio) -> {
                if (mSplitState.isSplitMode()) {
                    updateSplitState(new SplitPaneState(
                        mSplitState.getPreset(),
                        mSplitState.getPaneSessionHandles(),
                        mSplitState.getActiveSlotIndex(),
                        primaryRatio,
                        secondaryRatio
                    ));
                }
            });
            syncSplitPanePreferences();
            mTerminalView = mSplitContainer.getActiveTerminalView();
        } else {
            mTerminalView = findViewById(R.id.terminal_view);
        }
        if (mTerminalView != null) {
            mTerminalView.setTerminalViewClient(mTermuxTerminalViewClient);
            mTerminalView.setInputMirror(mBroadcastInputMirror);
            mConfiguredTerminalViews.add(mTerminalView);
        }

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onCreate();

        if (mTermuxTerminalSessionActivityClient != null) {
            mTermuxTerminalSessionActivityClient.onCreate();
            mAppliedColorGeneration = TermuxStylingManager.getColorGeneration();
            mAppliedFontGeneration = TermuxStylingManager.getFontGeneration();
            mAppliedExtraKeysGeneration = TermuxStylingManager.getExtraKeysGeneration();
            mAppliedPropertiesGeneration = TermuxStylingManager.getPropertiesGeneration();
            mAppliedBackgroundGeneration = TermuxStylingManager.getBackgroundGeneration();
            mAppliedBackgroundImageGeneration = TermuxStylingManager.getBackgroundImageGeneration();
        }
        reloadTerminalBackground(true);
    }

    private void setTermuxSessionsListView() {
        androidx.compose.ui.platform.ComposeView composeView = findViewById(R.id.session_drawer_compose_view);
        if (composeView != null && mSessionDrawerBridge != null) {
            mSessionDrawerBridge.attach(composeView);
        }
    }



    private void setTerminalToolbarView(Bundle savedInstanceState) {
        mTermuxTerminalExtraKeys = new TermuxTerminalExtraKeys(this, mTerminalView,
            mTermuxTerminalViewClient, mTermuxTerminalSessionActivityClient);

        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager != null && mPreferences != null && mPreferences.shouldShowTerminalToolbar()) {
            terminalToolbarViewPager.setVisibility(View.VISIBLE);
        }

        float density = getResources().getDisplayMetrics().density;
        mTerminalToolbarDefaultHeight = 37.5f * density;
        mLastConfigDensity = density;

        setTerminalToolbarHeight();

        if (terminalToolbarViewPager != null) {
            String savedTextInput = null;
            if (savedInstanceState != null)
                savedTextInput = savedInstanceState.getString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT);

            terminalToolbarViewPager.setAdapter(new TerminalToolbarViewPager.PageAdapter(this, savedTextInput));
            terminalToolbarViewPager.addOnPageChangeListener(new TerminalToolbarViewPager.OnPageChangeListener(this, terminalToolbarViewPager));
        }
        syncToolbarWithTerminalColors();
    }

    /**
     * Synchronizes root background, 1dp bottom space guard, Extra Keys, and Smart Composer
     * colors with the active terminal background/foreground palette so zero gaps appear.
     */
    public void syncToolbarWithTerminalColors() {
        TerminalSession session = getCurrentSession();
        int[] paletteSrc = (session != null && session.getEmulator() != null)
            ? session.getEmulator().mColors.mCurrentColors
            : TerminalColors.COLOR_SCHEME.mDefaultColors;
        if (paletteSrc == null || paletteSrc.length <= TextStyle.COLOR_INDEX_CURSOR) return;

        int bg = 0xFF000000 | paletteSrc[TextStyle.COLOR_INDEX_BACKGROUND];
        int fg = 0xFF000000 | paletteSrc[TextStyle.COLOR_INDEX_FOREGROUND];
        int cursor = 0xFF000000 | paletteSrc[TextStyle.COLOR_INDEX_CURSOR];
        mLastTerminalBackgroundColor = bg;

        if (getWindow() != null && getWindow().getDecorView() != null) {
            getWindow().getDecorView().setBackgroundColor(bg);
            if (mProperties != null && mProperties.isUsingFullScreen()) {
                boolean lightStatusBars = ColorUtils.calculateLuminance(bg) > 0.5d;
                if (mLastAppliedLightStatusBars == null || mLastAppliedLightStatusBars != lightStatusBars) {
                    WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                        .setAppearanceLightStatusBars(lightStatusBars);
                    mLastAppliedLightStatusBars = lightStatusBars;
                }
            }
        }
        if (mTermuxActivityRootView != null) {
            mTermuxActivityRootView.setBackgroundColor(bg);
        }
        if (mTermuxActivityBottomSpaceView != null) {
            mTermuxActivityBottomSpaceView.setBackgroundColor(bg);
        }
        ViewPager vp = getTerminalToolbarViewPager();
        int toolbarBg = (mHasActiveBackgroundImage && mActiveBackgroundAlpha < 255)
            ? ColorUtils.setAlphaComponent(bg, mActiveBackgroundAlpha)
            : bg;
        if (vp != null) {
            vp.setBackgroundColor(toolbarBg);
            View extraKeysRoot = vp.findViewById(R.id.terminal_toolbar_extra_keys_root);
            if (extraKeysRoot != null) {
                extraKeysRoot.setBackgroundColor(
                    (mHasActiveBackgroundImage && mActiveBackgroundAlpha < 255) ? Color.TRANSPARENT : bg
                );
            }
        }
        if (mExtraKeysView != null) {
            mExtraKeysView.applyTerminalPalette(toolbarBg, fg, cursor);
        }
        if (mSplitContainer != null) {
            mSplitContainer.updatePalette(bg, fg, cursor);
        }
        updateTerminalBackgroundMarginScrim(bg);
        TerminalToolbarViewPager.applyComposerThemeColors(this);
    }

    @androidx.annotation.VisibleForTesting
    public static boolean resolveIsLandscapeOrientation(int configOrientation, int fallbackWidth, int fallbackHeight) {
        if (configOrientation == Configuration.ORIENTATION_LANDSCAPE) return true;
        if (configOrientation == Configuration.ORIENTATION_PORTRAIT) return false;
        return fallbackWidth > 0 && fallbackHeight > 0 && fallbackWidth > fallbackHeight;
    }

    private boolean resolveIsLandscapeForBackground(@Nullable Configuration config) {
        Configuration cfg = config != null ? config : getResources().getConfiguration();
        int orientation = cfg != null ? cfg.orientation : Configuration.ORIENTATION_UNDEFINED;
        int fallbackW = 0;
        int fallbackH = 0;
        if (orientation == Configuration.ORIENTATION_UNDEFINED) {
            View decor = getWindow() != null ? getWindow().getDecorView() : null;
            if (decor != null && decor.getWidth() > 0 && decor.getHeight() > 0) {
                fallbackW = decor.getWidth();
                fallbackH = decor.getHeight();
            } else if (mTerminalBackgroundView != null) {
                fallbackW = mTerminalBackgroundView.getWidth();
                fallbackH = mTerminalBackgroundView.getHeight();
            }
        }
        return resolveIsLandscapeOrientation(orientation, fallbackW, fallbackH);
    }

    private void applyEffectiveBackgroundAlpha(int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        mActiveBackgroundAlpha = clamped;
        if (mSplitContainer != null) {
            mSplitContainer.setBackgroundAlpha(clamped);
        }
        for (TerminalView view : getAllPooledTerminalViews()) {
            view.setBackgroundAlpha(clamped);
        }
    }

    private void updateTerminalBackgroundMarginScrim() {
        TerminalSession session = getCurrentSession();
        int[] paletteSrc = (session != null && session.getEmulator() != null)
            ? session.getEmulator().mColors.mCurrentColors
            : TerminalColors.COLOR_SCHEME.mDefaultColors;
        if (paletteSrc == null || paletteSrc.length <= TextStyle.COLOR_INDEX_BACKGROUND) return;
        updateTerminalBackgroundMarginScrim(0xFF000000 | paletteSrc[TextStyle.COLOR_INDEX_BACKGROUND]);
    }

    private void updateTerminalBackgroundMarginScrim(int opaqueBgColor) {
        if (mTerminalBackgroundView == null) return;
        if (!mHasActiveBackgroundImage || mSplitContainer == null || mActiveBackgroundAlpha <= 0) {
            mTerminalBackgroundView.setOuterMarginScrim(Color.TRANSPARENT, 0, 0, 0, 0, 0);
            return;
        }
        int scrimColor = ColorUtils.setAlphaComponent(opaqueBgColor, mActiveBackgroundAlpha);
        DrawerLayout drawer = getDrawer();
        int areaBottom = drawer != null && drawer.getBottom() > 0 ? drawer.getBottom() : mSplitContainer.getBottom();
        mTerminalBackgroundView.setOuterMarginScrim(
            scrimColor,
            mSplitContainer.getLeft(),
            mSplitContainer.getTop(),
            mSplitContainer.getRight(),
            mSplitContainer.getBottom(),
            areaBottom
        );
    }

    public void reloadTerminalBackground(boolean force) {
        reloadTerminalBackground(force, null);
    }

    private void reloadTerminalBackground(boolean force, @Nullable Configuration config) {
        if (mIsInvalidState || mTerminalBackgroundView == null) return;
        final boolean isLandscape = resolveIsLandscapeForBackground(config);
        final int opacityPercent = mPreferences != null
            ? mPreferences.getTerminalBackgroundOpacityPercent()
            : com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY;
        final File bgFile = TermuxBackgroundRepository.resolveBackgroundFile(TermuxConstants.TERMUX_DATA_HOME_DIR, isLandscape);

        if (bgFile == null) {
            mBackgroundLoadGeneration.incrementAndGet();
            mLoadedBackgroundFilePath = null;
            mLoadedBackgroundFileStamp = 0L;
            mHasActiveBackgroundImage = false;
            mTerminalBackgroundView.clearBitmap();
            applyEffectiveBackgroundAlpha(255);
            syncToolbarWithTerminalColors();
            return;
        }

        final String filePath = bgFile.getAbsolutePath();
        final long fileStamp = bgFile.lastModified() * 31L + bgFile.length();
        if (!force
                && filePath.equals(mLoadedBackgroundFilePath)
                && fileStamp == mLoadedBackgroundFileStamp
                && mTerminalBackgroundView.getBackgroundBitmap() != null) {
            mHasActiveBackgroundImage = true;
            applyEffectiveBackgroundAlpha(TermuxBackgroundRepository.resolveEffectiveAlpha(opacityPercent, true));
            syncToolbarWithTerminalColors();
            return;
        }

        final int reqGen = mBackgroundLoadGeneration.incrementAndGet();
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        final int maxEdgePx = Math.max(1080, Math.min(2560, Math.max(dm.widthPixels, dm.heightPixels)));

        sBackgroundLoadExecutor.execute(() -> {
            Bitmap decoded = TermuxBackgroundRepository.decodeFileBounded(bgFile, maxEdgePx);
            runOnUiThread(() -> {
                if (reqGen != mBackgroundLoadGeneration.get() || isFinishing() || isDestroyed() || mTerminalBackgroundView == null) {
                    return;
                }
                int latestOpacity = mPreferences != null
                    ? mPreferences.getTerminalBackgroundOpacityPercent()
                    : opacityPercent;
                mLoadedBackgroundFilePath = decoded != null ? filePath : null;
                mLoadedBackgroundFileStamp = decoded != null ? fileStamp : 0L;
                mHasActiveBackgroundImage = (decoded != null);
                mTerminalBackgroundView.setBackgroundBitmap(decoded);
                applyEffectiveBackgroundAlpha(TermuxBackgroundRepository.resolveEffectiveAlpha(latestOpacity, mHasActiveBackgroundImage));
                syncToolbarWithTerminalColors();
            });
        });
    }

    private int computeExtraKeysToolbarHeightPx() {
        float density = getResources().getDisplayMetrics().density;
        float defaultRowHeight = 37.5f * density;
        float baseHeight = mTerminalToolbarDefaultHeight > 0 ? mTerminalToolbarDefaultHeight : defaultRowHeight;

        int rowCount = (mTermuxTerminalExtraKeys != null && mTermuxTerminalExtraKeys.getExtraKeysInfo() != null)
            ? mTermuxTerminalExtraKeys.getExtraKeysInfo().getMatrix().length
            : 0;

        float scaleFactor = mProperties != null ? mProperties.getTerminalToolbarHeightScaleFactor() : 1.0f;
        int extraKeysHeight = Math.round(baseHeight * rowCount * scaleFactor);
        if (mExtraKeysView != null && extraKeysHeight > 0) {
            mExtraKeysView.setFixedToolbarHeightPx(extraKeysHeight);
        }
        return extraKeysHeight;
    }

    private int computeComposerDesiredHeightPx(@NonNull ViewPager terminalToolbarViewPager, int extraKeysHeight) {
        float density = getResources().getDisplayMetrics().density;
        EditText editText = terminalToolbarViewPager.findViewById(R.id.terminal_toolbar_text_input);
        int lineCount = editText != null ? editText.getLineCount() : 1;
        int lineHeight = editText != null ? editText.getLineHeight() : 0;
        return TerminalToolbarViewPager.computeComposerToolbarHeightPx(
            extraKeysHeight, lineCount, lineHeight, density);
    }

    private void applyToolbarLayoutHeight(int newHeight) {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;
        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        if (layoutParams == null || layoutParams.height == newHeight) return;
        layoutParams.height = newHeight;
        terminalToolbarViewPager.setLayoutParams(layoutParams);
    }

    private void cancelToolbarHeightAnimator() {
        if (mToolbarHeightAnimator != null) {
            mToolbarHeightAnimator.cancel();
            mToolbarHeightAnimator = null;
        }
    }

    public void setTerminalToolbarInterpolatedHeight(float composerFraction) {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;
        cancelToolbarHeightAnimator();
        int extraKeysHeight = computeExtraKeysToolbarHeightPx();
        int composerHeight = computeComposerDesiredHeightPx(terminalToolbarViewPager, extraKeysHeight);
        int targetHeight = TerminalToolbarViewPager.interpolateToolbarHeightPx(
            extraKeysHeight, composerHeight, composerFraction);
        applyToolbarLayoutHeight(targetHeight);
    }

    public void animateTerminalToolbarHeight() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;
        int extraKeysHeight = computeExtraKeysToolbarHeightPx();
        int targetHeight = isTerminalToolbarTextInputViewSelected()
            ? computeComposerDesiredHeightPx(terminalToolbarViewPager, extraKeysHeight)
            : extraKeysHeight;
        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        if (layoutParams == null) return;
        int currentHeight = layoutParams.height > 0 ? layoutParams.height : extraKeysHeight;
        if (currentHeight == targetHeight) return;

        cancelToolbarHeightAnimator();
        mToolbarHeightAnimator = ValueAnimator.ofInt(currentHeight, targetHeight);
        mToolbarHeightAnimator.setDuration(120L);
        mToolbarHeightAnimator.setInterpolator(new DecelerateInterpolator());
        mToolbarHeightAnimator.addUpdateListener(anim -> applyToolbarLayoutHeight((int) anim.getAnimatedValue()));
        mToolbarHeightAnimator.start();
    }

    public void setTerminalToolbarHeight() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;
        cancelToolbarHeightAnimator();
        int extraKeysHeight = computeExtraKeysToolbarHeightPx();
        int newHeight = isTerminalToolbarTextInputViewSelected()
            ? computeComposerDesiredHeightPx(terminalToolbarViewPager, extraKeysHeight)
            : extraKeysHeight;
        applyToolbarLayoutHeight(newHeight);
    }

    public void toggleTerminalToolbar() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null || mPreferences == null) return;

        final boolean showNow = mPreferences.toogleShowTerminalToolbar();
        Logger.showToast(this, (showNow ? getString(R.string.msg_enabling_terminal_toolbar) : getString(R.string.msg_disabling_terminal_toolbar)), true);
        terminalToolbarViewPager.setVisibility(showNow ? View.VISIBLE : View.GONE);
        if (showNow && isTerminalToolbarTextInputViewSelected()) {
            // Focus the text input view if just revealed.
            View textInput = findViewById(R.id.terminal_toolbar_text_input);
            if (textInput != null) textInput.requestFocus();
        }
    }

    private void saveTerminalToolbarTextInput(Bundle savedInstanceState) {
        if (savedInstanceState == null) return;

        final EditText textInputView = findViewById(R.id.terminal_toolbar_text_input);
        if (textInputView != null) {
            String textInput = textInputView.getText().toString();
            if (!textInput.isEmpty()) savedInstanceState.putString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT, textInput);
        }
    }





    public void finishActivityIfNotFinishing() {
        // prevent duplicate calls to finish() if called from multiple places
        if (!TermuxActivity.this.isFinishing()) {
            finish();
        }
    }

    /** Show a floating expressive toast, replacing any visible toast. */
    public void showToast(String text, boolean longDuration) {
        if (text == null || text.isEmpty()) return;
        com.termux.shared.ui.TermuxToastBus.show(text, longDuration);
    }

    /** Hook system menu to show modern Compose context sheet. */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (mTerminalUiOverlayBridge != null) {
            mTerminalUiOverlayBridge.showContextSheet();
        }
        return false;
    }

    private void showKillSessionDialog(TerminalSession session) {
        if (session == null || isFinishing() || isDestroyed()) return;
        if (mTerminalUiOverlayBridge != null) {
            mTerminalUiOverlayBridge.showKillProcessDialog(session);
        }
    }

    public void resetTerminalSession(TerminalSession session) {
        onResetTerminalSession(session);
    }

    private void onResetTerminalSession(TerminalSession session) {
        if (session != null) {
            session.reset();
            showToast(getResources().getString(R.string.msg_terminal_reset), true);

            if (mTermuxTerminalSessionActivityClient != null)
                mTermuxTerminalSessionActivityClient.onResetTerminalSession();
        }
    }

    private void reloadExtraKeys() {
        if (mProperties != null) {
            reloadProperties();

            if (mTermuxTerminalExtraKeys != null) {
                mTermuxTerminalExtraKeys.setExtraKeys();
            }

            setTerminalToolbarHeight();

            if (mExtraKeysView != null && mTermuxTerminalExtraKeys != null) {
                mExtraKeysView.setButtonTextAllCaps(mProperties.shouldExtraKeysTextBeAllCaps());
                mExtraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(), mTerminalToolbarDefaultHeight);
            }
            syncToolbarWithTerminalColors();
        }
        mAppliedExtraKeysGeneration = TermuxStylingManager.getExtraKeysGeneration();
    }

    private void syncPendingStylingChanges() {
        if (mTermuxTerminalSessionActivityClient == null) return;

        long latestColorGen = TermuxStylingManager.getColorGeneration();
        if (latestColorGen != mAppliedColorGeneration) {
            mTermuxTerminalSessionActivityClient.reloadColors();
            mAppliedColorGeneration = latestColorGen;
        }

        long latestFontGen = TermuxStylingManager.getFontGeneration();
        if (latestFontGen != mAppliedFontGeneration) {
            mTermuxTerminalSessionActivityClient.reloadFont(true);
            mAppliedFontGeneration = latestFontGen;
        }

        long latestExtraKeysGen = TermuxStylingManager.getExtraKeysGeneration();
        if (latestExtraKeysGen != mAppliedExtraKeysGeneration) {
            reloadExtraKeys();
        }
        long latestBgGen = TermuxStylingManager.getBackgroundGeneration();
        long latestBgImgGen = TermuxStylingManager.getBackgroundImageGeneration();
        int currentOrientation = getResources().getConfiguration().orientation;
        boolean bgImageChanged = latestBgImgGen != mAppliedBackgroundImageGeneration;
        if (latestBgGen != mAppliedBackgroundGeneration || bgImageChanged || currentOrientation != mLastBackgroundOrientation) {
            mLastBackgroundOrientation = currentOrientation;
            reloadTerminalBackground(bgImageChanged);
            mAppliedBackgroundGeneration = latestBgGen;
            mAppliedBackgroundImageGeneration = latestBgImgGen;
        }
        syncSplitPanePreferences();

        if (mPreferences != null) {
            boolean keepScreenOn = mPreferences.shouldKeepScreenOn();
            float lineSpacing = mPreferences.getTerminalLineSpacingPercent() / 100f;
            boolean ligatures = mPreferences.isTerminalFontLigaturesEnabled();
            boolean boldAsBright = mPreferences.isTerminalBoldAsBrightEnabled();
            for (TerminalView view : getAllPooledTerminalViews()) {
                if (view.getKeepScreenOn() != keepScreenOn) {
                    view.setKeepScreenOn(keepScreenOn);
                }
                view.setTypographyOptions(lineSpacing, ligatures);
                if (view.mEmulator != null) {
                    view.mEmulator.setBoldAsBright(boldAsBright);
                }
            }
            if (mTermuxService != null) {
                for (TermuxSession ts : mTermuxService.getTermuxSessions()) {
                    TerminalSession s = ts.getTerminalSession();
                    if (s != null && s.getEmulator() != null) {
                        s.getEmulator().setBoldAsBright(boldAsBright);
                    }
                }
            }
        }
        if (mTermuxTerminalViewClient != null) {
            mTermuxTerminalViewClient.syncGesturePreferences();
        }
        if (mIsVisible) {
            updateMarginAdjustmentListenerState();
        }

        long latestPropertiesGen = TermuxStylingManager.getPropertiesGeneration();
        if (latestPropertiesGen != mAppliedPropertiesGeneration) {
            reloadProperties();
            if (mProperties != null) {
                applyFullscreenMode(mProperties.isUsingFullScreen());
                setTerminalToolbarHeight();
                setMargins();
                TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());
                AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
            }
            applyRuntimePropertiesToSessions(true);
            mTermuxTerminalSessionActivityClient.syncBellBehaviour();
            if (mTermuxTerminalViewClient != null) {
                mTermuxTerminalViewClient.setTerminalCursorBlinkerState(true);
            }
            restartTerminalInput();
            for (TerminalView view : getAllVisibleTerminalViews()) {
                view.invalidate();
            }
            mAppliedPropertiesGeneration = latestPropertiesGen;
        }

        TermuxPropertiesRepository.runAfterPendingWrites(() -> runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed() && mIsVisible) {
                syncPendingStylingChanges();
            }
        }));
    }

    private void updateMarginAdjustmentListenerState() {
        if (mPreferences != null && mPreferences.isTerminalMarginAdjustmentEnabled()) {
            addTermuxActivityRootViewGlobalLayoutListener();
        } else {
            removeTermuxActivityRootViewGlobalLayoutListener();
            if (mTermuxActivityRootView != null) {
                ViewGroup.LayoutParams lp = mTermuxActivityRootView.getLayoutParams();
                if (lp instanceof ViewGroup.MarginLayoutParams && ((ViewGroup.MarginLayoutParams) lp).bottomMargin != 0) {
                    ((ViewGroup.MarginLayoutParams) lp).setMargins(0, 0, 0, 0);
                    mTermuxActivityRootView.setLayoutParams(lp);
                }
            }
        }
    }

    private void restartTerminalInput() {
        if (mTerminalView == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.restartInput(mTerminalView);
        }
    }

    private void applyRuntimePropertiesToSessions(boolean clearCursorOverride) {
        int transcriptRows = mProperties != null
            ? mProperties.getTerminalTranscriptRows()
            : TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS;
        boolean appliedCurrent = false;
        TerminalSession currentSession = getCurrentSession();
        if (mTermuxService != null) {
            List<TermuxSession> sessions = mTermuxService.getTermuxSessions();
            for (int i = 0; i < sessions.size(); i++) {
                TerminalSession ts = sessions.get(i).getTerminalSession();
                if (ts != null) {
                    TerminalEmulator emulator = ts.getEmulator();
                    if (emulator != null) {
                        emulator.setCursorStyle(clearCursorOverride);
                        emulator.setTranscriptRows(transcriptRows);
                    }
                    if (ts == currentSession) {
                        appliedCurrent = true;
                    }
                }
            }
        }
        if (!appliedCurrent && currentSession != null) {
            TerminalEmulator emulator = currentSession.getEmulator();
            if (emulator != null) {
                emulator.setCursorStyle(clearCursorOverride);
                emulator.setTranscriptRows(transcriptRows);
            }
        }
    }
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        mHasWindowFocus = hasFocus;
        if (!hasFocus) {
            mStatusBarKeptVisibleForImeInFullscreen = false;
            mLastAppliedSystemBarStrategy = null;
            mFullscreenDecorFitsApplied = false;
            mLastAppliedLightStatusBars = null;
            cancelPendingFullscreenRehideRunnables();
        } else if (!mIsInvalidState && mProperties != null && mProperties.isUsingFullScreen()) {
            long nowUptimeMs = SystemClock.uptimeMillis();
            boolean needsReapply = FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                mFullscreenDecorFitsApplied,
                mLastAppliedSystemBarStrategy,
                mLastSystemBarsVisibleInFullscreen,
                nowUptimeMs,
                mLastFullscreenRehideUptimeMs,
                MIN_FULLSCREEN_INSET_REHIDE_INTERVAL_MS
            );
            if (needsReapply) {
                cancelPendingFullscreenRehideRunnables();
                mLastAppliedSystemBarStrategy = null;
                mFullscreenDecorFitsApplied = false;
                mLastAppliedLightStatusBars = null;
                hideSystemBarsForFullscreen();
            } else if (mLastSystemBarsVisibleInFullscreen) {
                scheduleFullscreenRehideAfterCooldown(nowUptimeMs);
            }
        }
    }

    private void cancelPendingFullscreenRehideRunnables() {
        View decorView = getWindow() != null ? getWindow().getDecorView() : null;
        if (mTermuxActivityRootView != null) {
            if (mPendingFullscreenRehideRunnable != null) {
                mTermuxActivityRootView.removeCallbacks(mPendingFullscreenRehideRunnable);
            }
            if (mPendingFullscreenFollowupRehideRunnable != null) {
                mTermuxActivityRootView.removeCallbacks(mPendingFullscreenFollowupRehideRunnable);
            }
        }
        if (decorView != null) {
            if (mPendingFullscreenRehideRunnable != null) {
                decorView.removeCallbacks(mPendingFullscreenRehideRunnable);
            }
            if (mPendingFullscreenFollowupRehideRunnable != null) {
                decorView.removeCallbacks(mPendingFullscreenFollowupRehideRunnable);
            }
        }
        mPendingFullscreenRehideRunnable = null;
        mPendingFullscreenFollowupRehideRunnable = null;
    }

    public void reapplyFullscreenSystemBarsIfNeeded(boolean scheduleFollowup) {
        if (isFinishing() || isDestroyed() || !mIsVisible || !mHasWindowFocus
            || mProperties == null || !mProperties.isUsingFullScreen()) {
            return;
        }
        View anchor = mTermuxActivityRootView != null
            ? mTermuxActivityRootView
            : (getWindow() != null ? getWindow().getDecorView() : null);
        if (anchor == null) return;

        cancelPendingFullscreenRehideRunnables();
        mPendingFullscreenRehideRunnable = () -> {
            mPendingFullscreenRehideRunnable = null;
            if (!isFinishing() && !isDestroyed() && mIsVisible && mHasWindowFocus
                && mProperties != null && mProperties.isUsingFullScreen()) {
                hideSystemBarsForFullscreen();
                if (mTermuxActivityRootView != null) {
                    mTermuxActivityRootView.postReconcileBottomMargin();
                }
            }
        };
        anchor.post(mPendingFullscreenRehideRunnable);

        if (scheduleFollowup) {
            scheduleFullscreenFollowupRehide(anchor);
        }
    }

    private boolean scheduleFullscreenRehideAfterCooldown(long nowUptimeMs) {
        if (isFinishing() || isDestroyed() || !mIsVisible || !mHasWindowFocus
            || mProperties == null || !mProperties.isUsingFullScreen()) {
            return false;
        }
        if (mPendingFullscreenRehideRunnable != null || mPendingFullscreenFollowupRehideRunnable != null) {
            return true;
        }
        View anchor = mTermuxActivityRootView != null
            ? mTermuxActivityRootView
            : (getWindow() != null ? getWindow().getDecorView() : null);
        if (anchor == null) return false;

        long delayMs = FullscreenInsetsPolicy.computeRemainingRehideDelayMs(
            nowUptimeMs,
            mLastFullscreenRehideUptimeMs,
            MIN_FULLSCREEN_INSET_REHIDE_INTERVAL_MS
        );
        mPendingFullscreenFollowupRehideRunnable = () -> {
            mPendingFullscreenFollowupRehideRunnable = null;
            if (!isFinishing() && !isDestroyed() && mIsVisible && mHasWindowFocus
                && mProperties != null && mProperties.isUsingFullScreen()) {
                hideSystemBarsForFullscreen();
                if (mTermuxActivityRootView != null) {
                    mTermuxActivityRootView.postReconcileBottomMargin();
                }
            }
        };
        if (delayMs > 0L) {
            anchor.postDelayed(mPendingFullscreenFollowupRehideRunnable, delayMs);
        } else {
            anchor.post(mPendingFullscreenFollowupRehideRunnable);
        }
        return true;
    }

    private void scheduleFullscreenFollowupRehide(View anchor) {
        mPendingFullscreenFollowupRehideRunnable = () -> {
            mPendingFullscreenFollowupRehideRunnable = null;
            if (!isFinishing() && !isDestroyed() && mIsVisible && mHasWindowFocus
                && mProperties != null && mProperties.isUsingFullScreen()) {
                hideSystemBarsForFullscreen();
                if (mTermuxActivityRootView != null) {
                    mTermuxActivityRootView.postReconcileBottomMargin();
                }
            }
        };
        anchor.postDelayed(mPendingFullscreenFollowupRehideRunnable, FULLSCREEN_IME_SETTLE_REHIDE_DELAY_MS);
    }

    /**
     * On Android 15+ (API 35+), hiding statusBars while the IME is visible or animating causes
     * opt-out edge-to-edge IMEs (e.g. Gboard) to expand to y=0 and draw an opaque
     * android.R.id.statusBarBackground bar over the top of the app that floats down on IME dismiss.
     * Keeping statusBars transparently visible during IME display/animation constrains the IME
     * window below the status bar while keeping the terminal edge-to-edge underneath.
     */
    public static boolean shouldKeepStatusBarVisibleForImeInFullscreen(int sdkInt, boolean imeVisibleOrAnimating) {
        return FullscreenInsetsPolicy.shouldKeepStatusBarVisibleForIme(sdkInt, imeVisibleOrAnimating);
    }

    public void onFullscreenImeAnimationStateChanged(boolean inProgress) {
        if (isFinishing() || isDestroyed() || !mIsVisible || !mHasWindowFocus
            || mProperties == null || !mProperties.isUsingFullScreen()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            mStatusBarKeptVisibleForImeInFullscreen = true;
            boolean imeVisibleOrAnimating = mLastImeVisibleInFullscreen || inProgress;
            FullscreenInsetsPolicy.SystemBarStrategy strategy = FullscreenInsetsPolicy.resolveSystemBarStrategy(
                Build.VERSION.SDK_INT,
                true,
                imeVisibleOrAnimating,
                mStatusBarKeptVisibleForImeInFullscreen
            );
            if (strategy != mLastAppliedSystemBarStrategy) {
                hideSystemBarsForFullscreen();
            }
        }
    }

    private static void clearStaleContentPadding(View rootView) {
        if (rootView != null && rootView.getParent() instanceof View) {
            View contentParent = (View) rootView.getParent();
            if (contentParent.getId() == android.R.id.content
                && (contentParent.getPaddingLeft() != 0 || contentParent.getPaddingTop() != 0
                    || contentParent.getPaddingRight() != 0 || contentParent.getPaddingBottom() != 0)) {
                contentParent.setPadding(0, 0, 0, 0);
            }
        }
    }

    private void clearLegacySystemBarBackgroundViews(View decorView) {
        if (decorView == null) return;
        mSavedLegacyStatusBarState = clearLegacySystemBarBackgroundView(
            decorView.findViewById(android.R.id.statusBarBackground), mSavedLegacyStatusBarState);
        mSavedLegacyNavBarState = clearLegacySystemBarBackgroundView(
            decorView.findViewById(android.R.id.navigationBarBackground), mSavedLegacyNavBarState);
    }

    private static LegacyBarBackgroundState clearLegacySystemBarBackgroundView(View barBg,
                                                                               LegacyBarBackgroundState savedState) {
        if (barBg == null) return savedState;
        LegacyBarBackgroundState state = (savedState != null && savedState.matches(barBg))
            ? savedState
            : new LegacyBarBackgroundState(barBg, barBg.getBackground(), barBg.getAlpha(), barBg.getVisibility());
        if (!(barBg.getBackground() instanceof ColorDrawable)
            || ((ColorDrawable) barBg.getBackground()).getColor() != Color.TRANSPARENT) {
            // Use a fresh ColorDrawable instead of setBackgroundColor() so an existing
            // ColorDrawable stored in LegacyBarBackgroundState is not mutated in-place.
            barBg.setBackground(new ColorDrawable(Color.TRANSPARENT));
        }
        if (barBg.getAlpha() != 0f) {
            barBg.setAlpha(0f);
        }
        if (barBg.getVisibility() != View.GONE) {
            barBg.setVisibility(View.GONE);
        }
        return state;
    }

    private void restoreLegacySystemBarBackgroundViews(View decorView) {
        if (decorView == null) return;
        restoreLegacySystemBarBackgroundView(
            decorView.findViewById(android.R.id.statusBarBackground), mSavedLegacyStatusBarState);
        restoreLegacySystemBarBackgroundView(
            decorView.findViewById(android.R.id.navigationBarBackground), mSavedLegacyNavBarState);
        mSavedLegacyStatusBarState = null;
        mSavedLegacyNavBarState = null;
    }

    private static void restoreLegacySystemBarBackgroundView(View barBg, LegacyBarBackgroundState savedState) {
        if (barBg == null) return;
        if (savedState != null && savedState.matches(barBg)) {
            if (barBg.getBackground() != savedState.background) {
                barBg.setBackground(savedState.background);
            }
            if (barBg.getAlpha() != savedState.alpha) {
                barBg.setAlpha(savedState.alpha);
            }
            if (barBg.getVisibility() != savedState.visibility) {
                barBg.setVisibility(savedState.visibility);
            }
        } else {
            if (barBg.getAlpha() != 1f) {
                barBg.setAlpha(1f);
            }
            if (barBg.getVisibility() != View.VISIBLE) {
                barBg.setVisibility(View.VISIBLE);
            }
        }
    }

    /**
     * Applies edge-to-edge fullscreen window flags and display cutout mode before
     * {@link #setContentView(int)} on cold start so the very first DecorView layout pass
     * does not briefly render with {@code LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT} or
     * translucent status-bar scrims (e.g. ROG Phone 8 bouncing black top strip).
     */
    @SuppressWarnings("deprecation")
    private void prepareFullscreenWindowBeforeContent() {
        Window window = getWindow();
        if (window == null) return;
        View decorView = window.getDecorView();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        mFullscreenDecorFitsApplied = true;
        window.clearFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
        );
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            int targetCutoutMode = FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION.SDK_INT, true);
            if (lp.layoutInDisplayCutoutMode != targetCutoutMode) {
                lp.layoutInDisplayCutoutMode = targetCutoutMode;
                window.setAttributes(lp);
            }
        }
        clearLegacySystemBarBackgroundViews(decorView);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, decorView);
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        boolean lightStatusBars = ColorUtils.calculateLuminance(mLastTerminalBackgroundColor) > 0.5d;
        controller.setAppearanceLightStatusBars(lightStatusBars);
        mLastAppliedLightStatusBars = lightStatusBars;
        FullscreenInsetsPolicy.SystemBarStrategy strategy = FullscreenInsetsPolicy.resolveSystemBarStrategy(
            Build.VERSION.SDK_INT,
            true,
            false,
            mStatusBarKeptVisibleForImeInFullscreen
        );
        if (strategy == FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT) {
            mStatusBarKeptVisibleForImeInFullscreen = true;
            controller.show(WindowInsetsCompat.Type.statusBars());
            controller.hide(WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.captionBar());
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
        mLastAppliedSystemBarStrategy = strategy;
        mLastFullscreenRehideUptimeMs = SystemClock.uptimeMillis();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBarsForFullscreen() {
        if (isFinishing() || isDestroyed()) return;
        Window window = getWindow();
        if (window == null) return;
        View decorView = window.getDecorView();
        if (!mFullscreenDecorFitsApplied) {
            WindowCompat.setDecorFitsSystemWindows(window, false);
            mFullscreenDecorFitsApplied = true;
        }
        if (window.getStatusBarColor() != Color.TRANSPARENT) {
            window.setStatusBarColor(Color.TRANSPARENT);
        }
        if (window.getNavigationBarColor() != Color.TRANSPARENT) {
            window.setNavigationBarColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        clearLegacySystemBarBackgroundViews(decorView);
        WindowManager.LayoutParams lp = window.getAttributes();
        int unwantedFlags = WindowManager.LayoutParams.FLAG_FULLSCREEN
            | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
            | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION;
        if ((lp.flags & unwantedFlags) != 0) {
            window.clearFlags(unwantedFlags);
            lp = window.getAttributes();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            int targetCutoutMode = FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION.SDK_INT, true);
            if (lp.layoutInDisplayCutoutMode != targetCutoutMode) {
                lp.layoutInDisplayCutoutMode = targetCutoutMode;
                window.setAttributes(lp);
            }
        }
        if (mTermuxActivityRootView != null) {
            if (mTermuxActivityRootView.getFitsSystemWindows()) {
                mTermuxActivityRootView.setFitsSystemWindows(false);
            }
            clearStaleContentPadding(mTermuxActivityRootView);
        }
        boolean imeVisibleOrAnimating = mLastImeVisibleInFullscreen
            || (mTermuxActivityRootView != null && mTermuxActivityRootView.isImeAnimationInProgress());
        if (FullscreenInsetsPolicy.shouldKeepStatusBarVisibleForIme(Build.VERSION.SDK_INT, imeVisibleOrAnimating)) {
            mStatusBarKeptVisibleForImeInFullscreen = true;
        }
        FullscreenInsetsPolicy.SystemBarStrategy strategy = FullscreenInsetsPolicy.resolveSystemBarStrategy(
            Build.VERSION.SDK_INT,
            true,
            imeVisibleOrAnimating,
            mStatusBarKeptVisibleForImeInFullscreen
        );
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, decorView);
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        boolean lightStatusBars = ColorUtils.calculateLuminance(mLastTerminalBackgroundColor) > 0.5d;
        if (mLastAppliedLightStatusBars == null || mLastAppliedLightStatusBars != lightStatusBars) {
            controller.setAppearanceLightStatusBars(lightStatusBars);
            mLastAppliedLightStatusBars = lightStatusBars;
        }
        if (strategy == FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT) {
            if (mLastAppliedSystemBarStrategy != FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT) {
                controller.show(WindowInsetsCompat.Type.statusBars());
            }
            controller.hide(WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.captionBar());
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
        mLastAppliedSystemBarStrategy = strategy;
        mLastFullscreenRehideUptimeMs = SystemClock.uptimeMillis();
    }

    @SuppressWarnings("deprecation")
    private void applyFullscreenMode(boolean fullscreen) {
        Window window = getWindow();
        if (window == null) return;

        // Never use legacy FLAG_FULLSCREEN; it conflicts with ADJUST_RESIZE and causes IME flicker on Android 11+.
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        View decorView = window.getDecorView();
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, decorView);

        if (fullscreen) {
            FullscreenInsetsPolicy.SystemBarStrategy expectedStrategy = FullscreenInsetsPolicy.resolveSystemBarStrategy(
                Build.VERSION.SDK_INT,
                true,
                mLastImeVisibleInFullscreen,
                mStatusBarKeptVisibleForImeInFullscreen
            );
            boolean alreadyPrepared = mFullscreenDecorFitsApplied
                && mLastAppliedSystemBarStrategy == expectedStrategy
                && !mLastSystemBarsVisibleInFullscreen;
            if (!mFullscreenDecorFitsApplied) {
                WindowCompat.setDecorFitsSystemWindows(window, false);
                mFullscreenDecorFitsApplied = true;
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            if (window.getStatusBarColor() != Color.TRANSPARENT) {
                window.setStatusBarColor(Color.TRANSPARENT);
            }
            if (window.getNavigationBarColor() != Color.TRANSPARENT) {
                window.setNavigationBarColor(Color.TRANSPARENT);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = window.getAttributes();
                int targetCutoutMode = FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION.SDK_INT, true);
                if (lp.layoutInDisplayCutoutMode != targetCutoutMode) {
                    lp.layoutInDisplayCutoutMode = targetCutoutMode;
                    window.setAttributes(lp);
                }
            }
            if (!alreadyPrepared) {
                mLastAppliedSystemBarStrategy = null;
                mLastAppliedLightStatusBars = null;
                hideSystemBarsForFullscreen();
            } else {
                clearLegacySystemBarBackgroundViews(decorView);
                clearStaleContentPadding(mTermuxActivityRootView);
            }
            if (mTermuxActivityRootView != null) {
                int targetLeft = 0;
                int targetTop = 0;
                int targetRight = 0;
                int targetBottom = (mAppliedFullscreenPadding && mLastImeVisibleInFullscreen) ? mLastFullscreenPadding.bottom : 0;
                mTermuxActivityRootView.setFitsSystemWindows(false);
                mAppliedFullscreenPadding = true;
                if (mTermuxActivityRootView.getPaddingLeft() != targetLeft
                    || mTermuxActivityRootView.getPaddingTop() != targetTop
                    || mTermuxActivityRootView.getPaddingRight() != targetRight
                    || mTermuxActivityRootView.getPaddingBottom() != targetBottom) {
                    mTermuxActivityRootView.setPadding(targetLeft, targetTop, targetRight, targetBottom);
                }
                if (!mLastImeVisibleInFullscreen) {
                    mTermuxActivityRootView.setImeInsets(false, 0);
                }
                ViewCompat.requestApplyInsets(decorView);
            }
            if (mProperties != null && mProperties.isUsingFullScreenWorkAround()) {
                FullScreenWorkAround.apply(this);
            }
            if (mIsVisible) {
                updateMarginAdjustmentListenerState();
            }
        } else {
            mLastImeVisibleInFullscreen = false;
            mStatusBarKeptVisibleForImeInFullscreen = false;
            mLastAppliedSystemBarStrategy = null;
            mFullscreenDecorFitsApplied = false;
            mLastAppliedLightStatusBars = null;
            mLastSystemBarsVisibleInFullscreen = false;
            mLastFullscreenRehideUptimeMs = 0L;
            cancelPendingFullscreenRehideRunnables();
            mLastFullscreenPadding.setEmpty();
            WindowCompat.setDecorFitsSystemWindows(window, true);
            restoreLegacySystemBarBackgroundViews(decorView);
            window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(true);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode = FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION.SDK_INT, false);
                window.setAttributes(lp);
            }
            controller.show(WindowInsetsCompat.Type.systemBars());
            if (mTermuxActivityRootView != null) {
                mAppliedFullscreenPadding = false;
                mTermuxActivityRootView.setPadding(0, 0, 0, 0);
                mTermuxActivityRootView.setFitsSystemWindows(true);
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    mTermuxActivityRootView.clearImeVisibleState();
                }
                ViewCompat.requestApplyInsets(decorView);
                ViewCompat.requestApplyInsets(mTermuxActivityRootView);
            }
            if (mIsVisible) {
                updateMarginAdjustmentListenerState();
            }
        }
    }

    public void setKeepScreenOnEnabled(boolean enabled) {
        if (mPreferences == null) return;
        for (TerminalView view : getAllPooledTerminalViews()) {
            view.setKeepScreenOn(enabled);
        }
        mPreferences.setKeepScreenOn(enabled);
    }



    /**
     * For processes to access primary external storage (/sdcard, /storage/emulated/0, ~/storage/shared),
     * termux needs to be granted legacy WRITE_EXTERNAL_STORAGE or MANAGE_EXTERNAL_STORAGE permissions
     * if targeting targetSdkVersion 30 (android 11) and running on sdk 30 (android 11) and higher.
     */
    public void requestStoragePermission(boolean isPermissionCallback) {
        new Thread(() -> {
            if (isFinishing() || isDestroyed()) return;

            // Do not ask for permission again
            int requestCode = isPermissionCallback ? -1 : PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION;

            // If permission is granted, then also setup storage symlinks.
            if (PermissionUtils.checkAndRequestLegacyOrManageExternalStoragePermission(
                TermuxActivity.this, requestCode, !isPermissionCallback)) {
                if (isFinishing() || isDestroyed()) return;
                if (isPermissionCallback)
                    Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                        getString(com.termux.shared.R.string.msg_storage_permission_granted_on_request));

                TermuxInstaller.setupStorageSymlinks(TermuxActivity.this);
            } else {
                if (isFinishing() || isDestroyed()) return;
                if (isPermissionCallback)
                    Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                        getString(com.termux.shared.R.string.msg_storage_permission_not_granted_on_request));
            }
        }, "TermuxStoragePerm").start();
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Logger.logVerbose(LOG_TAG, "onActivityResult: requestCode: " + requestCode + ", resultCode: "  + resultCode + ", data: "  + IntentUtils.getIntentString(data));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Logger.logVerbose(LOG_TAG, "onRequestPermissionsResult: requestCode: " + requestCode + ", permissions: "  + Arrays.toString(permissions) + ", grantResults: "  + Arrays.toString(grantResults));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }



    public int getNavBarHeight() {
        return mNavBarHeight;
    }

    public TermuxActivityRootView getTermuxActivityRootView() {
        return mTermuxActivityRootView;
    }

    public View getTermuxActivityBottomSpaceView() {
        return mTermuxActivityBottomSpaceView;
    }

    public ExtraKeysView getExtraKeysView() {
        return mExtraKeysView;
    }

    public TermuxTerminalExtraKeys getTermuxTerminalExtraKeys() {
        return mTermuxTerminalExtraKeys;
    }

    public void setExtraKeysView(ExtraKeysView extraKeysView) {
        mExtraKeysView = extraKeysView;
    }

    public DrawerLayout getDrawer() {
        if (mDrawerLayout == null) {
            mDrawerLayout = findViewById(R.id.drawer_layout);
        }
        return mDrawerLayout;
    }


    public ViewPager getTerminalToolbarViewPager() {
        if (mTerminalToolbarViewPager == null) {
            mTerminalToolbarViewPager = findViewById(R.id.terminal_toolbar_view_pager);
        }
        return mTerminalToolbarViewPager;
    }

    public float getTerminalToolbarDefaultHeight() {
        return mTerminalToolbarDefaultHeight;
    }

    public boolean isTerminalViewSelected() {
        ViewPager vp = getTerminalToolbarViewPager();
        return vp == null || vp.getCurrentItem() == 0;
    }

    public boolean isTerminalToolbarTextInputViewSelected() {
        ViewPager vp = getTerminalToolbarViewPager();
        return vp != null && vp.getCurrentItem() == 1;
    }

    /** Returns whichever view owns the active IME session (Smart Composer or interactive TerminalView). */
    public View getActiveSoftInputTargetView() {
        ViewPager vp = getTerminalToolbarViewPager();
        if (vp != null && vp.getVisibility() == View.VISIBLE && isTerminalToolbarTextInputViewSelected()) {
            View textInput = vp.findViewById(R.id.terminal_toolbar_text_input);
            if (textInput != null) return textInput;
        }
        if (mTerminalView != null && mTerminalView.isInputEnabled()) {
            return mTerminalView;
        }
        for (TerminalView view : getAllVisibleTerminalViews()) {
            if (view.isInputEnabled()) {
                return view;
            }
        }
        return null;
    }

    /** Returns the visible TerminalView currently performing text selection, or the active TerminalView. */
    @Nullable
    public TerminalView getSelectingTerminalView() {
        for (TerminalView view : getAllVisibleTerminalViews()) {
            if (view.isSelectingText()) {
                return view;
            }
        }
        return mTerminalView;
    }


    public void termuxSessionListNotifyUpdated() {
        if (mSessionDrawerBridge != null) {
            mSessionDrawerBridge.notifySessionsChanged();
        }
    }

    public boolean isVisible() {
        return mIsVisible;
    }

    public boolean isOnResumeAfterOnCreate() {
        return mIsOnResumeAfterOnCreate;
    }

    public boolean isActivityRecreated() {
        return mIsActivityRecreated;
    }



    public TermuxService getTermuxService() {
        return mTermuxService;
    }

    public TerminalView getTerminalView() {
        return mTerminalView;
    }

    public TermuxTerminalViewClient getTermuxTerminalViewClient() {
        return mTermuxTerminalViewClient;
    }

    public TermuxTerminalSessionActivityClient getTermuxTerminalSessionClient() {
        return mTermuxTerminalSessionActivityClient;
    }

    @Nullable
    public com.termux.app.ui.terminal.TerminalUiOverlayBridge getTerminalUiOverlayBridge() {
        return mTerminalUiOverlayBridge;
    }

    @Nullable
    public TerminalSession getCurrentSession() {
        if (mTerminalView != null)
            return mTerminalView.getCurrentSession();
        else
            return null;
    }

    public void configureTerminalView(@NonNull TerminalView view) {
        mConfiguredTerminalViews.add(view);
        view.setTerminalViewClient(mTermuxTerminalViewClient);
        view.setInputMirror(mBroadcastInputMirror);
        if (mPreferences != null) {
            view.setTextSize(mPreferences.getFontSize());
            view.setKeepScreenOn(mPreferences.shouldKeepScreenOn());
            view.setIsTerminalViewKeyLoggingEnabled(mPreferences.isTerminalViewKeyLoggingEnabled());
            view.setTypographyOptions(
                mPreferences.getTerminalLineSpacingPercent() / 100f,
                mPreferences.isTerminalFontLigaturesEnabled()
            );
            if (view.mEmulator != null) {
                view.mEmulator.setBoldAsBright(mPreferences.isTerminalBoldAsBrightEnabled());
            }
        }
        if (mTermuxTerminalViewClient != null) {
            mTermuxTerminalViewClient.syncGesturePreferencesForView(view);
            View.OnFocusChangeListener focusListener = mTermuxTerminalViewClient.getTerminalViewFocusChangeListener();
            if (focusListener != null) {
                view.setOnFocusChangeListener(focusListener);
            }
        }
        if (mTermuxTerminalSessionActivityClient != null) {
            mTermuxTerminalSessionActivityClient.applyCurrentTypefacesTo(view);
        }
        view.setBackgroundAlpha(mActiveBackgroundAlpha);
        androidx.core.view.ViewCompat.setOnReceiveContentListener(
            view,
            new String[]{"image/*"},
            (v, payload) -> {
                android.content.ClipData clip = payload.getClip();
                if (clip == null || clip.getItemCount() == 0) {
                    return payload;
                }
                if (view.mEmulator == null || !view.isInputEnabled()) {
                    return payload;
                }
                android.net.Uri uri = clip.getItemAt(0).getUri();
                if (uri == null) {
                    return payload;
                }
                com.termux.app.terminal.TermuxClipboardImageHelper.pasteImageUriAsync(this, uri, view.mEmulator);
                return null;
            }
        );
        view.onActivityVisibilityChanged(mIsVisible);
    }

    @NonNull
    public List<TerminalView> getAllVisibleTerminalViews() {
        if (mSplitContainer != null) {
            return mSplitContainer.getVisibleTerminalViews();
        }
        if (mTerminalView != null) {
            return Collections.singletonList(mTerminalView);
        }
        return Collections.emptyList();
    }

    @NonNull
    public List<TerminalView> getAllPooledTerminalViews() {
        if (mSplitContainer != null) {
            return mSplitContainer.getAllPooledTerminalViews();
        }
        if (mTerminalView != null) {
            return Collections.singletonList(mTerminalView);
        }
        return Collections.emptyList();
    }

    @Nullable
    public TerminalView findTerminalViewForSession(@Nullable TerminalSession session) {
        if (session == null) return null;
        if (mSplitContainer != null) {
            return mSplitContainer.findTerminalViewForSession(session);
        }
        if (mTerminalView != null && mTerminalView.getCurrentSession() == session) {
            return mTerminalView;
        }
        return null;
    }

    public boolean isSessionVisibleInAnyPane(@Nullable TerminalSession session) {
        return findTerminalViewForSession(session) != null;
    }

    public int getSplitPaneSlotForHandle(@Nullable String handle) {
        if (mSplitContainer == null) return -1;
        return mSplitContainer.getPaneSlotForSessionHandle(handle);
    }

    @NonNull
    public SplitLayoutPreset getCurrentSplitPreset() {
        return mSplitState.getPreset();
    }

    public int getActiveSplitSlotIndex() {
        return mSplitState.getActiveSlotIndex();
    }

    public boolean hasAnyTerminalPaneFocus() {
        for (TerminalView view : getAllVisibleTerminalViews()) {
            if (view.hasFocus()) {
                return true;
            }
        }
        return false;
    }

    private boolean stopSelectionInVisiblePanes() {
        boolean stopped = false;
        for (TerminalView view : getAllVisibleTerminalViews()) {
            if (view.isSelectingText()) {
                view.stopTextSelectionMode();
                stopped = true;
            }
        }
        return stopped;
    }

    @NonNull
    public List<SplitLayoutPreset> getEnabledSplitPresets() {
        String csv = mPreferences != null ? mPreferences.getSplitPaneEnabledPresetsCsv() : null;
        return SplitLayoutPreset.parseEnabledPresets(csv);
    }

    public void syncSplitPanePreferences() {
        if (mSessionDrawerBridge != null) {
            mSessionDrawerBridge.notifySessionsChanged();
        }
        if (mSplitContainer == null || mPreferences == null) return;
        mSplitContainer.updatePaneUiConfig(
            mPreferences.getSplitPaneToolbarVisibility(),
            mPreferences.getSplitPaneToolbarStyle(),
            mPreferences.isSplitPaneDragSwapEnabled()
        );
    }

    public void swapSplitPanes(int fromSlot, int toSlot) {
        SplitPaneState next = SplitPaneLayoutEngine.swapPanes(mSplitState, fromSlot, toSlot);
        if (mTermuxService != null && next.getActiveSessionHandle() != null) {
            TerminalSession activeTs = mTermuxService.getTerminalSessionForHandle(next.getActiveSessionHandle());
            if (activeTs != null && !activeTs.isInputEnabled()) {
                List<String> handles = next.getPaneSessionHandles();
                for (int i = 0; i < handles.size(); i++) {
                    TerminalSession candidate = mTermuxService.getTerminalSessionForHandle(handles.get(i));
                    if (candidate != null && candidate.isInputEnabled()) {
                        next = new SplitPaneState(
                            next.getPreset(),
                            handles,
                            i,
                            next.getPrimaryRatio(),
                            next.getSecondaryRatio()
                        );
                        break;
                    }
                }
            }
        }
        if (!next.equals(mSplitState)) {
            applySplitState(next, true);
        }
    }

    public void openSplitLayoutPickerForActiveSession() {
        if (mTerminalUiOverlayBridge == null || isFinishing() || isDestroyed()) return;
        TerminalSession session = getCurrentSession();
        if (session == null || session.mHandle == null) return;
        int sessionIndex = 1;
        if (mTermuxService != null) {
            int idx = mTermuxService.getIndexOfSession(session);
            if (idx >= 0) sessionIndex = idx + 1;
        }
        String title = resolveSessionDisplayTitle(session, sessionIndex);
        mTerminalUiOverlayBridge.showSplitLayoutPicker(
            session.mHandle,
            sessionIndex,
            title,
            mSplitState.getPreset(),
            mSplitState.getActiveSlotIndex(),
            getEnabledSplitPresets()
        );
    }

    public void applySplitLayout(@NonNull String targetHandle, @NonNull SplitLayoutPreset preset, int slotIndex) {
        applySplitLayout(targetHandle, preset, slotIndex, true);
    }

    public void applySplitLayout(@NonNull String targetHandle, @NonNull SplitLayoutPreset preset, int slotIndex, boolean focusTarget) {
        if (mTermuxService == null || mTermuxTerminalSessionActivityClient == null) return;
        if (mTermuxService.getTerminalSessionForHandle(targetHandle) == null) return;
        TerminalSession previousActive = getCurrentSession();
        String previousActiveHandle = previousActive != null ? previousActive.mHandle : mSplitState.getActiveSessionHandle();
        clearPaneZoomState();

        List<String> runningHandles = new ArrayList<>();
        List<String> otherHandles = new ArrayList<>();
        List<TermuxSession> allSessions = mTermuxService.getTermuxSessions();
        for (int i = 0; i < allSessions.size(); i++) {
            TerminalSession ts = allSessions.get(i).getTerminalSession();
            if (ts == null || ts.mHandle == null) continue;
            if (ts.isRunning()) {
                runningHandles.add(ts.mHandle);
            } else {
                otherHandles.add(ts.mHandle);
            }
        }

        SplitPlanResult plan = SplitPaneLayoutEngine.planSnapLayout(
            preset, targetHandle, slotIndex, mSplitState, runningHandles, otherHandles
        );

        List<String> createdHandles = new ArrayList<>();
        for (int i = 0; i < plan.getMissingSlotsCount(); i++) {
            TerminalSession extra = mTermuxTerminalSessionActivityClient.createAdditionalSessionForSplit();
            if (extra == null || extra.mHandle == null) break;
            createdHandles.add(extra.mHandle);
        }

        SplitPaneState newState = SplitPaneLayoutEngine.finalizeWithCreatedHandles(plan, createdHandles);
        if (!focusTarget && previousActiveHandle != null) {
            int preservedSlot = newState.getPaneSessionHandles().indexOf(previousActiveHandle);
            if (preservedSlot >= 0 && preservedSlot != newState.getActiveSlotIndex()) {
                newState = new SplitPaneState(
                    newState.getPreset(),
                    newState.getPaneSessionHandles(),
                    preservedSlot,
                    newState.getPrimaryRatio(),
                    newState.getSecondaryRatio()
                );
            }
        }
        applySplitState(newState, focusTarget);

        DrawerLayout drawer = getDrawer();
        if (drawer != null && drawer.isDrawerOpen(GravityCompat.START)) {
            drawer.closeDrawers();
        }
    }

    public void applyPanePlacement(@NonNull String targetHandle,
                                   @Nullable SplitLayoutPreset requestedPreset,
                                   boolean autoSplit,
                                   @Nullable Integer requestedSlotIndex,
                                   boolean focusTarget) {
        if (mTermuxService == null || mTermuxTerminalSessionActivityClient == null) return;
        if (mTermuxService.getTerminalSessionForHandle(targetHandle) == null) return;
        clearPaneZoomState();
        TerminalSession current = getCurrentSession();
        String anchor = current != null ? current.mHandle : null;
        SplitPaneState nextState = SplitPaneLayoutEngine.placeSessionInLayout(
            mSplitState,
            targetHandle,
            requestedPreset,
            autoSplit,
            requestedSlotIndex,
            focusTarget,
            anchor
        );
        applySplitState(nextState, focusTarget);
    }

    public int closeSessionsAndReflow(@NonNull List<String> handlesToClose) {
        if (mTermuxService == null || mTermuxTerminalSessionActivityClient == null || handlesToClose.isEmpty()) {
            return 0;
        }
        List<TermuxSession> allSessions = mTermuxService.getTermuxSessions();
        List<String> allHandles = new ArrayList<>(allSessions.size());
        java.util.HashSet<String> validHandleSet = new java.util.HashSet<>(allSessions.size() * 2);
        for (int i = 0; i < allSessions.size(); i++) {
            TerminalSession ts = allSessions.get(i).getTerminalSession();
            if (ts != null && ts.mHandle != null) {
                allHandles.add(ts.mHandle);
                validHandleSet.add(ts.mHandle);
            }
        }

        java.util.LinkedHashSet<String> toRemove = new java.util.LinkedHashSet<>(handlesToClose.size());
        for (int i = 0; i < handlesToClose.size(); i++) {
            String h = handlesToClose.get(i);
            if (h != null && validHandleSet.contains(h)) {
                toRemove.add(h);
            }
        }
        if (toRemove.isEmpty()) return 0;

        // Never leave Termux with zero sessions if someone targets the last remaining session.
        if (toRemove.size() >= allHandles.size()) {
            TerminalSession active = getCurrentSession();
            String keepHandle = (active != null && active.mHandle != null) ? active.mHandle : allHandles.get(0);
            toRemove.remove(keepHandle);
        }
        if (toRemove.isEmpty()) return 0;

        boolean affectsVisiblePane = false;
        List<String> paneHandles = mSplitState.getPaneSessionHandles();
        for (int i = 0; i < paneHandles.size(); i++) {
            if (toRemove.contains(paneHandles.get(i))) {
                affectsVisiblePane = true;
                break;
            }
        }
        prunePreZoomSplitState(toRemove);
        String fallbackHandle = null;
        if (mPreZoomSplitState != null) {
            for (String h : mPreZoomSplitState.getPaneSessionHandles()) {
                if (!toRemove.contains(h)) {
                    TerminalSession ts = mTermuxService.getTerminalSessionForHandle(h);
                    if (ts != null && ts.isInputEnabled()) {
                        fallbackHandle = h;
                        break;
                    }
                }
            }
        }
        if (fallbackHandle == null) {
            for (int i = 0; i < allHandles.size(); i++) {
                String h = allHandles.get(i);
                if (!toRemove.contains(h)) {
                    TerminalSession ts = mTermuxService.getTerminalSessionForHandle(h);
                    if (ts != null && ts.isInputEnabled()) {
                        fallbackHandle = h;
                        break;
                    }
                }
            }
        }
        if (fallbackHandle == null) {
            for (int i = 0; i < allHandles.size(); i++) {
                String h = allHandles.get(i);
                if (!toRemove.contains(h)) {
                    fallbackHandle = h;
                    break;
                }
            }
        }
        if (mSplitContainer != null) {
            for (String h : toRemove) {
                mSplitContainer.clearMediaPlaybackState(h);
            }
        }
        if (affectsVisiblePane) {
            SplitPaneState nextState = SplitPaneLayoutEngine.removeSessionsAutoLayout(mSplitState, toRemove, fallbackHandle);
            if (mPreZoomSplitState != null) {
                String nextActiveHandle = nextState.getActiveSessionHandle();
                if (nextState.isSplitMode()
                    || nextActiveHandle == null
                    || !mPreZoomSplitState.getPaneSessionHandles().contains(nextActiveHandle)) {
                    clearPaneZoomState();
                }
            }
            applySplitState(nextState, false);
        }

        int closedCount = 0;
        for (String h : toRemove) {
            TerminalSession ts = mTermuxService.getTerminalSessionForHandle(h);
            if (ts != null) {
                int removedIdx = mTermuxService.removeTermuxSession(ts);
                if (removedIdx >= 0) {
                    closedCount++;
                }
            }
        }

        if (closedCount > 0) {
            refreshSplitPaneHeaders();
            mTermuxTerminalSessionActivityClient.termuxSessionListNotifyUpdated();
        }
        return closedCount;
    }

    public void focusSplitPane(int slotIndex) {
        focusSplitPane(slotIndex, false);
    }

    public void focusSplitPane(int slotIndex, boolean allowNonInputFocus) {
        List<String> handles = mSplitState.getPaneSessionHandles();
        if (slotIndex < 0 || slotIndex >= handles.size()) return;
        if (!allowNonInputFocus && mTermuxService != null) {
            TerminalSession targetSession = mTermuxService.getTerminalSessionForHandle(handles.get(slotIndex));
            if (targetSession != null && !targetSession.isInputEnabled()) {
                return;
            }
        }
        if (slotIndex == mSplitState.getActiveSlotIndex()) {
            if (mTerminalView != null && mTerminalView.isInputEnabled() && !mTerminalView.hasFocus()) {
                mTerminalView.requestFocus();
            }
            return;
        }

        TerminalView previousView = mTerminalView;
        if (previousView != null) {
            if (previousView.isSelectingText()) {
                previousView.stopTextSelectionMode();
            }
            previousView.setTerminalCursorBlinkerState(false, true);
            if (previousView.mEmulator != null && previousView.isInputEnabled()) {
                previousView.mEmulator.sendFocusEvent(false);
            }
        }

        updateSplitState(new SplitPaneState(
            mSplitState.getPreset(),
            handles,
            slotIndex,
            mSplitState.getPrimaryRatio(),
            mSplitState.getSecondaryRatio()
        ));
        if (mSplitContainer != null) {
            mSplitContainer.setActiveSlot(slotIndex, buildSplitPaneTitles(handles));
            mTerminalView = mSplitContainer.getActiveTerminalView();
        }
        if (mTerminalView != null) {
            configureTerminalViewIfNeeded(mTerminalView);
            if (mTerminalView.isInputEnabled()) {
                mTerminalView.requestFocus();
                if (mTerminalView.mEmulator != null) {
                    mTerminalView.mEmulator.sendFocusEvent(mIsVisible);
                }
            }
        }
        if (mTermuxTerminalViewClient != null) {
            mTermuxTerminalViewClient.setTerminalCursorBlinkerState(mIsVisible);
        }
        if (mTermuxTerminalSessionActivityClient != null) {
            mTermuxTerminalSessionActivityClient.setCurrentStoredSession();
            mTermuxTerminalSessionActivityClient.updateBackgroundColor();
            mTermuxTerminalSessionActivityClient.termuxSessionListNotifyUpdated();
        }
    }

    public void requestCloseSplitPane(int slotIndex) {
        List<String> handles = mSplitState.getPaneSessionHandles();
        if (handles.size() <= 1) {
            closeSplitPane(slotIndex);
            return;
        }
        if (slotIndex < 0 || slotIndex >= handles.size()) return;
        String handle = handles.get(slotIndex);
        TerminalSession ts = mTermuxService != null ? mTermuxService.getTerminalSessionForHandle(handle) : null;
        if (ts == null
            || ts.isHeadlessMode()
            || mTerminalUiOverlayBridge == null
            || isFinishing()
            || isDestroyed()
            || mTermuxService.getTermuxSessionsSize() <= 1) {
            closeSplitPane(slotIndex);
            return;
        }
        int idx = mTermuxService.getIndexOfSession(ts);
        int sessionIndex = idx >= 0 ? idx + 1 : slotIndex + 1;
        String title = resolveSessionDisplayTitle(ts, sessionIndex);
        mTerminalUiOverlayBridge.showClosePaneOptions(slotIndex, handle, sessionIndex, title, ts.isRunning());
    }

    public void closeSplitPaneByHandle(@NonNull String sessionHandle, int fallbackSlotIndex) {
        int resolved = mSplitState.getPaneSessionHandles().indexOf(sessionHandle);
        closeSplitPane(resolved >= 0 ? resolved : fallbackSlotIndex);
    }

    public void closeSplitPaneAndKillSession(@NonNull String sessionHandle, int fallbackSlotIndex) {
        clearPaneZoomState();
        if (mTermuxService == null) {
            closeSplitPaneByHandle(sessionHandle, fallbackSlotIndex);
            return;
        }
        int closed = closeSessionsAndReflow(Collections.singletonList(sessionHandle));
        if (closed > 0) {
            if (mTerminalView != null && mTerminalView.isInputEnabled()) {
                mTerminalView.requestFocus();
            }
        } else {
            closeSplitPaneByHandle(sessionHandle, fallbackSlotIndex);
        }
    }

    public void closeSplitPane(int slotIndex) {
        clearPaneZoomState();
        List<String> handles = mSplitState.getPaneSessionHandles();
        if (handles.size() <= 1) {
            exitSplitMode();
            return;
        }
        if (slotIndex >= 0 && slotIndex < handles.size() && mTermuxService != null) {
            TerminalSession ts = mTermuxService.getTerminalSessionForHandle(handles.get(slotIndex));
            if (ts != null && ts.isHeadlessMode()) {
                closeSessionsAndReflow(Collections.singletonList(ts.mHandle));
                return;
            }
        }
        SplitPaneState nextState = SplitPaneLayoutEngine.closePane(mSplitState, slotIndex);
        applySplitState(nextState, true);
    }

    public void cycleSplitPane(boolean forward) {
        List<String> handles = mSplitState.getPaneSessionHandles();
        int count = handles.size();
        if (count <= 1) return;
        int current = mSplitState.getActiveSlotIndex();
        int step = forward ? 1 : -1;
        for (int offset = 1; offset <= count; offset++) {
            int candidate = Math.floorMod(current + step * offset, count);
            if (mTermuxService != null) {
                TerminalSession ts = mTermuxService.getTerminalSessionForHandle(handles.get(candidate));
                if (ts != null && !ts.isInputEnabled()) {
                    continue;
                }
            }
            focusSplitPane(candidate);
            return;
        }
    }

    public boolean isPaneZoomed() {
        return mPreZoomSplitState != null;
    }

    public boolean isSplitModeActive() {
        return mSplitState.isSplitMode();
    }

    private void setPreZoomSplitState(@Nullable SplitPaneState state) {
        mPreZoomSplitState = state;
        if (mTermuxService != null) {
            mTermuxService.setSavedPreZoomSplitPaneState(state);
        }
    }

    private void clearPaneZoomState() {
        setPreZoomSplitState(null);
        if (mSplitContainer != null) {
            mSplitContainer.setPaneZoomed(false);
        }
    }

    public void clearMediaPlaybackState(@Nullable String sessionHandle) {
        if (mSplitContainer != null && sessionHandle != null && !sessionHandle.isEmpty()) {
            mSplitContainer.clearMediaPlaybackState(sessionHandle);
        }
    }

    public void prunePreZoomSplitState(@Nullable String removedHandle) {
        if (removedHandle == null || removedHandle.isEmpty()) return;
        prunePreZoomSplitState(Collections.singleton(removedHandle));
    }

    private void prunePreZoomSplitState(@Nullable java.util.Set<String> removedHandles) {
        if (mPreZoomSplitState == null || removedHandles == null || removedHandles.isEmpty()) return;
        SplitPaneState previousPreZoom = mPreZoomSplitState;
        List<String> remaining = new ArrayList<>();
        for (String h : mPreZoomSplitState.getPaneSessionHandles()) {
            if (h != null && !h.isEmpty() && !removedHandles.contains(h)) {
                remaining.add(h);
            }
        }
        if (remaining.size() == mPreZoomSplitState.getPaneSessionHandles().size()) {
            return;
        }
        if (remaining.size() <= 1) {
            clearPaneZoomState();
            if (!mSplitState.isSplitMode() && mTermuxService != null) {
                mTermuxService.setSavedSplitPaneState(mSplitState);
            }
            return;
        }
        SplitLayoutPreset prevPreset = mPreZoomSplitState.getPreset();
        SplitLayoutPreset nextPreset = remaining.size() == prevPreset.getSlotCount()
            ? prevPreset
            : SplitLayoutPreset.downgradeForPaneCount(remaining.size(), prevPreset);
        String activeHandle = mPreZoomSplitState.getActiveSessionHandle();
        int nextActive = activeHandle != null ? remaining.indexOf(activeHandle) : -1;
        if (nextActive < 0) nextActive = 0;
        boolean keepRatios = nextPreset == prevPreset;
        setPreZoomSplitState(new SplitPaneState(
            nextPreset,
            remaining,
            nextActive,
            keepRatios ? mPreZoomSplitState.getPrimaryRatio() : Float.NaN,
            keepRatios ? mPreZoomSplitState.getSecondaryRatio() : Float.NaN
        ));
        if (!java.util.Objects.equals(previousPreZoom, mPreZoomSplitState)
            && !mSplitState.isSplitMode() && mTermuxService != null) {
            mTermuxService.setSavedSplitPaneState(mSplitState);
        }
    }

    public void togglePaneZoom(int slotIndex) {
        if (mPreZoomSplitState != null) {
            SplitPaneState restoreCandidate = mPreZoomSplitState;
            clearPaneZoomState();
            SplitPaneState validated = validateSplitCandidate(restoreCandidate);
            if (validated != null && validated.isSplitMode()) {
                applySplitState(validated, true);
            }
            return;
        }
        if (!mSplitState.isSplitMode()) return;
        List<String> handles = mSplitState.getPaneSessionHandles();
        if (handles.size() <= 1) return;
        int idx = Math.max(0, Math.min(slotIndex, handles.size() - 1));
        setPreZoomSplitState(mSplitState);
        if (mSplitContainer != null) {
            mSplitContainer.setPaneZoomed(true);
        }
        applySplitState(new SplitPaneState(SplitLayoutPreset.SINGLE, Collections.singletonList(handles.get(idx)), 0), true);
    }

    public void exitSplitMode() {
        clearPaneZoomState();
        String activeHandle = mSplitState.getActiveSessionHandle();
        if (activeHandle == null) {
            TerminalSession current = getCurrentSession();
            activeHandle = current != null ? current.mHandle : null;
        }
        if (activeHandle != null) {
            applySplitLayout(activeHandle, SplitLayoutPreset.SINGLE, 0);
        }
    }

    public void onSessionSelected(@NonNull TerminalSession session) {
        if (mTermuxTerminalSessionActivityClient == null || session.mHandle == null) return;
        if (mPreZoomSplitState != null && !mPreZoomSplitState.getPaneSessionHandles().contains(session.mHandle)) {
            clearPaneZoomState();
        }
        SplitPaneState baseState = mSplitState;
        SplitPaneState pendingPreZoom = null;
        if (baseState.getPaneSessionHandles().isEmpty()) {
            pendingPreZoom = mPendingPreZoomSplitState;
            SplitPaneState hydrated = resolveRestorableSplitStateCandidate();
            if (hydrated != null) {
                baseState = hydrated;
                mPendingSplitPreset = null;
                mPendingSplitHandles = null;
                mPendingSplitActiveSlot = 0;
                mPendingSplitPrimaryRatio = Float.NaN;
                mPendingSplitSecondaryRatio = Float.NaN;
                mPendingPreZoomSplitState = null;
            }
        }
        SplitPaneState nextState = SplitPaneLayoutEngine.selectSession(baseState, session.mHandle);
        applySplitState(nextState, false);
        if (pendingPreZoom != null || (!mSplitState.isSplitMode() && mPreZoomSplitState == null && mTermuxService != null && mTermuxService.getSavedPreZoomSplitPaneState() != null)) {
            restorePreZoomSplitStateIfValid(pendingPreZoom);
        }
    }

    public void onSessionRemovedFromService(@NonNull TerminalSession finishedSession, @Nullable TerminalSession fallbackSession) {
        if (finishedSession.mHandle == null) return;
        prunePreZoomSplitState(finishedSession.mHandle);
        clearMediaPlaybackState(finishedSession.mHandle);
        String fallbackHandle = fallbackSession != null ? fallbackSession.mHandle : null;
        if (!mSplitState.getPaneSessionHandles().contains(finishedSession.mHandle)) {
            if (mSplitState.getPaneSessionHandles().isEmpty() && fallbackHandle != null) {
                applySplitState(new SplitPaneState(SplitLayoutPreset.SINGLE, Collections.singletonList(fallbackHandle), 0), false);
            }
            return;
        }
        if (mPreZoomSplitState != null && (fallbackHandle == null || !mPreZoomSplitState.getPaneSessionHandles().contains(fallbackHandle))) {
            clearPaneZoomState();
        }
        SplitPaneState nextState = SplitPaneLayoutEngine.removeSession(mSplitState, finishedSession.mHandle, fallbackHandle);
        if (nextState.getPaneSessionHandles().isEmpty()) {
            updateSplitState(nextState);
            if (mSplitContainer != null) {
                mSplitContainer.releaseAllMediaPanes();
            }
            if (mTerminalView != null && mTerminalView.getCurrentSession() == finishedSession) {
                mTerminalView.attachSession(null);
            }
            return;
        }
        applySplitState(nextState, false);
    }

    public boolean isSplitPaneVisibleForSession(@Nullable TerminalSession session) {
        return session != null
            && mSplitContainer != null
            && mSplitState.isSplitMode()
            && mSplitContainer.isSessionVisible(session);
    }

    public void refreshSplitPaneHeaders() {
        if (mSplitContainer == null || !mSplitState.isSplitMode()) return;
        mSplitContainer.updatePaneHeaders(
            buildSplitPaneTitles(mSplitState.getPaneSessionHandles()),
            mSplitState.getActiveSlotIndex()
        );
    }

    private void mirrorBroadcastInput(@Nullable TerminalSession source, @Nullable String data, boolean altDown, int codePoint) {
        if (!mBroadcastInputEnabled || !isSplitModeActive() || mTermuxService == null || source == null) return;
        for (String handle : mSplitState.getPaneSessionHandles()) {
            if (handle.equals(source.mHandle)) continue;
            TerminalSession peer = mTermuxService.getTerminalSessionForHandle(handle);
            if (peer != null && peer.isRunning() && peer.isInputEnabled()) {
                if (data != null) {
                    peer.write(data);
                } else {
                    peer.writeCodePoint(altDown, codePoint);
                }
            }
        }
    }

    public boolean isBroadcastInputEnabled() {
        return mBroadcastInputEnabled;
    }

    public void setBroadcastInputEnabled(boolean enabled) {
        if (enabled && !isSplitModeActive()) {
            mBroadcastInputEnabled = false;
            com.termux.shared.ui.TermuxToastBus.show(
                getString(R.string.msg_broadcast_requires_split),
                false,
                com.termux.shared.ui.ToastTone.INFO
            );
            syncBroadcastOverlay();
            return;
        }
        mBroadcastInputEnabled = enabled;
        syncBroadcastOverlay();
        com.termux.shared.ui.TermuxToastBus.show(
            enabled
                ? getString(R.string.msg_broadcast_on, countBroadcastInputPanes())
                : getString(R.string.msg_broadcast_off),
            false,
            com.termux.shared.ui.ToastTone.INFO
        );
    }

    public boolean toggleBroadcastInput() {
        setBroadcastInputEnabled(!mBroadcastInputEnabled);
        return mBroadcastInputEnabled;
    }

    private int countBroadcastInputPanes() {
        if (!isSplitModeActive() || mTermuxService == null) return 0;
        int count = 0;
        for (String handle : mSplitState.getPaneSessionHandles()) {
            TerminalSession ts = mTermuxService.getTerminalSessionForHandle(handle);
            if (ts != null && ts.isInputEnabled()) count++;
        }
        return count;
    }

    private void syncBroadcastOverlay() {
        if (mBroadcastInputEnabled && !isSplitModeActive()) {
            mBroadcastInputEnabled = false;
        }
        if (mTerminalUiOverlayBridge != null) {
            mTerminalUiOverlayBridge.setBroadcastInputActive(mBroadcastInputEnabled, countBroadcastInputPanes());
        }
    }

    private void updateSplitState(@NonNull SplitPaneState newState) {
        mSplitState = newState;
        if (!newState.isSplitMode() && mBroadcastInputEnabled) {
            mBroadcastInputEnabled = false;
        }
        if (mTerminalUiOverlayBridge != null) {
            mTerminalUiOverlayBridge.setBroadcastInputActive(mBroadcastInputEnabled, countBroadcastInputPanes());
        }
        if (mTermuxService != null) {
            mTermuxService.setSavedSplitPaneState(newState);
        } else if (mPreferences != null) {
            SplitPaneState prefState = (!newState.isSplitMode() && mPreZoomSplitState != null && mPreZoomSplitState.isSplitMode())
                ? mPreZoomSplitState : newState;
            mPreferences.setSplitPaneState(prefState.isSplitMode() ? SplitPaneLayoutEngine.serializeState(prefState) : null);
        }
    }

    @NonNull
    private SplitPaneState resolveSplitStateForPersistence() {
        if (!mSplitState.getPaneSessionHandles().isEmpty()) {
            return mSplitState;
        }
        if (mPendingSplitPreset != null && mPendingSplitHandles != null && !mPendingSplitHandles.isEmpty()) {
            return new SplitPaneState(
                mPendingSplitPreset,
                new ArrayList<>(mPendingSplitHandles),
                mPendingSplitActiveSlot,
                mPendingSplitPrimaryRatio,
                mPendingSplitSecondaryRatio
            );
        }
        if (mTermuxService != null) {
            SplitPaneState serviceState = mTermuxService.getSavedSplitPaneState();
            if (serviceState != null && !serviceState.getPaneSessionHandles().isEmpty()) {
                return serviceState;
            }
        }
        if (mPreferences != null) {
            SplitPaneState persisted = SplitPaneLayoutEngine.deserializeState(mPreferences.getSplitPaneState());
            if (persisted != null && !persisted.getPaneSessionHandles().isEmpty()) {
                return persisted;
            }
        }
        return mSplitState;
    }

    public boolean reconcileSplitStateOnStart() {
        if (mTermuxService == null) return false;
        List<String> handles = mSplitState.getPaneSessionHandles();
        if (handles.isEmpty()) {
            return restoreSavedSplitStateIfValid();
        }

        SplitPaneState serviceState = mTermuxService.getSavedSplitPaneState();
        if (serviceState != null && !serviceState.getPaneSessionHandles().isEmpty() && !serviceState.equals(mSplitState)) {
            if (applyRestoredSplitCandidate(serviceState)) {
                restorePreZoomSplitStateIfValid(null);
                return true;
            }
        }

        TerminalSession current = getCurrentSession();
        boolean allValid = current != null && mTermuxService.getIndexOfSession(current) >= 0;
        if (allValid) {
            for (int i = 0; i < handles.size(); i++) {
                String handle = handles.get(i);
                if (handle == null || mTermuxService.getTerminalSessionForHandle(handle) == null) {
                    allValid = false;
                    break;
                }
            }
        }
        if (allValid && mSplitContainer != null) {
            if (mSplitContainer.getCurrentPreset() != mSplitState.getPreset()
                || mSplitContainer.getVisibleTerminalViews().size() != handles.size()) {
                allValid = false;
            }
        }

        if (allValid) {
            refreshSplitPaneHeaders();
            restorePreZoomSplitStateIfValid(null);
            return true;
        }
        if (applyRestoredSplitCandidate(mSplitState)) {
            restorePreZoomSplitStateIfValid(null);
            return true;
        }
        return restoreSavedSplitStateIfValid();
    }

    @Nullable
    private SplitPaneState validateSplitCandidate(@Nullable SplitPaneState candidate) {
        if (candidate == null || mTermuxService == null || candidate.getPaneSessionHandles().isEmpty()) {
            return null;
        }
        java.util.HashSet<String> liveHandles = new java.util.HashSet<>();
        for (String h : candidate.getPaneSessionHandles()) {
            if (h != null && mTermuxService.getTerminalSessionForHandle(h) != null) {
                liveHandles.add(h);
            }
        }
        return SplitPaneLayoutEngine.restoreValidState(candidate, liveHandles);
    }

    @Nullable
    private SplitPaneState resolveRestorableSplitStateCandidate() {
        if (mTermuxService == null) return null;
        SplitPaneState validated = validateSplitCandidate(mTermuxService.getSavedSplitPaneState());
        if (validated != null) return validated;
        if (mPendingSplitPreset != null && mPendingSplitHandles != null && !mPendingSplitHandles.isEmpty()) {
            validated = validateSplitCandidate(new SplitPaneState(
                mPendingSplitPreset,
                mPendingSplitHandles,
                mPendingSplitActiveSlot,
                mPendingSplitPrimaryRatio,
                mPendingSplitSecondaryRatio
            ));
            if (validated != null) return validated;
        }
        if (mPreferences != null) {
            return validateSplitCandidate(SplitPaneLayoutEngine.deserializeState(mPreferences.getSplitPaneState()));
        }
        return null;
    }

    private boolean restoreSavedSplitStateIfValid() {
        if (mTermuxService == null) {
            return false;
        }
        SplitLayoutPreset pendingPreset = mPendingSplitPreset;
        ArrayList<String> pendingHandles = mPendingSplitHandles;
        int pendingActiveSlot = mPendingSplitActiveSlot;
        float pendingPrimaryRatio = mPendingSplitPrimaryRatio;
        float pendingSecondaryRatio = mPendingSplitSecondaryRatio;
        SplitPaneState pendingPreZoom = mPendingPreZoomSplitState;
        mPendingSplitPreset = null;
        mPendingSplitHandles = null;
        mPendingSplitActiveSlot = 0;
        mPendingSplitPrimaryRatio = Float.NaN;
        mPendingSplitSecondaryRatio = Float.NaN;
        mPendingPreZoomSplitState = null;

        if (applyRestoredSplitCandidate(mTermuxService.getSavedSplitPaneState())) {
            restorePreZoomSplitStateIfValid(pendingPreZoom);
            Logger.logDebug(LOG_TAG, "Restored split pane state from TermuxService");
            return true;
        }
        if (pendingPreset != null && pendingHandles != null && !pendingHandles.isEmpty()) {
            if (applyRestoredSplitCandidate(new SplitPaneState(
                pendingPreset,
                pendingHandles,
                pendingActiveSlot,
                pendingPrimaryRatio,
                pendingSecondaryRatio
            ))) {
                restorePreZoomSplitStateIfValid(pendingPreZoom);
                Logger.logDebug(LOG_TAG, "Restored split pane state from savedInstanceState");
                return true;
            }
        }
        if (mPreferences != null) {
            SplitPaneState persisted = SplitPaneLayoutEngine.deserializeState(mPreferences.getSplitPaneState());
            if (applyRestoredSplitCandidate(persisted)) {
                restorePreZoomSplitStateIfValid(pendingPreZoom);
                Logger.logDebug(LOG_TAG, "Restored split pane state from preferences");
                return true;
            }
            if (persisted != null) {
                mPreferences.setSplitPaneState(null);
            }
        }
        if (mTermuxService.getSavedSplitPaneState() != null) {
            mTermuxService.setSavedSplitPaneState(null);
        }
        clearPaneZoomState();
        return false;
    }

    private void restorePreZoomSplitStateIfValid(@Nullable SplitPaneState pendingPreZoom) {
        if (mSplitState.isSplitMode()) {
            clearPaneZoomState();
            return;
        }
        SplitPaneState previousPreZoom = mPreZoomSplitState;
        SplitPaneState servicePreZoom = mTermuxService != null ? mTermuxService.getSavedPreZoomSplitPaneState() : null;
        SplitPaneState candidate = servicePreZoom != null ? servicePreZoom : pendingPreZoom;
        SplitPaneState validated = validateSplitCandidate(candidate);
        String activeHandle = mSplitState.getActiveSessionHandle();
        if (validated != null && validated.isSplitMode()
            && (activeHandle == null || validated.getPaneSessionHandles().contains(activeHandle))) {
            setPreZoomSplitState(validated);
            if (mSplitContainer != null) {
                mSplitContainer.setPaneZoomed(true);
            }
        } else {
            clearPaneZoomState();
        }
        if (mTermuxService != null
            && (!java.util.Objects.equals(previousPreZoom, mPreZoomSplitState)
                || !java.util.Objects.equals(servicePreZoom, mPreZoomSplitState))) {
            mTermuxService.setSavedSplitPaneState(mSplitState);
        }
    }

    private boolean applyRestoredSplitCandidate(@Nullable SplitPaneState candidate) {
        SplitPaneState restored = validateSplitCandidate(candidate);
        if (restored == null) return false;
        applySplitState(restored, false);
        return true;
    }

    private void applySplitState(@NonNull SplitPaneState targetState, boolean focusActive) {
        if (mTermuxService == null || mTermuxTerminalSessionActivityClient == null) return;

        TerminalView previousActiveView = mTerminalView;
        TerminalSession previousActiveSession = getCurrentSession();
        boolean hadTerminalFocus = hasAnyTerminalPaneFocus();

        List<TerminalSession> sessions = new ArrayList<>();
        List<String> validHandles = new ArrayList<>();
        for (String handle : targetState.getPaneSessionHandles()) {
            TerminalSession ts = mTermuxService.getTerminalSessionForHandle(handle);
            if (ts != null) {
                sessions.add(ts);
                validHandles.add(handle);
            }
        }
        if (sessions.isEmpty()) return;

        int clampedActive = Math.max(0, Math.min(targetState.getActiveSlotIndex(), sessions.size() - 1));
        if (sessions.size() > 1 && !sessions.get(clampedActive).isInputEnabled()) {
            int fallbackSlot = -1;
            if (previousActiveSession != null && previousActiveSession.isInputEnabled()) {
                fallbackSlot = sessions.indexOf(previousActiveSession);
            }
            if (fallbackSlot < 0) {
                for (int i = 0; i < sessions.size(); i++) {
                    if (sessions.get(i).isInputEnabled()) {
                        fallbackSlot = i;
                        break;
                    }
                }
            }
            if (fallbackSlot >= 0) {
                clampedActive = fallbackSlot;
            }
        }
        SplitLayoutPreset effectivePreset = sessions.size() <= 1
            ? SplitLayoutPreset.SINGLE
            : (targetState.getPreset().getSlotCount() == sessions.size()
                ? targetState.getPreset()
                : SplitLayoutPreset.downgradeForPaneCount(sessions.size(), targetState.getPreset()));

        boolean samePreset = effectivePreset == targetState.getPreset();
        float pRatio = samePreset ? targetState.getPrimaryRatio() : Float.NaN;
        float sRatio = samePreset ? targetState.getSecondaryRatio() : Float.NaN;
        updateSplitState(new SplitPaneState(effectivePreset, validHandles, clampedActive, pRatio, sRatio));
        List<String> titles = buildSplitPaneTitles(validHandles);

        if (mSplitContainer != null) {
            List<TerminalView> views = mSplitContainer.applyLayout(effectivePreset, sessions, clampedActive, titles);
            if (!Float.isNaN(pRatio) || !Float.isNaN(sRatio)) {
                mSplitContainer.setDividerRatios(pRatio, sRatio);
            }
            for (int i = 0; i < views.size() && i < sessions.size(); i++) {
                TerminalView view = views.get(i);
                TerminalSession session = sessions.get(i);
                session.updateTerminalSessionClient(mTermuxTerminalSessionActivityClient);
                configureTerminalViewIfNeeded(view);
                view.attachSession(session);
                view.setInputEnabled(session.isInputEnabled());
            }
            mTerminalView = mSplitContainer.getActiveTerminalView();
        } else if (mTerminalView != null) {
            TerminalSession activeSession = sessions.get(clampedActive);
            activeSession.updateTerminalSessionClient(mTermuxTerminalSessionActivityClient);
            mTerminalView.attachSession(activeSession);
            mTerminalView.setInputEnabled(activeSession.isInputEnabled());
        }

        if (mTerminalView != null && mTerminalView.isInputEnabled()
            && (focusActive || hadTerminalFocus || (previousActiveSession == null && mIsVisible))) {
            mTerminalView.requestFocus();
        }

        boolean activeSessionChanged = (sessions.get(clampedActive) != previousActiveSession);
        if (previousActiveView != null && previousActiveView.isSelectingText()
            && (previousActiveView != mTerminalView || activeSessionChanged)) {
            previousActiveView.stopTextSelectionMode();
        }
        mTermuxTerminalSessionActivityClient.afterSplitLayoutApplied(sessions.get(clampedActive), activeSessionChanged);
        if (mTermuxTerminalViewClient != null) {
            mTermuxTerminalViewClient.setTerminalCursorBlinkerState(mIsVisible);
        }
    }

    public void refreshMediaPanes() {
        if (mSplitContainer == null || mTermuxService == null) return;
        List<TerminalSession> sessions = new ArrayList<>();
        for (String handle : mSplitState.getPaneSessionHandles()) {
            TerminalSession ts = mTermuxService.getTerminalSessionForHandle(handle);
            if (ts != null) {
                sessions.add(ts);
            }
        }
        mSplitContainer.syncMediaPanes(sessions);
    }

    private void configureTerminalViewIfNeeded(@NonNull TerminalView view) {
        if (!mConfiguredTerminalViews.contains(view)) {
            configureTerminalView(view);
        }
    }

    private List<String> buildSplitPaneTitles(@NonNull List<String> handles) {
        List<String> titles = new ArrayList<>(handles.size());
        for (int i = 0; i < handles.size(); i++) {
            TerminalSession ts = mTermuxService != null ? mTermuxService.getTerminalSessionForHandle(handles.get(i)) : null;
            int idx = ts != null && mTermuxService != null ? mTermuxService.getIndexOfSession(ts) + 1 : (i + 1);
            titles.add(resolveSessionDisplayTitle(ts, Math.max(1, idx)));
        }
        return titles;
    }

    private String resolveSessionDisplayTitle(@Nullable TerminalSession session, int fallbackIndex) {
        if (session == null) return getString(R.string.session_default_title, fallbackIndex);
        String explicitTitle = session.getExplicitTitle();
        if (explicitTitle != null) {
            String trimmed = explicitTitle.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        if (session.mSessionName != null) {
            String trimmed = session.mSessionName.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        String title = session.getTitle();
        if (title != null) {
            String trimmed = title.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        return getString(R.string.session_default_title, fallbackIndex);
    }

    public TermuxAppSharedPreferences getPreferences() {
        return mPreferences;
    }

    public TermuxAppSharedProperties getProperties() {
        return mProperties;
    }




    public static void updateTermuxActivityStyling(Context context, boolean recreateActivity) {
        // Make sure that terminal styling is always applied.
        Intent stylingIntent = new Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        stylingIntent.setPackage(context.getPackageName());
        stylingIntent.putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, recreateActivity);
        context.sendBroadcast(stylingIntent);
    }

    private void registerTermuxActivityBroadcastReceiver() {
        if (mIsBroadcastReceiverRegistered) return;
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(mTermuxActivityBroadcastReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(mTermuxActivityBroadcastReceiver, intentFilter);
        }
        mIsBroadcastReceiverRegistered = true;
    }

    private void unregisterTermuxActivityBroadcastReceiver() {
        if (!mIsBroadcastReceiverRegistered) return;
        mIsBroadcastReceiverRegistered = false;
        try {
            unregisterReceiver(mTermuxActivityBroadcastReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void fixTermuxActivityBroadcastReceiverIntent(Intent intent) {
        if (intent == null) return;

        String extraReloadStyle = intent.getStringExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
        if ("storage".equals(extraReloadStyle)) {
            intent.removeExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
            intent.setAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);
        }
    }

    class TermuxActivityBroadcastReceiver extends BroadcastReceiver {
        @SuppressWarnings("deprecation")
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;

            if (mIsVisible) {
                fixTermuxActivityBroadcastReceiverIntent(intent);
                String action = intent.getAction();
                if (action == null) return;

                switch (action) {
                    case TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH:
                        Logger.logDebug(LOG_TAG, "Received intent to notify app crash");
                        TermuxCrashUtils.notifyAppCrashFromCrashLogFile(context, LOG_TAG);
                        return;
                    case TERMUX_ACTIVITY.ACTION_RELOAD_STYLE:
                        Logger.logDebug(LOG_TAG, "Received intent to reload styling");
                        String styleTarget = intent.getStringExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
                        boolean isStyleTargetOnly = TermuxStylingManager.STYLE_TARGET_COLORS.equals(styleTarget)
                            || TermuxStylingManager.STYLE_TARGET_FONT.equals(styleTarget)
                            || TermuxStylingManager.STYLE_TARGET_EXTRA_KEYS.equals(styleTarget)
                            || TermuxStylingManager.STYLE_TARGET_BACKGROUND.equals(styleTarget);
                        boolean recreate = intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, !isStyleTargetOnly);

                        if (!recreate && mTermuxTerminalSessionActivityClient != null) {
                            if (TermuxStylingManager.STYLE_TARGET_COLORS.equals(styleTarget)) {
                                mTermuxTerminalSessionActivityClient.reloadColors();
                                mAppliedColorGeneration = TermuxStylingManager.getColorGeneration();
                                return;
                            }
                            if (TermuxStylingManager.STYLE_TARGET_FONT.equals(styleTarget)) {
                                mTermuxTerminalSessionActivityClient.reloadFont(true);
                                mAppliedFontGeneration = TermuxStylingManager.getFontGeneration();
                                return;
                            }
                            if (TermuxStylingManager.STYLE_TARGET_EXTRA_KEYS.equals(styleTarget)) {
                                reloadExtraKeys();
                                return;
                            }
                            if (TermuxStylingManager.STYLE_TARGET_BACKGROUND.equals(styleTarget)) {
                                long latestBgImgGen = TermuxStylingManager.getBackgroundImageGeneration();
                                boolean imageChanged = latestBgImgGen != mAppliedBackgroundImageGeneration;
                                reloadTerminalBackground(imageChanged);
                                mAppliedBackgroundGeneration = TermuxStylingManager.getBackgroundGeneration();
                                mAppliedBackgroundImageGeneration = latestBgImgGen;
                                return;
                            }
                        }

                        reloadActivityStyling(recreate);
                        mAppliedColorGeneration = TermuxStylingManager.getColorGeneration();
                        mAppliedFontGeneration = TermuxStylingManager.getFontGeneration();
                        mAppliedExtraKeysGeneration = TermuxStylingManager.getExtraKeysGeneration();
                        mAppliedBackgroundGeneration = TermuxStylingManager.getBackgroundGeneration();
                        mAppliedBackgroundImageGeneration = TermuxStylingManager.getBackgroundImageGeneration();
                        return;
                    case TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS:
                        Logger.logDebug(LOG_TAG, "Received intent to request storage permissions");
                        requestStoragePermission(false);
                        return;
                    default:
                }
            }
        }
    }

    private void reloadActivityStyling(boolean recreateActivity) {
        if (mProperties != null) {
            reloadProperties();
            TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());
        }

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        if (recreateActivity) {
            Logger.logDebug(LOG_TAG, "Recreating activity");
            TermuxActivity.this.recreate();
            return;
        }

        if (mProperties != null) {
            applyFullscreenMode(mProperties.isUsingFullScreen());
            if (mTermuxTerminalExtraKeys != null) {
                mTermuxTerminalExtraKeys.setExtraKeys();
            }

            setTerminalToolbarHeight();

            if (mExtraKeysView != null && mTermuxTerminalExtraKeys != null) {
                mExtraKeysView.setButtonTextAllCaps(mProperties.shouldExtraKeysTextBeAllCaps());
                mExtraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(), mTerminalToolbarDefaultHeight);
            }
            syncToolbarWithTerminalColors();
        }

        setMargins();
        setupDrawerLayout();
        setTerminalToolbarHeight();

        if (mTermuxTerminalSessionActivityClient != null) {
            mTermuxTerminalSessionActivityClient.onReloadActivityStyling();
            mTermuxTerminalSessionActivityClient.syncBellBehaviour();
        }
        reloadTerminalBackground(true);

        applyRuntimePropertiesToSessions(true);

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadActivityStyling();

        restartTerminalInput();
        mAppliedPropertiesGeneration = TermuxStylingManager.getPropertiesGeneration();
    }



    public static void startTermuxActivity(@NonNull final Context context) {
        ActivityUtils.startActivity(context, newInstance(context));
    }

    public static Intent newInstance(@NonNull final Context context) {
        Intent intent = new Intent(context, TermuxActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

}
