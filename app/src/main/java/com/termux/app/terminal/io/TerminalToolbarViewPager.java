package com.termux.app.terminal.io;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.shared.termux.extrakeys.ExtraKeysView;
import com.termux.shared.view.KeyboardUtils;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;

public class TerminalToolbarViewPager {

    /**
     * Minimal target interface for Smart Composer text dispatch, enabling deterministic
     * unit testing without Android framework dependencies.
     */
    public interface ComposerSessionTarget {
        boolean isRunning();
        boolean hasEmulator();
        void paste(String text);
        void write(String text);
        void onSessionFinishedAction();
    }

    /**
     * Dispatches composed text into the active terminal target using bracketed paste when
     * an emulator is available, optionally appending carriage return to submit.
     */
    public static void dispatchComposerText(@Nullable ComposerSessionTarget target,
                                            @Nullable String text,
                                            boolean appendEnter) {
        dispatchComposerTextWithResult(target, text, appendEnter);
    }

    public static boolean dispatchComposerTextWithResult(@Nullable ComposerSessionTarget target,
                                                         @Nullable String text,
                                                         boolean appendEnter) {
        if (target == null) return false;
        if (!target.isRunning()) {
            if (appendEnter) {
                target.onSessionFinishedAction();
            }
            return false;
        }
        String safeText = text != null ? text : "";
        if (!safeText.isEmpty()) {
            if (target.hasEmulator()) {
                target.paste(safeText);
            } else {
                target.write(safeText);
            }
        }
        if (appendEnter) {
            target.write("\r");
        }
        return true;
    }

    public static boolean sendComposerText(@NonNull TermuxActivity activity,
                                           @Nullable String text,
                                           boolean appendEnter) {
        TerminalSession session = activity.getCurrentSession();
        if (session == null) return false;

        TerminalEmulator emulator = session.getEmulator();
        return dispatchComposerTextWithResult(new ComposerSessionTarget() {
            @Override
            public boolean isRunning() {
                return session.isRunning();
            }

            @Override
            public boolean hasEmulator() {
                return emulator != null;
            }

            @Override
            public void paste(String value) {
                if (emulator != null) {
                    emulator.paste(value);
                }
            }

            @Override
            public void write(String value) {
                session.write(value);
            }

            @Override
            public void onSessionFinishedAction() {
                if (activity.getTermuxTerminalSessionClient() != null) {
                    activity.getTermuxTerminalSessionClient().removeFinishedSession(session);
                }
            }
        }, text, appendEnter);
    }

    public static void applyComposerThemeColors(@NonNull TermuxActivity activity) {
        ViewPager vp = activity.getTerminalToolbarViewPager();
        if (vp == null) return;
        View composerRoot = vp.findViewById(R.id.terminal_toolbar_composer_root);
        if (composerRoot != null) {
            applyComposerThemeColorsToView(composerRoot, activity);
        }
    }

    private static void applyComposerThemeColorsToView(@NonNull View composerRoot, @NonNull TermuxActivity activity) {
        ExtraKeysView extraKeysView = activity.getExtraKeysView();
        int containerBg = extraKeysView != null ? extraKeysView.getContainerBackgroundColor() : 0xFF1C1B1F;
        int pillBg = extraKeysView != null ? extraKeysView.getButtonBackgroundColor() : 0xFF2B2930;
        int textColor = extraKeysView != null ? extraKeysView.getButtonTextColor() : 0xFFE6E1E5;
        int activeBg = extraKeysView != null ? extraKeysView.getButtonActiveBackgroundColor() : 0xFF4F378B;
        int activeText = extraKeysView != null ? extraKeysView.getButtonActiveTextColor() : 0xFFEADDFF;
        int rippleColor = extraKeysView != null ? extraKeysView.getButtonRippleColor() : 0x33FFFFFF;

        float density = composerRoot.getResources().getDisplayMetrics().density;

        composerRoot.setBackgroundColor(
            Color.alpha(containerBg) < 255 ? Color.TRANSPARENT : containerBg
        );

        View pill = composerRoot.findViewById(R.id.terminal_toolbar_composer_pill);
        if (pill != null) {
            GradientDrawable pillDrawable = new GradientDrawable();
            pillDrawable.setShape(GradientDrawable.RECTANGLE);
            pillDrawable.setCornerRadius(14f * density);
            pillDrawable.setColor(pillBg);
            pillDrawable.setStroke(Math.max(1, Math.round(1f * density)), withAlpha(textColor, 28));
            pill.setBackground(pillDrawable);
        }

        View accentBar = composerRoot.findViewById(R.id.terminal_toolbar_composer_accent);
        if (accentBar != null) {
            GradientDrawable accentDrawable = new GradientDrawable();
            accentDrawable.setShape(GradientDrawable.RECTANGLE);
            accentDrawable.setCornerRadius(2f * density);
            accentDrawable.setColor(withAlpha(textColor, 115));
            accentBar.setBackground(accentDrawable);
        }

        EditText editText = composerRoot.findViewById(R.id.terminal_toolbar_text_input);
        if (editText != null) {
            editText.setTextColor(textColor);
            editText.setHintTextColor(withAlpha(textColor, 130));
            editText.setHighlightColor(withAlpha(activeBg, 160));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                GradientDrawable thumbDrawable = new GradientDrawable();
                thumbDrawable.setShape(GradientDrawable.RECTANGLE);
                thumbDrawable.setCornerRadius(2f * density);
                thumbDrawable.setSize(Math.max(2, Math.round(3f * density)), -1);
                thumbDrawable.setColor(withAlpha(textColor, 140));
                editText.setVerticalScrollbarThumbDrawable(thumbDrawable);
            }
        }

        TextView insertButton = composerRoot.findViewById(R.id.terminal_toolbar_insert_button);
        if (insertButton != null) {
            insertButton.setTextColor(textColor);
            insertButton.setBackground(createChipDrawable(
                withAlpha(textColor, 24), rippleColor, 9f * density));
        }

        TextView sendButton = composerRoot.findViewById(R.id.terminal_toolbar_send_button);
        if (sendButton != null) {
            sendButton.setTextColor(activeText);
            sendButton.setBackground(createChipDrawable(activeBg, rippleColor, 9f * density));
        }
    }

    private static RippleDrawable createChipDrawable(int fillColor, int rippleColor, float radiusPx) {
        GradientDrawable content = new GradientDrawable();
        content.setShape(GradientDrawable.RECTANGLE);
        content.setCornerRadius(radiusPx);
        content.setColor(fillColor);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    /** Computes dynamic Smart Composer toolbar height hugging 1 to 8 lines cleanly like an AI chat bar. */
    public static int computeComposerToolbarHeightPx(int extraKeysHeightPx, int lineCount, int lineHeightPx, float density) {
        int minHeight = Math.round(44f * density);
        int maxHeight = Math.round(216f * density);
        int clampedLines = Math.max(1, Math.min(8, lineCount));
        int effectiveLineHeight = lineHeightPx > 0 ? lineHeightPx : Math.round(20f * density);
        int verticalChrome = Math.round(22f * density);
        int desiredHeight = Math.max(minHeight, (clampedLines * effectiveLineHeight) + verticalChrome);
        return Math.min(maxHeight, desiredHeight);
    }

    /** Returns true once wrapped/newline content exceeds the 8-line max height. */
    public static boolean shouldShowComposerScrollbar(int lineCount) {
        return lineCount > 8;
    }

    /** Linearly interpolates toolbar height between Extra Keys (0f) and Smart Composer (1f). */
    public static int interpolateToolbarHeightPx(int extraKeysHeightPx, int composerHeightPx, float composerFraction) {
        float clamped = Math.max(0f, Math.min(1f, composerFraction));
        return Math.round(extraKeysHeightPx + ((composerHeightPx - extraKeysHeightPx) * clamped));
    }

    private static void syncComposerScrollbar(@NonNull EditText editText) {
        int lineCount = Math.max(1, editText.getLineCount());
        boolean showScroll = shouldShowComposerScrollbar(lineCount);
        editText.setVerticalScrollBarEnabled(showScroll);
        editText.setScrollbarFadingEnabled(false);
        if (showScroll) {
            editText.invalidate();
        }
    }

    private static void syncComposerSizeAndScrollbar(@NonNull EditText editText, @NonNull TermuxActivity activity) {
        syncComposerScrollbar(editText);
        if (activity.isTerminalToolbarTextInputViewSelected()) {
            activity.animateTerminalToolbarHeight();
        }
    }

    public static class PageAdapter extends PagerAdapter {

        final TermuxActivity mActivity;
        String mSavedTextInput;

        public PageAdapter(TermuxActivity activity, String savedTextInput) {
            this.mActivity = activity;
            this.mSavedTextInput = savedTextInput;
        }

        @Override
        public int getCount() {
            return 2;
        }

        @Override
        public boolean isViewFromObject(@NonNull View view, @NonNull Object object) {
            return view == object;
        }

        @NonNull
        @Override
        public Object instantiateItem(@NonNull ViewGroup collection, int position) {
            LayoutInflater inflater = LayoutInflater.from(mActivity);
            View layout;
            if (position == 0) {
                layout = inflater.inflate(R.layout.view_terminal_toolbar_extra_keys, collection, false);
                ExtraKeysView extraKeysView = layout.findViewById(R.id.terminal_toolbar_extra_keys);
                extraKeysView.setExtraKeysViewClient(mActivity.getTermuxTerminalExtraKeys());
                extraKeysView.setButtonTextAllCaps(mActivity.getProperties().shouldExtraKeysTextBeAllCaps());
                extraKeysView.setOnVerticalPopupLockListener(locked -> {
                    if (collection instanceof TerminalToolbarPager) {
                        ((TerminalToolbarPager) collection).setVerticalPopupLocked(locked);
                    }
                });
                mActivity.setExtraKeysView(extraKeysView);
                mActivity.setTerminalToolbarHeight();
                extraKeysView.reload(mActivity.getTermuxTerminalExtraKeys().getExtraKeysInfo(),
                    mActivity.getTerminalToolbarDefaultHeight());
                mActivity.syncToolbarWithTerminalColors();

                // apply extra keys fix if enabled in prefs
                if (mActivity.getProperties().isUsingFullScreen() && mActivity.getProperties().isUsingFullScreenWorkAround()) {
                    FullScreenWorkAround.apply(mActivity);
                }

            } else {
                layout = inflater.inflate(R.layout.view_terminal_toolbar_text_input, collection, false);
                final EditText editText = layout.findViewById(R.id.terminal_toolbar_text_input);
                final TextView insertButton = layout.findViewById(R.id.terminal_toolbar_insert_button);
                final TextView sendButton = layout.findViewById(R.id.terminal_toolbar_send_button);

                applyComposerThemeColorsToView(layout, mActivity);

                if (mSavedTextInput != null) {
                    editText.setText(mSavedTextInput);
                    editText.setSelection(mSavedTextInput.length());
                    mSavedTextInput = null;
                }

                insertButton.setVisibility(editText.length() > 0 ? View.VISIBLE : View.GONE);
                syncComposerSizeAndScrollbar(editText, mActivity);

                final int[] lastTrackedState = new int[] { -1, -1 }; // [lineCount, width]
                final Runnable coalescedSyncRunnable = () -> {
                    if (editText.isAttachedToWindow()) {
                        lastTrackedState[0] = Math.max(1, editText.getLineCount());
                        syncComposerSizeAndScrollbar(editText, mActivity);
                    }
                };
                editText.setTag(R.id.terminal_toolbar_text_input, coalescedSyncRunnable);

                final View.OnLayoutChangeListener layoutChangeListener = (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    int width = right - left;
                    int lineCount = Math.max(1, editText.getLineCount());
                    if (width != lastTrackedState[1] || lineCount != lastTrackedState[0]) {
                        lastTrackedState[0] = lineCount;
                        lastTrackedState[1] = width;
                        editText.removeCallbacks(coalescedSyncRunnable);
                        editText.post(coalescedSyncRunnable);
                    }
                };
                editText.addOnLayoutChangeListener(layoutChangeListener);

                final TextWatcher textWatcher = new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    @Override
                    public void afterTextChanged(Editable s) {
                        insertButton.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                        int lineCount = Math.max(1, editText.getLineCount());
                        if (lineCount != lastTrackedState[0]) {
                            editText.removeCallbacks(coalescedSyncRunnable);
                            editText.post(coalescedSyncRunnable);
                        }
                    }
                };
                editText.addTextChangedListener(textWatcher);

                View.OnClickListener insertListener = v -> {
                    String textToSend = editText.getText().toString();
                    if (!textToSend.isEmpty()) {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        if (sendComposerText(mActivity, textToSend, false)) {
                            editText.setText("");
                            editText.removeCallbacks(coalescedSyncRunnable);
                            editText.post(coalescedSyncRunnable);
                        }
                    }
                };
                insertButton.setOnClickListener(insertListener);

                View.OnClickListener sendListener = v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    String textToSend = editText.getText().toString();
                    if (sendComposerText(mActivity, textToSend, true)) {
                        editText.setText("");
                        editText.removeCallbacks(coalescedSyncRunnable);
                        editText.post(coalescedSyncRunnable);
                    }
                };
                sendButton.setOnClickListener(sendListener);

                editText.setOnKeyListener((v, keyCode, event) -> {
                    if (event.getAction() == KeyEvent.ACTION_DOWN
                        && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                        && event.getDeviceId() != KeyCharacterMap.VIRTUAL_KEYBOARD
                        && !event.isShiftPressed()) {
                        sendListener.onClick(sendButton);
                        return true;
                    }
                    return false;
                });
            }
            collection.addView(layout);
            return layout;
        }

        @Override
        public void destroyItem(@NonNull ViewGroup collection, int position, @NonNull Object view) {
            View itemView = (View) view;
            if (position == 0) {
                ExtraKeysView extraKeysView = itemView.findViewById(R.id.terminal_toolbar_extra_keys);
                if (extraKeysView != null) {
                    extraKeysView.setOnVerticalPopupLockListener(null);
                    extraKeysView.setExtraKeysViewClient(null);
                    if (mActivity.getExtraKeysView() == extraKeysView) {
                        mActivity.setExtraKeysView(null);
                    }
                }
            } else {
                EditText editText = itemView.findViewById(R.id.terminal_toolbar_text_input);
                if (editText != null) {
                    Object tag = editText.getTag(R.id.terminal_toolbar_text_input);
                    if (tag instanceof Runnable) {
                        editText.removeCallbacks((Runnable) tag);
                    }
                    editText.setTag(R.id.terminal_toolbar_text_input, null);
                }
            }
            collection.removeView(itemView);
        }

    }

    public static class OnPageChangeListener extends ViewPager.SimpleOnPageChangeListener {

        final TermuxActivity mActivity;
        final ViewPager mTerminalToolbarViewPager;

        public OnPageChangeListener(TermuxActivity activity, ViewPager viewPager) {
            this.mActivity = activity;
            this.mTerminalToolbarViewPager = viewPager;
        }

        @Override
        public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
            float composerFraction = position == 0 ? positionOffset : 1.0f;
            mActivity.setTerminalToolbarInterpolatedHeight(composerFraction);
        }

        @Override
        public void onPageScrollStateChanged(int state) {
            if (state == ViewPager.SCROLL_STATE_IDLE) {
                mActivity.setTerminalToolbarHeight();
                mActivity.reapplyFullscreenSystemBarsIfNeeded(false);
            }
        }

        @Override
        public void onPageSelected(int position) {
            View target = position == 1
                ? mTerminalToolbarViewPager.findViewById(R.id.terminal_toolbar_text_input)
                : mActivity.getTerminalView();
            if (position == 1 && target instanceof EditText) {
                syncComposerScrollbar((EditText) target);
            }
            if (target == null) {
                target = mActivity.getTerminalView();
            }
            if (target == null) return;

            boolean softInputDisabled = KeyboardUtils.areDisableSoftKeyboardFlagsSet(mActivity);
            boolean keyboardAlreadyVisible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && KeyboardUtils.isSoftKeyboardVisible(mActivity);

            target.requestFocus();
            InputMethodManager imm = (InputMethodManager) mActivity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.restartInput(target);
            }
            if (!softInputDisabled && (position == 1 || keyboardAlreadyVisible)) {
                KeyboardUtils.showSoftKeyboard(mActivity, target);
            }
            mActivity.reapplyFullscreenSystemBarsIfNeeded(true);
        }

    }

}
