package com.termux.shared.termux.extrakeys;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import java.util.Map;
import java.util.HashMap;
import java.util.stream.Collectors;

import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.widget.GridLayout;
import android.widget.PopupWindow;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.view.ContextThemeWrapper;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.termux.shared.R;
import com.termux.shared.termux.terminal.io.TerminalExtraKeys;
import com.termux.shared.theme.NightMode;
import com.termux.shared.theme.ThemeUtils;

/**
 * A {@link View} showing extra keys (such as Escape, Ctrl, Alt) not normally available on an Android soft
 * keyboards.
 *
 * To use it, add following to a layout file and import it in your activity layout file or inflate
 * it with a {@link androidx.viewpager.widget.ViewPager}.:
 * {@code
 * <?xml version="1.0" encoding="utf-8"?>
 * <com.termux.shared.termux.extrakeys.ExtraKeysView xmlns:android="http://schemas.android.com/apk/res/android"
 *     android:id="@+id/extra_keys"
 *     style="?android:attr/buttonBarStyle"
 *     android:layout_width="match_parent"
 *     android:layout_height="match_parent"
 *     android:layout_alignParentBottom="true"
 *     android:orientation="horizontal" />
 * }
 *
 * Then in your activity, get its reference by a call to {@link android.app.Activity#findViewById(int)}
 * or {@link LayoutInflater#inflate(int, ViewGroup)} if using {@link androidx.viewpager.widget.ViewPager}.
 * Then call {@link #setExtraKeysViewClient(IExtraKeysView)} and pass it the implementation of
 * {@link IExtraKeysView} so that you can receive callbacks. You can also override other values set
 * in {@link ExtraKeysView#ExtraKeysView(Context, AttributeSet)} by calling the respective functions.
 * If you extend {@link ExtraKeysView}, you can also set them in the constructor, but do call super().
 *
 * After this you will have to make a call to {@link ExtraKeysView#reload(ExtraKeysInfo, float) and pass
 * it the {@link ExtraKeysInfo} to load and display the extra keys. Read its class javadocs for more
 * info on how to create it.
 *
 * Termux app defines the view in res/layout/view_terminal_toolbar_extra_keys and
 * inflates it in TerminalToolbarViewPager.instantiateItem() and sets the {@link ExtraKeysView} client
 * and calls {@link ExtraKeysView#reload(ExtraKeysInfo).
 * The {@link ExtraKeysInfo} is created by TermuxAppSharedProperties.setExtraKeys().
 * Then its got and the view height is adjusted in TermuxActivity.setTerminalToolbarHeight().
 * The client used is TermuxTerminalExtraKeys, which extends
 * {@link TerminalExtraKeys } to handle Termux app specific logic and
 * leave the rest to the super class.
 */
public final class ExtraKeysView extends GridLayout {

    /** The client for the {@link ExtraKeysView}. */
    public interface IExtraKeysView {

        /**
         * This is called by {@link ExtraKeysView} when a button is clicked. This is also called
         * for {@link #mRepetitiveKeys} and {@link ExtraKeyButton} that have a popup set.
         * However, this is not called for {@link #mSpecialButtons}, whose state can instead be read
         * via a call to {@link #readSpecialButton(SpecialButton, boolean)}.
         *
         * @param view The view that was clicked.
         * @param buttonInfo The {@link ExtraKeyButton} for the button that was clicked.
         *                   The button may be a {@link ExtraKeyButton#KEY_MACRO} set which can be
         *                   checked with a call to {@link ExtraKeyButton#isMacro()}.
         * @param button The {@link MaterialButton} that was clicked.
         */
        void onExtraKeyButtonClick(View view, ExtraKeyButton buttonInfo, MaterialButton button);

        /**
         * This is called by {@link ExtraKeysView} when a button is clicked so that the client
         * can perform any hepatic feedback. This is only called in the {@link MaterialButton.OnClickListener}
         * and not for every repeat. Its also called for {@link #mSpecialButtons}.
         *
         * @param view The view that was clicked.
         * @param buttonInfo The {@link ExtraKeyButton} for the button that was clicked.
         * @param button The {@link MaterialButton} that was clicked.
         * @return Return {@code true} if the client handled the feedback, otherwise {@code false}
         * so that {@link ExtraKeysView#performExtraKeyButtonHapticFeedback(View, ExtraKeyButton, MaterialButton)}
         * can handle it depending on system settings.
         */
        boolean performExtraKeyButtonHapticFeedback(View view, ExtraKeyButton buttonInfo, MaterialButton button);

    }


    /** Defines the default value for {@link #mButtonTextColor} defined by current theme. */
    public static final int ATTR_BUTTON_TEXT_COLOR = R.attr.extraKeysButtonTextColor;
    /** Defines the default value for {@link #mButtonActiveTextColor} defined by current theme. */
    public static final int ATTR_BUTTON_ACTIVE_TEXT_COLOR = R.attr.extraKeysButtonActiveTextColor;
    /** Defines the default value for {@link #mButtonBackgroundColor} defined by current theme. */
    public static final int ATTR_BUTTON_BACKGROUND_COLOR = R.attr.extraKeysButtonBackgroundColor;
    /** Defines the default value for {@link #mButtonActiveBackgroundColor} defined by current theme. */
    public static final int ATTR_BUTTON_ACTIVE_BACKGROUND_COLOR = R.attr.extraKeysButtonActiveBackgroundColor;

    /** Defines the default fallback value for {@link #mButtonTextColor} if {@link #ATTR_BUTTON_TEXT_COLOR} is undefined. */
    public static final int DEFAULT_BUTTON_TEXT_COLOR = 0xFFFFFFFF;
    /** Defines the default fallback value for {@link #mButtonActiveTextColor} if {@link #ATTR_BUTTON_ACTIVE_TEXT_COLOR} is undefined. */
    public static final int DEFAULT_BUTTON_ACTIVE_TEXT_COLOR = 0xFF80DEEA;
    /** Defines the default fallback value for {@link #mButtonBackgroundColor} if {@link #ATTR_BUTTON_BACKGROUND_COLOR} is undefined. */
    public static final int DEFAULT_BUTTON_BACKGROUND_COLOR = 0x00000000;
    /** Defines the default fallback value for {@link #mButtonActiveBackgroundColor} if {@link #ATTR_BUTTON_ACTIVE_BACKGROUND_COLOR} is undefined. */
    public static final int DEFAULT_BUTTON_ACTIVE_BACKGROUND_COLOR = 0xFF7F7F7F;



    /** Defines the minimum allowed duration in milliseconds for {@link #mLongPressTimeout}. */
    public static final int MIN_LONG_PRESS_DURATION = 200;
    /** Defines the maximum allowed duration in milliseconds for {@link #mLongPressTimeout}. */
    public static final int MAX_LONG_PRESS_DURATION = 3000;
    /** Defines the fallback duration in milliseconds for {@link #mLongPressTimeout}. */
    public static final int FALLBACK_LONG_PRESS_DURATION = 400;

    /** Defines the minimum allowed duration in milliseconds for {@link #mLongPressRepeatDelay}. */
    public static final int MIN_LONG_PRESS__REPEAT_DELAY = 5;
    /** Defines the maximum allowed duration in milliseconds for {@link #mLongPressRepeatDelay}. */
    public static final int MAX_LONG_PRESS__REPEAT_DELAY = 2000;
    /** Defines the default duration in milliseconds for {@link #mLongPressRepeatDelay}. */
    public static final int DEFAULT_LONG_PRESS_REPEAT_DELAY = 80;



    /** The implementation of the {@link IExtraKeysView} that acts as a client for the {@link ExtraKeysView}. */
    protected IExtraKeysView mExtraKeysViewClient;

    /** The map for the {@link SpecialButton} and their {@link SpecialButtonState}. Defaults to
     * the one returned by {@link #getDefaultSpecialButtons(ExtraKeysView)}. */
    protected Map<SpecialButton, SpecialButtonState> mSpecialButtons;

    /** The keys for the {@link SpecialButton} added to {@link #mSpecialButtons}. This is automatically
     * set when the call to {@link #setSpecialButtons(Map)} is made. */
    protected Set<String> mSpecialButtonsKeys;


    /**
     * The list of keys for which auto repeat of key should be triggered if its extra keys button
     * is long pressed. This is done by calling {@link IExtraKeysView#onExtraKeyButtonClick(View, ExtraKeyButton, MaterialButton)}
     * every {@link #mLongPressRepeatDelay} seconds after {@link #mLongPressTimeout} has passed.
     * The default keys are defined by {@link ExtraKeysConstants#PRIMARY_REPETITIVE_KEYS}.
     */
    protected List<String> mRepetitiveKeys;


    /** The text color for the extra keys button. Defaults to {@link #DEFAULT_BUTTON_TEXT_COLOR}. */
    protected int mButtonTextColor;
    /** The text color for the extra keys button when its active.
     * Defaults to {@link #DEFAULT_BUTTON_ACTIVE_TEXT_COLOR}. */
    protected int mButtonActiveTextColor;
    /** The background color for the extra keys button. Defaults to {@link #DEFAULT_BUTTON_BACKGROUND_COLOR}. */
    protected int mButtonBackgroundColor;
    /** The background color for the extra keys button when its active. Defaults to
     * {@link #DEFAULT_BUTTON_ACTIVE_BACKGROUND_COLOR}. */
    protected int mButtonActiveBackgroundColor;

    /** Defines whether text for the extra keys button should be all capitalized automatically. */
    protected boolean mButtonTextAllCaps = true;


    /**
     * Defines the duration in milliseconds before a press turns into a long press. The default
     * duration used is the one returned by a call to {@link ViewConfiguration#getLongPressTimeout()}
     * which will return the system defined duration which can be changed in accessibility settings.
     * The duration must be in between {@link #MIN_LONG_PRESS_DURATION} and {@link #MAX_LONG_PRESS_DURATION},
     * otherwise {@link #FALLBACK_LONG_PRESS_DURATION} is used.
     */
    protected int mLongPressTimeout;

    /**
     * Defines the duration in milliseconds for the delay between trigger of each repeat of
     * {@link #mRepetitiveKeys}. The default value is defined by {@link #DEFAULT_LONG_PRESS_REPEAT_DELAY}.
     * The duration must be in between {@link #MIN_LONG_PRESS__REPEAT_DELAY} and
     * {@link #MAX_LONG_PRESS__REPEAT_DELAY}, otherwise {@link #DEFAULT_LONG_PRESS_REPEAT_DELAY} is used.
     */
    protected int mLongPressRepeatDelay;


    /** The popup window shown if {@link ExtraKeyButton#getPopup()} returns a {@code non-null} value
     * and a swipe up action is done on an extra key. */
    protected PopupWindow mPopupWindow;

    protected Handler mHandler;
    private Runnable mRepetitiveKeyRunnable;
    protected SpecialButtonsLongHoldRunnable mSpecialButtonsLongHoldRunnable;
    protected int mLongPressCount;


    protected int mContainerBackgroundColor;
    protected int mButtonRippleColor;
    private int mFixedToolbarHeightPx = 0;
    private boolean mHasAppliedTerminalPalette = false;
    private int mLastTerminalBg = 0;
    private int mLastTerminalFg = 0;
    private int mLastTerminalCursor = 0;
    private final Typeface mButtonTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private ColorStateList mButtonTextTintList;
    private ColorStateList mNormalBgTintList;
    private ColorStateList mActiveBgTintList;
    private ColorStateList mRippleTintList;
    private int mActiveTouchPointerId = MotionEvent.INVALID_POINTER_ID;
    private View mActiveTouchView = null;
    private boolean mVerticalPopupLocked = false;

    public void setFixedToolbarHeightPx(int heightPx) {
        int clamped = Math.max(0, heightPx);
        if (mFixedToolbarHeightPx != clamped) {
            mFixedToolbarHeightPx = clamped;
            requestLayout();
        }
    }

    /** Callback notified when a popup-enabled Extra Key locks horizontal parent swipes during vertical swipe-up. */
    public interface OnVerticalPopupLockListener {
        void onVerticalPopupLockChanged(boolean locked);
    }

    @Nullable
    private OnVerticalPopupLockListener mOnVerticalPopupLockListener;

    public void setOnVerticalPopupLockListener(@Nullable OnVerticalPopupLockListener listener) {
        mOnVerticalPopupLockListener = listener;
    }

    /**
     * Computes terminal-synchronized Extra Keys & Composer colors purely from terminal palette
     * colors without Android framework dependencies.
     *
     * @return int[6] = { containerBg, buttonBg, buttonText, buttonActiveBg, buttonActiveText, rippleColor }
     */
    public static int[] computeToolbarPalette(int terminalBg, int terminalFg, int terminalCursor) {
        int bg = 0xFF000000 | terminalBg;
        int fg = 0xFF000000 | terminalFg;
        double bgLum = relativeLuminance(bg);
        boolean isDark = bgLum < 0.45d;

        int buttonBg = isDark
            ? blendOpaqueRgb(bg, 0xFFFFFFFF, 0.11f)
            : blendOpaqueRgb(bg, 0xFF000000, 0.09f);

        int fallbackText = isDark ? 0xFFECEFF4 : 0xFF181C20;
        int buttonText = contrastRatio(fg, buttonBg) >= 3.2d ? fg : fallbackText;

        int buttonActiveBg = blendOpaqueRgb(bg, buttonText, 0.78f);
        int buttonActiveText;
        if (contrastRatio(bg, buttonActiveBg) >= 4.5d) {
            buttonActiveText = bg;
        } else {
            int altWhite = 0xFFFFFFFF;
            int altBlack = 0xFF111316;
            buttonActiveText = contrastRatio(altWhite, buttonActiveBg) >= contrastRatio(altBlack, buttonActiveBg)
                ? altWhite
                : altBlack;
        }

        int rippleColor = (buttonText & 0x00FFFFFF) | (isDark ? 0x33000000 : 0x24000000);
        return new int[] { bg, buttonBg, buttonText, buttonActiveBg, buttonActiveText, rippleColor };
    }

    private static int blendOpaqueRgb(int fromArgb, int toArgb, float ratio) {
        float t = Math.max(0f, Math.min(1f, ratio));
        int r1 = (fromArgb >> 16) & 0xFF;
        int g1 = (fromArgb >> 8) & 0xFF;
        int b1 = fromArgb & 0xFF;
        int r2 = (toArgb >> 16) & 0xFF;
        int g2 = (toArgb >> 8) & 0xFF;
        int b2 = toArgb & 0xFF;
        int r = Math.round(r1 + (r2 - r1) * t);
        int g = Math.round(g1 + (g2 - g1) * t);
        int b = Math.round(b1 + (b2 - b1) * t);
        return 0xFF000000 | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    private static double relativeLuminance(int argb) {
        double r = linearizeChannel(((argb >> 16) & 0xFF) / 255.0d);
        double g = linearizeChannel(((argb >> 8) & 0xFF) / 255.0d);
        double b = linearizeChannel((argb & 0xFF) / 255.0d);
        return (0.2126d * r) + (0.7152d * g) + (0.0722d * b);
    }

    private static double linearizeChannel(double c) {
        return c <= 0.04045d ? c / 12.92d : Math.pow((c + 0.055d) / 1.055d, 2.4d);
    }

    static double contrastRatio(int argb1, int argb2) {
        double l1 = relativeLuminance(argb1);
        double l2 = relativeLuminance(argb2);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05d) / (darker + 0.05d);
    }

    static int resolveContainerViewBackground(int containerBgColor) {
        return ((containerBgColor >>> 24) & 0xFF) < 255 ? 0 : containerBgColor;
    }

    static int resolveTranslucentButtonBackground(int opaqueButtonBg, int containerAlpha) {
        int clamped = Math.max(0, Math.min(255, containerAlpha));
        int keyAlpha = (clamped == 0) ? 128 : Math.max(145, Math.min(235, clamped + 45));
        return (opaqueButtonBg & 0x00FFFFFF) | (keyAlpha << 24);
    }

    /**
     * Synchronizes container, key surface, text, active modifier, and ripple colors with the
     * active terminal background/foreground palette and updates existing child buttons live.
     */
    public void applyTerminalPalette(int terminalBg, int terminalFg, int terminalCursor) {
        if (mHasAppliedTerminalPalette
                && mLastTerminalBg == terminalBg
                && mLastTerminalFg == terminalFg
                && mLastTerminalCursor == terminalCursor) {
            return;
        }
        mHasAppliedTerminalPalette = true;
        mLastTerminalBg = terminalBg;
        mLastTerminalFg = terminalFg;
        mLastTerminalCursor = terminalCursor;
        int[] palette = computeToolbarPalette(terminalBg, terminalFg, terminalCursor);
        int bgAlpha = Color.alpha(terminalBg);
        boolean isTranslucent = bgAlpha < 255;
        mContainerBackgroundColor = isTranslucent ? terminalBg : palette[0];
        int buttonBg = isTranslucent
            ? resolveTranslucentButtonBackground(palette[1], bgAlpha)
            : palette[1];
        mButtonRippleColor = palette[5];
        setButtonColors(palette[2], palette[4], buttonBg, palette[3]);
        refreshCachedTintLists();
        setBackgroundColor(resolveContainerViewBackground(mContainerBackgroundColor));
        recolorExistingButtons();
    }

    private void recolorExistingButtons() {
        int childCount = getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = getChildAt(i);
            if (child instanceof MaterialButton) {
                MaterialButton btn = (MaterialButton) child;
                boolean active = isActiveSpecialButtonView(btn);
                btn.setRippleColor(mRippleTintList);
                btn.setBackgroundTintList(active ? mActiveBgTintList : mNormalBgTintList);
                btn.setTextColor(active ? mButtonActiveTextColor : mButtonTextColor);
                btn.invalidate();
            }
        }
    }

    private boolean isActiveSpecialButtonView(MaterialButton button) {
        if (mSpecialButtons == null || button == null) return false;
        for (SpecialButtonState state : mSpecialButtons.values()) {
            if (state != null && state.isActive && state.buttons != null && state.buttons.contains(button)) {
                return true;
            }
        }
        return false;
    }

    public void initDynamicThemeColors(Context context) {
        mHasAppliedTerminalPalette = false;
        boolean isNight = ThemeUtils.shouldEnableDarkTheme(context, NightMode.getAppNightMode().getName());
        int expectedNightMask = isNight ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        Configuration currentConfig = context.getResources().getConfiguration();
        int currentNightMask = currentConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        Context configContext = context;
        if (currentNightMask != expectedNightMask) {
            Configuration overrideConfig = new Configuration(currentConfig);
            overrideConfig.uiMode = (overrideConfig.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | expectedNightMask;
            configContext = context.createConfigurationContext(overrideConfig);
        }
        int m3Theme = isNight
            ? com.google.android.material.R.style.Theme_Material3_Dark_NoActionBar
            : com.google.android.material.R.style.Theme_Material3_Light_NoActionBar;
        Context themeContext = new ContextThemeWrapper(configContext, m3Theme);
        Context dynamicContext = DynamicColors.wrapContextIfAvailable(themeContext);

        // Obsidian neutral fallbacks matching SharedDarkColorScheme / SharedLightColorScheme
        int defContainer = isNight ? 0xFF121215 : 0xFFEEEEF1;
        int defKeyBg = isNight ? 0xFF18181B : 0xFFE4E4E7;
        int defText = isNight ? 0xFFFAFAFA : 0xFF09090B;
        int defActiveBg = isNight ? 0xFF27272A : 0xFFD4D4D8;
        int defActiveText = isNight ? 0xFFFAFAFA : 0xFF09090B;
        int defRipple = isNight ? 0x33FFFFFF : 0x22000000;

        if (DynamicColors.isDynamicColorAvailable()) {
            mContainerBackgroundColor = MaterialColors.getColor(dynamicContext,
                com.google.android.material.R.attr.colorSurfaceContainer,
                defContainer);

            int keyBg = MaterialColors.getColor(dynamicContext,
                com.google.android.material.R.attr.colorSurfaceContainerHigh,
                defKeyBg);

            int keyText = MaterialColors.getColor(dynamicContext,
                com.google.android.material.R.attr.colorOnSurface,
                defText);

            int keyActiveBg = MaterialColors.getColor(dynamicContext,
                com.google.android.material.R.attr.colorPrimaryContainer,
                defActiveBg);

            int keyActiveText = MaterialColors.getColor(dynamicContext,
                com.google.android.material.R.attr.colorOnPrimaryContainer,
                defActiveText);

            mButtonRippleColor = MaterialColors.getColor(dynamicContext,
                androidx.appcompat.R.attr.colorControlHighlight,
                defRipple);

            setButtonColors(keyText, keyActiveText, keyBg, keyActiveBg);
        } else {
            mContainerBackgroundColor = defContainer;
            mButtonRippleColor = defRipple;
            setButtonColors(defText, defActiveText, defKeyBg, defActiveBg);
        }
        setBackgroundColor(resolveContainerViewBackground(mContainerBackgroundColor));
        recolorExistingButtons();
    }

    public int getContainerBackgroundColor() {
        return mContainerBackgroundColor;
    }

    public int getButtonRippleColor() {
        return mButtonRippleColor;
    }

    public boolean isSpecialButtonActive(ExtraKeyButton buttonInfo) {
        if (buttonInfo == null || !isSpecialButton(buttonInfo)) return false;
        try {
            SpecialButtonState state = mSpecialButtons.get(SpecialButton.valueOf(buttonInfo.getKey()));
            return state != null && state.isActive;
        } catch (Exception e) {
            return false;
        }
    }

    public ExtraKeysView(Context context, AttributeSet attrs) {
        super(context, attrs);

        setRepetitiveKeys(ExtraKeysConstants.PRIMARY_REPETITIVE_KEYS);
        setSpecialButtons(getDefaultSpecialButtons(this));

        initDynamicThemeColors(context);

        setLongPressTimeout(ViewConfiguration.getLongPressTimeout());
        setLongPressRepeatDelay(DEFAULT_LONG_PRESS_REPEAT_DELAY);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (mFixedToolbarHeightPx > 0) {
            heightMeasureSpec = MeasureSpec.makeMeasureSpec(mFixedToolbarHeightPx, MeasureSpec.EXACTLY);
        }
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);

        if (heightMode != MeasureSpec.EXACTLY && getRowCount() > 0) {
            float density = getContext().getResources().getDisplayMetrics().density;
            int desiredHeight = Math.round(getRowCount() * 37.5f * density) + getPaddingTop() + getPaddingBottom();
            if (heightMode == MeasureSpec.AT_MOST) {
                desiredHeight = Math.min(desiredHeight, heightSize);
            }
            heightMeasureSpec = MeasureSpec.makeMeasureSpec(desiredHeight, MeasureSpec.EXACTLY);
        }

        int rows = getRowCount();
        int totalHeight = MeasureSpec.getSize(heightMeasureSpec);
        int innerHeight = totalHeight - getPaddingTop() - getPaddingBottom();
        if (rows > 0 && innerHeight > 0) {
            int rowSlotHeight = innerHeight / rows;
            int childCount = getChildCount();
            for (int i = 0; i < childCount; i++) {
                ViewGroup.LayoutParams rawLp = getChildAt(i).getLayoutParams();
                if (rawLp instanceof GridLayout.LayoutParams) {
                    GridLayout.LayoutParams lp = (GridLayout.LayoutParams) rawLp;
                    int targetHeight = Math.max(1, rowSlotHeight - lp.topMargin - lp.bottomMargin);
                    if (lp.height != targetHeight) {
                        lp.height = targetHeight;
                    }
                }
            }
        }

        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }


    /** Get {@link #mExtraKeysViewClient}. */
    public IExtraKeysView getExtraKeysViewClient() {
        return mExtraKeysViewClient;
    }

    /** Set {@link #mExtraKeysViewClient}. */
    public void setExtraKeysViewClient(IExtraKeysView extraKeysViewClient) {
        mExtraKeysViewClient = extraKeysViewClient;
    }


    /** Get {@link #mRepetitiveKeys}. */
    public List<String> getRepetitiveKeys() {
        if (mRepetitiveKeys == null) return null;
        return mRepetitiveKeys.stream().map(String::new).collect(Collectors.toList());
    }

    /** Set {@link #mRepetitiveKeys}. Must not be {@code null}. */
    public void setRepetitiveKeys(@NonNull List<String> repetitiveKeys) {
        mRepetitiveKeys = repetitiveKeys;
    }


    /** Get {@link #mSpecialButtons}. */
    public Map<SpecialButton, SpecialButtonState> getSpecialButtons() {
        if (mSpecialButtons == null) return null;
        return mSpecialButtons.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Get {@link #mSpecialButtonsKeys}. */
    public Set<String> getSpecialButtonsKeys() {
        if (mSpecialButtonsKeys == null) return null;
        return mSpecialButtonsKeys.stream().map(String::new).collect(Collectors.toSet());
    }

    /** Set {@link #mSpecialButtonsKeys}. Must not be {@code null}. */
    public void setSpecialButtons(@NonNull Map<SpecialButton, SpecialButtonState> specialButtons) {
        mSpecialButtons = specialButtons;
        mSpecialButtonsKeys = this.mSpecialButtons.keySet().stream().map(SpecialButton::getKey).collect(Collectors.toSet());
    }


    /**
     * Set the {@link ExtraKeysView} button colors.
     *
     * @param buttonTextColor The value for {@link #mButtonTextColor}.
     * @param buttonActiveTextColor The value for {@link #mButtonActiveTextColor}.
     * @param buttonBackgroundColor The value for {@link #mButtonBackgroundColor}.
     * @param buttonActiveBackgroundColor The value for {@link #mButtonActiveBackgroundColor}.
     */
    public void setButtonColors(int buttonTextColor, int buttonActiveTextColor, int buttonBackgroundColor, int buttonActiveBackgroundColor) {
        mButtonTextColor = buttonTextColor;
        mButtonActiveTextColor = buttonActiveTextColor;
        mButtonBackgroundColor = buttonBackgroundColor;
        mButtonActiveBackgroundColor = buttonActiveBackgroundColor;
        refreshCachedTintLists();
    }

    private void refreshCachedTintLists() {
        mButtonTextTintList = ColorStateList.valueOf(mButtonTextColor);
        mNormalBgTintList = ColorStateList.valueOf(mButtonBackgroundColor);
        mActiveBgTintList = ColorStateList.valueOf(mButtonActiveBackgroundColor);
        mRippleTintList = ColorStateList.valueOf(mButtonRippleColor);
    }


    ColorStateList getCachedButtonBackgroundTintList(boolean active) {
        ColorStateList list = active ? mActiveBgTintList : mNormalBgTintList;
        if (list != null) {
            return list;
        }
        return ColorStateList.valueOf(active ? mButtonActiveBackgroundColor : mButtonBackgroundColor);
    }

    /** Get {@link #mButtonTextColor}. */
    public int getButtonTextColor() {
        return mButtonTextColor;
    }

    /** Set {@link #mButtonTextColor}. */
    public void setButtonTextColor(int buttonTextColor) {
        mButtonTextColor = buttonTextColor;
    }


    /** Get {@link #mButtonActiveTextColor}. */
    public int getButtonActiveTextColor() {
        return mButtonActiveTextColor;
    }

    /** Set {@link #mButtonActiveTextColor}. */
    public void setButtonActiveTextColor(int buttonActiveTextColor) {
        mButtonActiveTextColor = buttonActiveTextColor;
    }


    /** Get {@link #mButtonBackgroundColor}. */
    public int getButtonBackgroundColor() {
        return mButtonBackgroundColor;
    }

    /** Set {@link #mButtonBackgroundColor}. */
    public void setButtonBackgroundColor(int buttonBackgroundColor) {
        mButtonBackgroundColor = buttonBackgroundColor;
    }


    /** Get {@link #mButtonActiveBackgroundColor}. */
    public int getButtonActiveBackgroundColor() {
        return mButtonActiveBackgroundColor;
    }

    /** Set {@link #mButtonActiveBackgroundColor}. */
    public void setButtonActiveBackgroundColor(int buttonActiveBackgroundColor) {
        mButtonActiveBackgroundColor = buttonActiveBackgroundColor;
    }

    /** Set {@link #mButtonTextAllCaps}. */
    public void setButtonTextAllCaps(boolean buttonTextAllCaps) {
        mButtonTextAllCaps = buttonTextAllCaps;
    }


    /** Get {@link #mLongPressTimeout}. */
    public int getLongPressTimeout() {
        return mLongPressTimeout;
    }

    /** Set {@link #mLongPressTimeout}. */
    public void setLongPressTimeout(int longPressDuration) {
        if (longPressDuration >= MIN_LONG_PRESS_DURATION && longPressDuration <= MAX_LONG_PRESS_DURATION) {
            mLongPressTimeout = longPressDuration;
        } else {
            mLongPressTimeout = FALLBACK_LONG_PRESS_DURATION;
        }
    }

    /** Get {@link #mLongPressRepeatDelay}. */
    public int getLongPressRepeatDelay() {
        return mLongPressRepeatDelay;
    }

    /** Validate and clamp {@code longPressRepeatDelay} to allowed bounds or return default. */
    public static int resolveLongPressRepeatDelay(int longPressRepeatDelay) {
        if (longPressRepeatDelay >= MIN_LONG_PRESS__REPEAT_DELAY && longPressRepeatDelay <= MAX_LONG_PRESS__REPEAT_DELAY) {
            return longPressRepeatDelay;
        } else {
            return DEFAULT_LONG_PRESS_REPEAT_DELAY;
        }
    }

    /**
     * Returns true only when finger movement is predominantly upward beyond {@code touchSlop},
     * allowing parent horizontal pagers to intercept left/right swipes started on popup buttons.
     */
    public static boolean shouldLockParentForVerticalPopup(float dx, float dy, int touchSlop) {
        return dy < -Math.max(0, touchSlop) && Math.abs(dy) > Math.abs(dx);
    }

    /** Set {@link #mLongPressRepeatDelay}. */
    public void setLongPressRepeatDelay(int longPressRepeatDelay) {
        mLongPressRepeatDelay = resolveLongPressRepeatDelay(longPressRepeatDelay);
    }


    /** Get the default map that can be used for {@link #mSpecialButtons}. */
    @NonNull
    public Map<SpecialButton, SpecialButtonState> getDefaultSpecialButtons(ExtraKeysView extraKeysView) {
        return new HashMap<SpecialButton, SpecialButtonState>() {{
            put(SpecialButton.CTRL, new SpecialButtonState(extraKeysView));
            put(SpecialButton.ALT, new SpecialButtonState(extraKeysView));
            put(SpecialButton.SHIFT, new SpecialButtonState(extraKeysView));
            put(SpecialButton.FN, new SpecialButtonState(extraKeysView));
        }};
    }



    /**
     * Reload this instance of {@link ExtraKeysView} with the info passed in {@code extraKeysInfo}.
     *
     * @param extraKeysInfo The {@link ExtraKeysInfo} that defines the necessary info for the extra keys.
     * @param heightPx The height in pixels of the parent surrounding the {@link ExtraKeysView}. It must
     *                 be a single child.
     */
    @SuppressLint("ClickableViewAccessibility")
    public void reload(ExtraKeysInfo extraKeysInfo, float heightPx) {
        if (extraKeysInfo == null)
            return;

        stopScheduledExecutors();
        dismissPopup();

        for (SpecialButtonState state : mSpecialButtons.values()) {
            state.buttons = new ArrayList<>();
            state.setIsCreated(false);
        }

        removeAllViews();

        setUseDefaultMargins(false);
        setAlignmentMode(ALIGN_BOUNDS);

        float density = getContext().getResources().getDisplayMetrics().density;
        int padH = (int) (3 * density);
        int padV = (int) (2.5f * density);
        setPadding(padH, padV, padH, padV);
        setBackgroundColor(resolveContainerViewBackground(mContainerBackgroundColor));
        refreshCachedTintLists();

        ExtraKeyButton[][] buttons = extraKeysInfo.getMatrix();

        setRowCount(buttons.length);
        setColumnCount(maximumLength(buttons));

        int cornerRadius = (int) (8 * density);
        int marginH = (int) (2 * density);
        int marginV = (int) (2.5f * density);
        final int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();

        for (int row = 0; row < buttons.length; row++) {
            for (int col = 0; col < buttons[row].length; col++) {
                final ExtraKeyButton buttonInfo = buttons[row][col];

                MaterialButton specialBtn = isSpecialButton(buttonInfo) ? createSpecialButton(buttonInfo.getKey(), true) : null;
                if (specialBtn == null) {
                    specialBtn = new PopupHintMaterialButton(getContext(), null, android.R.attr.buttonBarButtonStyle);
                    specialBtn.setTextColor(mButtonTextColor);
                    specialBtn.setBackgroundTintList(mNormalBgTintList);
                }
                final MaterialButton button = specialBtn;
                if (button instanceof PopupHintMaterialButton) {
                    ExtraKeyButton popup = buttonInfo.getPopup();
                    ((PopupHintMaterialButton) button).setPopupHint(popup != null ? popup.getDisplay() : null);
                }

                button.setText(buttonInfo.getDisplay());
                button.setAllCaps(mButtonTextAllCaps);
                button.setPadding(0, 0, 0, 0);
                button.setCornerRadius(cornerRadius);
                button.setInsetTop(0);
                button.setInsetBottom(0);
                button.setMinHeight(0);
                button.setMinimumHeight(0);
                button.setMinWidth(0);
                button.setMinimumWidth(0);
                button.setStateListAnimator(null);
                button.setRippleColor(mRippleTintList);
                button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                button.setTypeface(mButtonTypeface);
                button.setSingleLine(true);
                button.setMaxLines(1);
                button.setEllipsize(TextUtils.TruncateAt.END);
                button.setIncludeFontPadding(false);

                button.setOnClickListener(view -> {
                    performExtraKeyButtonHapticFeedback(view, buttonInfo, button);
                    onAnyExtraKeyButtonClick(view, buttonInfo, button);
                });

                final float[] touchDown = new float[2];
                button.setOnTouchListener((view, event) -> {
                    int action = event.getActionMasked();
                    switch (action) {
                        case MotionEvent.ACTION_DOWN: {
                            int ptrId = event.getPointerId(0);
                            if (mActiveTouchView != null && mActiveTouchView != view) {
                                return false;
                            }
                            mActiveTouchView = view;
                            mActiveTouchPointerId = ptrId;
                            mVerticalPopupLocked = false;
                            touchDown[0] = event.getX(0);
                            touchDown[1] = event.getY(0);
                            if (mOnVerticalPopupLockListener != null) {
                                mOnVerticalPopupLockListener.onVerticalPopupLockChanged(false);
                            }
                            button.setBackgroundTintList(mActiveBgTintList);
                            button.setTextColor(mButtonActiveTextColor);
                            // Start long press scheduled executors which will be stopped in next MotionEvent
                            startScheduledExecutors(view, buttonInfo, button);
                            return true;
                        }

                        case MotionEvent.ACTION_MOVE: {
                            if (mActiveTouchView != view) return false;
                            int ptrIdx = mActiveTouchPointerId != MotionEvent.INVALID_POINTER_ID
                                ? event.findPointerIndex(mActiveTouchPointerId)
                                : 0;
                            if (ptrIdx < 0) return true;
                            float curX = event.getX(ptrIdx);
                            float curY = event.getY(ptrIdx);
                            if (buttonInfo.getPopup() != null) {
                                float dx = curX - touchDown[0];
                                float dy = curY - touchDown[1];
                                boolean lockVertical = mPopupWindow != null || shouldLockParentForVerticalPopup(dx, dy, touchSlop);
                                if (lockVertical && !mVerticalPopupLocked) {
                                    mVerticalPopupLocked = true;
                                    if (mOnVerticalPopupLockListener != null) {
                                        mOnVerticalPopupLockListener.onVerticalPopupLockChanged(true);
                                    }
                                    ViewParent parent = view.getParent();
                                    if (parent != null) {
                                        parent.requestDisallowInterceptTouchEvent(true);
                                    }
                                }
                                // Show popup on swipe up
                                if (mPopupWindow == null && curY < 0) {
                                    stopScheduledExecutors();
                                    if (!isSpecialButtonActive(buttonInfo)) {
                                        button.setBackgroundTintList(mNormalBgTintList);
                                        button.setTextColor(mButtonTextColor);
                                    }
                                    showPopup(view, buttonInfo.getPopup());
                                }
                                if (mPopupWindow != null && curY > 0) {
                                    button.setBackgroundTintList(mActiveBgTintList);
                                    button.setTextColor(mButtonActiveTextColor);
                                    dismissPopup();
                                }
                            }
                            return true;
                        }

                        case MotionEvent.ACTION_CANCEL:
                            if (mActiveTouchView == view) {
                                mActiveTouchView = null;
                                mActiveTouchPointerId = MotionEvent.INVALID_POINTER_ID;
                            }
                            if (mOnVerticalPopupLockListener != null) {
                                mOnVerticalPopupLockListener.onVerticalPopupLockChanged(false);
                            }
                            if (buttonInfo.getPopup() != null && view.getParent() != null) {
                                view.getParent().requestDisallowInterceptTouchEvent(false);
                            }
                            if (!isSpecialButtonActive(buttonInfo)) {
                                button.setBackgroundTintList(mNormalBgTintList);
                                button.setTextColor(mButtonTextColor);
                            }
                            dismissPopup();
                            stopScheduledExecutors();
                            return true;

                        case MotionEvent.ACTION_POINTER_UP: {
                            int upPtrId = event.getPointerId(event.getActionIndex());
                            if (mActiveTouchView != view || upPtrId != mActiveTouchPointerId) {
                                return true;
                            }
                            // Active finger lifted during multi-touch: fall through to UP logic for this pointer
                        }
                        case MotionEvent.ACTION_UP: {
                            if (mActiveTouchView != view) return false;
                            int ptrIdx = mActiveTouchPointerId != MotionEvent.INVALID_POINTER_ID
                                ? event.findPointerIndex(mActiveTouchPointerId)
                                : 0;
                            float upX = ptrIdx >= 0 ? event.getX(ptrIdx) : event.getX();
                            float upY = ptrIdx >= 0 ? event.getY(ptrIdx) : event.getY();
                            mActiveTouchView = null;
                            mActiveTouchPointerId = MotionEvent.INVALID_POINTER_ID;
                            if (mOnVerticalPopupLockListener != null) {
                                mOnVerticalPopupLockListener.onVerticalPopupLockChanged(false);
                            }
                            if (buttonInfo.getPopup() != null && view.getParent() != null) {
                                view.getParent().requestDisallowInterceptTouchEvent(false);
                            }
                            if (!isSpecialButtonActive(buttonInfo)) {
                                button.setBackgroundTintList(mNormalBgTintList);
                                button.setTextColor(mButtonTextColor);
                            }
                            stopScheduledExecutors();
                            boolean withinReleaseBounds = upX >= -touchSlop && upX <= view.getWidth() + touchSlop
                                && upY >= -touchSlop && upY <= view.getHeight() + touchSlop;
                            // If ACTION_UP was not from a repetitive key or was with a key with a popup button
                            if (mLongPressCount == 0 || mPopupWindow != null) {
                                // Trigger popup button click if swipe up complete
                                if (mPopupWindow != null) {
                                    dismissPopup();
                                    if (buttonInfo.getPopup() != null) {
                                        performExtraKeyButtonHapticFeedback(view, buttonInfo.getPopup(), button);
                                        onAnyExtraKeyButtonClick(view, buttonInfo.getPopup(), button);
                                    }
                                } else if (withinReleaseBounds) {
                                    view.performClick();
                                }
                            }
                            return true;
                        }

                        default:
                            return true;
                    }
                });

                LayoutParams param = new GridLayout.LayoutParams();
                param.width = 0;
                float effectiveHeightPx = heightPx > 0 ? heightPx : (37.5f * density);
                param.height = Math.max(1, Math.round(effectiveHeightPx) - marginV * 2);
                param.setMargins(marginH, marginV, marginH, marginV);
                param.columnSpec = GridLayout.spec(col, GridLayout.FILL, 1.f);
                param.rowSpec = GridLayout.spec(row, GridLayout.FILL);
                button.setLayoutParams(param);

                addView(button);
            }
        }

        // Clear any special modifier that is no longer present in the active matrix
        for (SpecialButtonState state : mSpecialButtons.values()) {
            if (!state.isCreated) {
                state.setIsActive(false);
                state.setIsLocked(false);
            }
        }
    }



    public void onExtraKeyButtonClick(View view, ExtraKeyButton buttonInfo, MaterialButton button) {
        if (mExtraKeysViewClient != null)
            mExtraKeysViewClient.onExtraKeyButtonClick(view, buttonInfo, button);
    }

    public void performExtraKeyButtonHapticFeedback(View view, ExtraKeyButton buttonInfo, MaterialButton button) {
        if (mExtraKeysViewClient != null) {
            // If client handled the feedback, then just return
            if (mExtraKeysViewClient.performExtraKeyButtonHapticFeedback(view, buttonInfo, button))
                return;
        }

        // Delegate directly to Android View haptic settings without synchronous Settings Binder IPC on UI thread.
        button.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }



    public void onAnyExtraKeyButtonClick(View view, @NonNull ExtraKeyButton buttonInfo, MaterialButton button) {
        if (isSpecialButton(buttonInfo)) {
            if (mLongPressCount > 0) return;
            SpecialButtonState state = mSpecialButtons.get(SpecialButton.valueOf(buttonInfo.getKey()));
            if (state == null) return;

            // Toggle active state and disable lock state if new state is not active
            state.setIsActive(!state.isActive);
            if (!state.isActive)
                state.setIsLocked(false);
        } else {
            onExtraKeyButtonClick(view, buttonInfo, button);
        }
    }


    public void startScheduledExecutors(View view, ExtraKeyButton buttonInfo, MaterialButton button) {
        stopScheduledExecutors();
        mLongPressCount = 0;
        if (mRepetitiveKeys.contains(buttonInfo.getKey())) {
            // Auto repeat key on the main thread if long pressed until ACTION_UP/ACTION_CANCEL stops it.
            if (mHandler == null)
                mHandler = new Handler(Looper.getMainLooper());
            mRepetitiveKeyRunnable = new Runnable() {
                @Override
                public void run() {
                    if (mRepetitiveKeyRunnable != this) return;
                    mLongPressCount++;
                    onExtraKeyButtonClick(view, buttonInfo, button);
                    if (mRepetitiveKeyRunnable == this && mHandler != null) {
                        mHandler.postDelayed(this, mLongPressRepeatDelay);
                    }
                }
            };
            mHandler.postDelayed(mRepetitiveKeyRunnable, mLongPressTimeout);
        } else if (isSpecialButton(buttonInfo)) {
            // Lock the key if long pressed by running mSpecialButtonsLongHoldRunnable after
            // waiting for mLongPressTimeout milliseconds. If user does not long press, then the
            // ACTION_UP triggered will cancel the runnable by calling stopScheduledExecutors before
            // it has a chance to run.
            SpecialButtonState state = mSpecialButtons.get(SpecialButton.valueOf(buttonInfo.getKey()));
            if (state == null) return;
            if (mHandler == null)
                mHandler = new Handler(Looper.getMainLooper());
            mSpecialButtonsLongHoldRunnable = new SpecialButtonsLongHoldRunnable(state);
            mHandler.postDelayed(mSpecialButtonsLongHoldRunnable, mLongPressTimeout);
        }
    }

    public void stopScheduledExecutors() {
        if (mRepetitiveKeyRunnable != null) {
            if (mHandler != null) {
                mHandler.removeCallbacks(mRepetitiveKeyRunnable);
            }
            mRepetitiveKeyRunnable = null;
        }

        if (mSpecialButtonsLongHoldRunnable != null && mHandler != null) {
            mHandler.removeCallbacks(mSpecialButtonsLongHoldRunnable);
            mSpecialButtonsLongHoldRunnable = null;
        }
    }

    public class SpecialButtonsLongHoldRunnable implements Runnable {
        public final SpecialButtonState mState;

        public SpecialButtonsLongHoldRunnable(SpecialButtonState state) {
            mState = state;
        }

        public void run() {
            if (mSpecialButtonsLongHoldRunnable != this || !isAttachedToWindow()) return;
            // Toggle active and lock state
            mState.setIsLocked(!mState.isActive);
            mState.setIsActive(!mState.isActive);
            mLongPressCount++;
        }
    }



    void showPopup(View view, ExtraKeyButton extraButton) {
        if (view == null || extraButton == null || !view.isAttachedToWindow() || view.getWindowToken() == null) {
            return;
        }
        dismissPopup();
        float density = getContext().getResources().getDisplayMetrics().density;
        int width = view.getMeasuredWidth() > 0 ? view.getMeasuredWidth() : Math.round(36 * density);
        int height = view.getMeasuredHeight() > 0 ? view.getMeasuredHeight() : Math.round(32 * density);

        MaterialButton button = null;
        if (isSpecialButton(extraButton)) {
            button = createSpecialButton(extraButton.getKey(), false);
        }
        if (button == null) {
            button = new MaterialButton(getContext(), null, android.R.attr.buttonBarButtonStyle);
        }

        // Keep popup opaque and highlighted over terminal text even for inactive special keys or translucent tints.
        int popupBgColor = (mButtonActiveBackgroundColor & 0xFF000000) == 0
            ? 0xFF4F378B
            : (mButtonActiveBackgroundColor | 0xFF000000);
        int popupStrokeColor = (mButtonActiveTextColor & 0x00FFFFFF) | 0x55000000;
        button.setTextColor(mButtonActiveTextColor);
        button.setBackgroundTintList(ColorStateList.valueOf(popupBgColor));
        button.setStrokeColor(ColorStateList.valueOf(popupStrokeColor));
        button.setStrokeWidth(Math.max(1, Math.round(1f * density)));

        // Configure single-line text before pixel dimensions because setSingleLine(true) resets lines=1 height.
        button.setText(extraButton.getDisplay());
        button.setAllCaps(mButtonTextAllCaps);
        button.setSingleLine(true);
        button.setMaxLines(1);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setIncludeFontPadding(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        button.setTypeface(mButtonTypeface);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setCornerRadius((int) (12 * density));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setWidth(width);
        button.setHeight(height);
        button.setLayoutParams(new ViewGroup.LayoutParams(width, height));

        mPopupWindow = new PopupWindow(getContext());
        mPopupWindow.setWidth(width);
        mPopupWindow.setHeight(height);
        mPopupWindow.setContentView(button);
        mPopupWindow.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        mPopupWindow.setElevation(8 * density);
        mPopupWindow.setClippingEnabled(false);
        mPopupWindow.setTouchable(false);
        mPopupWindow.setOutsideTouchable(false);
        mPopupWindow.setFocusable(false);
        mPopupWindow.setAnimationStyle(0);
        mPopupWindow.setEnterTransition(null);
        mPopupWindow.setExitTransition(null);
        mPopupWindow.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL);

        final int[] popupPos = computePopupWindowPosition(view, height, density);

        try {
            mPopupWindow.showAtLocation(this, Gravity.NO_GRAVITY, popupPos[0], popupPos[1]);
        } catch (WindowManager.BadTokenException ignored) {
            dismissPopup();
        }
    }

    /** Compute [x, y] in window coordinates so popup always appears above ExtraKeysView top edge. */
    @androidx.annotation.VisibleForTesting
    public int[] computePopupWindowPosition(@NonNull View anchorView, int popupHeight, float density) {
        final int[] viewLocation = new int[2];
        final int[] containerLocation = new int[2];
        anchorView.getLocationInWindow(viewLocation);
        getLocationInWindow(containerLocation);

        int gapPx = Math.round(6 * density);
        int anchorTopY = Math.min(viewLocation[1], containerLocation[1]);
        int popupX = viewLocation[0];
        int popupY = Math.max(0, anchorTopY - popupHeight - gapPx);
        return new int[]{popupX, popupY};
    }

    public void dismissPopup() {
        if (mPopupWindow != null) {
            mPopupWindow.setContentView(null);
            mPopupWindow.dismiss();
            mPopupWindow = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mActiveTouchView = null;
        mActiveTouchPointerId = MotionEvent.INVALID_POINTER_ID;
        stopScheduledExecutors();
        dismissPopup();
    }



    /** Check whether a {@link ExtraKeyButton} is a {@link SpecialButton}. */
    public boolean isSpecialButton(ExtraKeyButton button) {
        return mSpecialButtonsKeys.contains(button.getKey());
    }

    /**
     * Read whether {@link SpecialButton} registered in {@link #mSpecialButtons} is active or not.
     *
     * @param specialButton The {@link SpecialButton} to read.
     * @param autoSetInActive Set to {@code true} if {@link SpecialButtonState#isActive} should be
     *                        set {@code false} if button is not locked.
     * @return Returns {@code null} if button does not exist in {@link #mSpecialButtons}. If button
     *         exists, then returns {@code true} if the button is created in {@link ExtraKeysView}
     *         and is active, otherwise {@code false}.
     */
    @Nullable
    public Boolean readSpecialButton(SpecialButton specialButton, boolean autoSetInActive) {
        SpecialButtonState state = mSpecialButtons.get(specialButton);
        if (state == null) return null;

        if (!state.isCreated || !state.isActive)
            return false;

        // Disable active state only if not locked
        if (autoSetInActive && !state.isLocked)
            state.setIsActive(false);

        return true;
    }

    public MaterialButton createSpecialButton(String buttonKey, boolean needUpdate) {
        if (buttonKey == null) return null;
        SpecialButton specialButton = SpecialButton.valueOf(buttonKey);
        if (specialButton == null) return null;
        SpecialButtonState state = mSpecialButtons.get(specialButton);
        if (state == null) return null;
        if (needUpdate) {
            state.setIsCreated(true);
        }
        MaterialButton button = new PopupHintMaterialButton(getContext(), null, android.R.attr.buttonBarButtonStyle);
        button.setTextColor(state.isActive ? mButtonActiveTextColor : mButtonTextColor);
        button.setBackgroundTintList(state.isActive ? mActiveBgTintList : mNormalBgTintList);
        if (needUpdate) {
            state.buttons.add(button);
        }
        return button;
    }

    /**
     * MaterialButton that paints an unobtrusive swipe-up popup hint in the top-right corner
     * when a button defines a `popup` key or macro.
     */
    private static final class PopupHintMaterialButton extends MaterialButton {
        private static final Typeface POPUP_HINT_TYPEFACE = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private final Paint mPopupPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float mDensity;
        private final float mCachedAscent;
        @Nullable
        private String mPopupHint;

        PopupHintMaterialButton(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
            super(context, attrs, defStyleAttr);
            mDensity = context.getResources().getDisplayMetrics().density;
            mPopupPaint.setTextSize(8f * mDensity);
            mPopupPaint.setTextAlign(Paint.Align.RIGHT);
            mPopupPaint.setTypeface(POPUP_HINT_TYPEFACE);
            mCachedAscent = mPopupPaint.getFontMetrics().ascent;
        }

        void setPopupHint(@Nullable String popupHint) {
            if (popupHint == null || popupHint.trim().isEmpty()) {
                mPopupHint = null;
            } else {
                String trimmed = popupHint.trim();
                mPopupHint = trimmed.length() > 5 ? trimmed.substring(0, 5) : trimmed;
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (mPopupHint == null || getWidth() <= 0 || getHeight() <= 0) {
                return;
            }
            int baseColor = getCurrentTextColor();
            int alpha = Math.round(Color.alpha(baseColor) * 0.58f);
            mPopupPaint.setColor(Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor)));
            float x = getWidth() - (3.5f * mDensity);
            float y = (2f * mDensity) - mCachedAscent;
            canvas.drawText(mPopupHint, x, y, mPopupPaint);
        }
    }



    /**
     * General util function to compute the longest column length in a matrix.
     */
    public static int maximumLength(Object[][] matrix) {
        int m = 0;
        for (Object[] row : matrix)
            m = Math.max(m, row.length);
        return m;
    }

}
