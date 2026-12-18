package com.termux.app.terminal;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.interact.ShareUtils;
import com.termux.shared.notification.NotificationUtils;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.app.TermuxActivity;
import com.termux.shared.termux.terminal.TermuxTerminalSessionClientBase;
import com.termux.shared.termux.TermuxConstants;
import com.termux.app.TermuxService;
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants;
import com.termux.shared.termux.terminal.io.BellHandler;
import com.termux.shared.logger.Logger;
import com.termux.terminal.NativeStyling;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalFontMetrics;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.terminal.TextStyle;
import com.termux.view.TerminalView;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** The {@link TerminalSessionClient} implementation that may require an {@link Activity} for its interface methods. */
public class TermuxTerminalSessionActivityClient extends TermuxTerminalSessionClientBase {

    private final TermuxActivity mActivity;

    private static final int MAX_SESSIONS = 16;

    public static int getMaxSessions() {
        return MAX_SESSIONS;
    }

    private SoundPool mBellSoundPool;

    private int mBellSoundId;

    private boolean mBellSoundLoaded = false;

    private boolean mPendingBellPlay = false;

    private long mLastBellBeepTimeMs = 0L;

    private static final long MIN_BEEP_INTERVAL_MS = 150L;

    private static final String LOG_TAG = "TermuxTerminalSessionActivityClient";

    private long mLastBackgroundTitleToastTime = 0L;
    private long mLastBackgroundTitleEventTime = 0L;

    private static Typeface sAssetRegular = null;
    private static Typeface sAssetBold = null;
    private static Typeface sAssetItalic = null;
    private static Typeface sAssetBoldItalic = null;
    private static Typeface sAssetThin = null;
    private static boolean sAssetFontsLoaded = false;

    private static final long DEFAULT_ASSET_FONT_SIGNATURE = 0x4A424D6F6E6F4E46L;
    private static final String DEFAULT_ASSET_FONT_PATH = "fonts/JetBrainsMonoNerdFont-Regular.ttf";

    private static final ExecutorService sFontLoadExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TermuxFontLoader");
        t.setDaemon(true);
        return t;
    });

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private boolean mSplitHeaderRefreshScheduled = false;
    private final Runnable mSplitHeaderRefreshRunnable = this::refreshSplitHeadersDeferred;

    private void refreshSplitHeadersDeferred() {
        mSplitHeaderRefreshScheduled = false;
        if (isActivityActive() && mActivity.isVisible()) {
            mActivity.refreshSplitPaneHeaders();
        }
    }
    private final AtomicInteger mFontLoadGeneration = new AtomicInteger(0);
    private volatile long mLastFontSignature = 0L;
    private volatile boolean mHasAppliedFont = false;
    private volatile Typeface mLastRegular = null;
    private volatile Typeface mLastBold = null;
    private volatile Typeface mLastItalic = null;
    private volatile Typeface mLastBoldItalic = null;
    private volatile Typeface mLastThin = null;

    public TermuxTerminalSessionActivityClient(TermuxActivity activity) {
        this.mActivity = activity;
    }

    /** Returns true while the hosting {@link TermuxActivity} has not started finishing/destroying. */
    public boolean isActivityActive() {
        return mActivity != null && !mActivity.isFinishing() && !mActivity.isDestroyed();
    }

    public TermuxActivity getActivity() {
        return mActivity;
    }

    /**
     * Should be called when mActivity.onCreate() is called
     */
    public void onCreate() {
        // Set terminal fonts and colors
        checkForFontAndColors();
    }

    /**
     * Should be called when mActivity.onStart() is called
     */
    public void onStart() {
        // The service has connected, but data may have changed since we were last in the foreground.
        // Re-claim client ownership first in case a previous activity's onDestroy() raced with creation.
        TermuxService service = mActivity.getTermuxService();
        if (service != null) {
            service.setTermuxTerminalSessionClient(this);
            if (!mActivity.reconcileSplitStateOnStart()) {
                setCurrentSession(getCurrentStoredSessionOrLast());
            }
            updateSessionsForegroundState(true);
            termuxSessionListNotifyUpdated();
        }

        // The current terminal session may have changed while being away, force
        // a refresh of all displayed terminal panes.
        for (TerminalView terminalView : mActivity.getAllVisibleTerminalViews()) {
            terminalView.onScreenUpdated();
        }
    }

    /**
     * Should be called when mActivity.onResume() is called
     */
    public void onResume() {
        syncBellBehaviour();
    }

    /**
     * Should be called when mActivity.onStop() is called
     */
    public void onStop() {
        mMainHandler.removeCallbacks(mSplitHeaderRefreshRunnable);
        mSplitHeaderRefreshScheduled = false;
        TermuxService service = mActivity.getTermuxService();
        if (service == null || service.getTermuxTerminalSessionClient() == this) {
            updateSessionsForegroundState(false);
        }

        // Store current session in shared preferences so that it can be restored later in
        // {@link #onStart} if needed.
        setCurrentStoredSession();

        // Release mBellSoundPool resources, specially to prevent exceptions like the following to be thrown
        // java.util.concurrent.TimeoutException: android.media.SoundPool.finalize() timed out after 10 seconds
        // Bell is not played in background anyways
        // Related: https://stackoverflow.com/a/28708351/14686958
        releaseBellSoundPool();
    }

    /**
     * Should be called when mActivity.reloadActivityStyling() is called
     */
    public void onReloadActivityStyling() {
        // Set terminal fonts and colors
        checkForFontAndColors();
        syncBellBehaviour();
    }



    @Override
    public void onTextChanged(@NonNull TerminalSession changedSession) {
        String scrollMode = changedSession.consumePendingScrollMode();
        if (!mActivity.isVisible()) {
            applyDetachedScrollMode(changedSession, scrollMode);
            return;
        }

        TerminalView terminalView = mActivity.findTerminalViewForSession(changedSession);
        if (terminalView != null) {
            if ("top".equals(scrollMode) && terminalView.mEmulator != null) {
                int topRow = -terminalView.mEmulator.getActiveTranscriptRows();
                terminalView.setTopRow(topRow);
                terminalView.onScreenUpdated(true);
            } else if ("keep".equals(scrollMode)) {
                terminalView.onScreenUpdated(true);
            } else if ("bottom".equals(scrollMode)) {
                terminalView.setTopRow(0);
                terminalView.onScreenUpdated(false);
            } else {
                terminalView.onScreenUpdated();
            }
        } else {
            applyDetachedScrollMode(changedSession, scrollMode);
        }
    }

    private void applyDetachedScrollMode(@NonNull TerminalSession session, @Nullable String scrollMode) {
        if (scrollMode == null) return;
        TerminalEmulator emu = session.getEmulator();
        if (emu == null) return;
        if ("top".equals(scrollMode)) {
            emu.setTopRow(-emu.getActiveTranscriptRows());
        } else if ("bottom".equals(scrollMode)) {
            emu.setTopRow(0);
        }
    }

    @Override
    public void onTitleChanged(@NonNull TerminalSession updatedSession) {
        if (!mActivity.isVisible()) return;

        if (!mActivity.isSessionVisibleInAnyPane(updatedSession)) {
            // Only show toast for sessions not currently visible in any pane, since the user
            // probably consciously caused the title change in a visible pane
            // and don't want an annoying toast for that.
            // Suppress toast when background sessions emit rapid title spinner updates.
            long now = SystemClock.uptimeMillis();
            boolean rapidChurn = (now - mLastBackgroundTitleEventTime) < 2000L;
            mLastBackgroundTitleEventTime = now;
            if (!rapidChurn
                    && !mActivity.getProperties().areTerminalSessionChangeToastsDisabled()
                    && (now - mLastBackgroundTitleToastTime) >= 15000L) {
                mLastBackgroundTitleToastTime = now;
                mActivity.showToast(toToastTitle(updatedSession), false);
            }
        }

        if (mActivity.isSplitPaneVisibleForSession(updatedSession) && !mSplitHeaderRefreshScheduled) {
            mSplitHeaderRefreshScheduled = true;
            mMainHandler.postDelayed(mSplitHeaderRefreshRunnable, 100L);
        }
        termuxSessionListNotifyUpdated();
    }

    @Override
    public void onSessionFinished(@NonNull TerminalSession finishedSession) {
        TermuxService service = mActivity.getTermuxService();

        if (service == null || service.wantsToStop()) {
            // The service wants to stop as soon as possible.
            mActivity.finishActivityIfNotFinishing();
            return;
        }

        TermuxSession termuxSession = service.getTermuxSessionForTerminalSession(finishedSession);
        if (finishedSession.isRemainOnExit()) {
            termuxSessionListNotifyUpdated();
            return;
        }
        boolean isPluginExecutionCommandWithPendingResult = false;
        if (termuxSession != null && termuxSession.getExecutionCommand() != null) {
            isPluginExecutionCommandWithPendingResult = termuxSession.getExecutionCommand().isPluginExecutionCommandWithPendingResult();
            if (isPluginExecutionCommandWithPendingResult)
                Logger.logVerbose(LOG_TAG, "The \"" + finishedSession.mSessionName + "\" session will be force finished automatically since result in pending.");
        }

        if (mActivity.isVisible() && !mActivity.isSessionVisibleInAnyPane(finishedSession)) {
            // Show toast for non-visible sessions that exit.
            // Verify that session was not removed before we got told about it finishing:
            if (termuxSession != null)
                mActivity.showToast(toToastTitle(finishedSession) + " - exited", true);
        }

        if (mActivity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            // On Android TV devices we need to use older behaviour because we may
            // not be able to have multiple launcher icons.
            if (service.getTermuxSessionsSize() > 1 || isPluginExecutionCommandWithPendingResult) {
                removeFinishedSession(finishedSession);
            } else {
                termuxSessionListNotifyUpdated();
            }
        } else {
            // Once we have a separate launcher icon for the failsafe session, it
            // should be safe to auto-close session on exit code '0' or '130'.
            if (finishedSession.getExitStatus() == 0 || finishedSession.getExitStatus() == 130 || isPluginExecutionCommandWithPendingResult) {
                removeFinishedSession(finishedSession);
            } else {
                termuxSessionListNotifyUpdated();
            }
        }
    }

    @Override
    public void onCopyTextToClipboard(@NonNull TerminalSession session, String text) {
        if (!mActivity.isVisible()) return;

        ShareUtils.copyTextToClipboard(mActivity, text);
    }

    @Nullable
    public TerminalView resolvePasteTargetView(@Nullable TerminalSession session) {
        if (!mActivity.isVisible()) return null;

        TerminalSession target = session != null ? session : mActivity.getCurrentSession();
        if (target != null && (!target.isInputEnabled() || target.isHeadlessMode())) {
            return null;
        }

        TerminalView terminalView = (session != null)
            ? mActivity.findTerminalViewForSession(session)
            : mActivity.getTerminalView();
        if (terminalView == null || !terminalView.isInputEnabled()) return null;
        if (target != null && terminalView.getCurrentSession() != target) return null;
        return terminalView;
    }

    @Override
    public void onPasteTextFromClipboard(@Nullable TerminalSession session) {
        TerminalView terminalView = resolvePasteTargetView(session);
        if (terminalView == null || terminalView.mEmulator == null) return;

        String text = ShareUtils.getTextStringFromClipboardIfSet(mActivity, true);
        if (text != null) {
            terminalView.mEmulator.paste(text);
        } else {
            TermuxClipboardImageHelper.pasteClipboardImageAsync(mActivity, terminalView.mEmulator);
        }
    }

    @Override
    public void onBell(@NonNull TerminalSession session) {
        if (!mActivity.isVisible()) return;

        switch (mActivity.getProperties().getBellBehaviour()) {
            case TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_VIBRATE:
                BellHandler.getInstance(mActivity).doBell();
                break;
            case TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_BEEP:
                playBellSound();
                break;
            case TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_IGNORE:
                // Ignore the bell character.
                break;
        }
    }

    private static final String SHELL_NOTIFICATION_CHANNEL_ID = "termux_shell_notifications";
    public static final String EXTRA_NOTIFICATION_SESSION_HANDLE = "com.termux.app.notification_session_handle";
    private final AtomicInteger mShellNotificationId = new AtomicInteger(7000);
    private boolean mShellNotificationChannelCreated = false;

    @Override
    public void onTerminalNotification(@NonNull TerminalSession session, @NonNull String title, @NonNull String message) {
        String resolvedTitle = title.isEmpty() ? mActivity.getString(R.string.application_name) : title;
        String resolvedBody = message.isEmpty() ? resolvedTitle : message;
        if (mActivity.isVisible() && session == mActivity.getCurrentSession()) {
            String toastMsg = title.isEmpty() ? resolvedBody : (resolvedTitle + ": " + resolvedBody);
            mActivity.showToast(toastMsg, false);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            mActivity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            if (mActivity.isVisible()) {
                String toastMsg = title.isEmpty() ? resolvedBody : (resolvedTitle + ": " + resolvedBody);
                mActivity.showToast(toastMsg, false);
            }
            return;
        }
        NotificationManager nm = NotificationUtils.getNotificationManager(mActivity);
        if (nm == null) return;
        if (!mShellNotificationChannelCreated) {
            NotificationUtils.setupNotificationChannel(
                mActivity,
                SHELL_NOTIFICATION_CHANNEL_ID,
                "Terminal Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            );
            mShellNotificationChannelCreated = true;
        }
        int notifId = mShellNotificationId.getAndIncrement();
        Intent contentIntent = new Intent(mActivity, TermuxActivity.class)
            .putExtra(EXTRA_NOTIFICATION_SESSION_HANDLE, session.mHandle)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
            mActivity,
            notifId,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        Notification notification = new Notification.Builder(mActivity, SHELL_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(resolvedTitle)
            .setContentText(resolvedBody)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build();
        nm.notify(notifId, notification);
    }

    @Override
    public void onColorsChanged(@NonNull TerminalSession changedSession) {
        TerminalView targetView = mActivity.findTerminalViewForSession(changedSession);
        if (targetView != null) {
            targetView.invalidate();
        }
        if (mActivity.getCurrentSession() == changedSession)
            updateBackgroundColor();
    }

    @Override
    public void onTerminalCursorStateChange(@NonNull TerminalSession session, boolean enabled) {
        if (session != mActivity.getCurrentSession()) return;
        onTerminalCursorStateChange(enabled);
    }

    @Override
    public void onTerminalCursorStateChange(boolean enabled) {
        // Do not start cursor blinking thread if activity is not visible
        if (enabled && !mActivity.isVisible()) {
            Logger.logVerbose(LOG_TAG, "Ignoring call to start cursor blinking since activity is not visible");
            return;
        }

        // If cursor is to enabled now, then start cursor blinking if blinking is enabled
        // otherwise stop cursor blinking
        TerminalView terminalView = mActivity.getTerminalView();
        if (terminalView != null) {
            terminalView.setTerminalCursorBlinkerState(enabled, false);
        }
    }

    @Override
    public void setTerminalShellPid(@NonNull TerminalSession terminalSession, int pid) {
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return;
        
        TermuxSession termuxSession = service.getTermuxSessionForTerminalSession(terminalSession);
        if (termuxSession != null)
            termuxSession.getExecutionCommand().mPid = pid;
    }


    /**
     * Should be called when mActivity.onResetTerminalSession() is called
     */
    public void onResetTerminalSession() {
        // Ensure blinker starts again after reset if cursor blinking was disabled before reset like
        // with "tput civis" which would have called onTerminalCursorStateChange()
        TerminalView terminalView = mActivity.getTerminalView();
        if (terminalView != null) {
            terminalView.setTerminalCursorBlinkerState(true, true);
        }
    }



    @Override
    public Integer getTerminalCursorStyle() {
        return mActivity.getProperties().getTerminalCursorStyle();
    }

    @Override
    public boolean isTerminalBoldAsBrightEnabled() {
        return mActivity.getPreferences() == null || mActivity.getPreferences().isTerminalBoldAsBrightEnabled();
    }



    public synchronized void syncBellBehaviour() {
        if (mActivity.getProperties() != null
            && mActivity.getProperties().getBellBehaviour() == TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_BEEP) {
            loadBellSoundPool();
        } else {
            releaseBellSoundPool();
        }
    }

    /** Load mBellSoundPool */
    private synchronized void loadBellSoundPool() {
        if (mBellSoundPool == null) {
            SoundPool pool = new SoundPool.Builder().setMaxStreams(1).setAudioAttributes(
                new AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build()).build();

            mBellSoundLoaded = false;
            mPendingBellPlay = false;
            pool.setOnLoadCompleteListener((soundPool, sampleId, status) -> {
                synchronized (TermuxTerminalSessionActivityClient.this) {
                    if (soundPool == mBellSoundPool && sampleId == mBellSoundId && status == 0) {
                        mBellSoundLoaded = true;
                        if (mPendingBellPlay) {
                            mPendingBellPlay = false;
                            mLastBellBeepTimeMs = SystemClock.uptimeMillis();
                            soundPool.play(mBellSoundId, 1.f, 1.f, 1, 0, 1.f);
                        }
                    }
                }
            });

            try {
                mBellSoundId = pool.load(mActivity, com.termux.shared.R.raw.bell, 1);
                mBellSoundPool = pool;
            } catch (Exception e) {
                // Catch java.lang.RuntimeException: Unable to resume activity {com.termux/com.termux.app.TermuxActivity}: android.content.res.Resources$NotFoundException: File res/raw/bell.ogg from drawable resource ID
                Logger.logStackTraceWithMessage(LOG_TAG, "Failed to load bell sound pool", e);
                try {
                    pool.release();
                } catch (Exception ignored) {
                }
                mBellSoundPool = null;
                mBellSoundId = 0;
                mBellSoundLoaded = false;
                mPendingBellPlay = false;
            }
        }
    }

    private synchronized void playBellSound() {
        long now = SystemClock.uptimeMillis();
        if (now - mLastBellBeepTimeMs < MIN_BEEP_INTERVAL_MS) {
            return;
        }
        loadBellSoundPool();
        if (mBellSoundPool != null && mBellSoundId != 0) {
            if (mBellSoundLoaded) {
                mLastBellBeepTimeMs = now;
                mBellSoundPool.play(mBellSoundId, 1.f, 1.f, 1, 0, 1.f);
            } else {
                mPendingBellPlay = true;
            }
        }
    }

    /** Release mBellSoundPool resources */
    public synchronized void releaseBellSoundPool() {
        mBellSoundLoaded = false;
        mPendingBellPlay = false;
        if (mBellSoundPool != null) {
            mBellSoundPool.release();
            mBellSoundPool = null;
            mBellSoundId = 0;
        }
    }



    /** Try switching to session. */
    public void setCurrentSession(TerminalSession session) {
        if (session == null) return;

        TerminalSession previousSession = mActivity.getCurrentSession();
        session.updateTerminalSessionClient(this);
        mActivity.onSessionSelected(session);
        TerminalSession afterSession = mActivity.getCurrentSession();
        if (afterSession != previousSession) {
            notifyOfSessionChange();
            termuxSessionListNotifyUpdated();
        }
        setCurrentStoredSession();
        updateSessionsForegroundState(mActivity.isVisible());
        updateBackgroundColor();
    }

    /** Called by TermuxActivity after applying a multi-pane split layout. */
    public void afterSplitLayoutApplied(@NonNull TerminalSession activeSession) {
        afterSplitLayoutApplied(activeSession, true);
    }

    /** Called by TermuxActivity after applying a multi-pane split layout. */
    public void afterSplitLayoutApplied(@NonNull TerminalSession activeSession, boolean notifyChange) {
        if (notifyChange) {
            notifyOfSessionChange();
        }
        setCurrentStoredSession();
        termuxSessionListNotifyUpdated();
        updateSessionsForegroundState(mActivity.isVisible());
        updateBackgroundColor();
    }

    private void updateSessionsForegroundState(boolean activityVisible) {
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return;

        List<TermuxSession> sessions = service.getTermuxSessions();
        for (int i = 0; i < sessions.size(); i++) {
            TerminalSession ts = sessions.get(i).getTerminalSession();
            if (ts != null) {
                ts.setForeground(activityVisible && mActivity.isSessionVisibleInAnyPane(ts));
            }
        }
    }

    void notifyOfSessionChange() {
        if (!mActivity.isVisible()) return;

        if (mActivity.getProperties() != null && !mActivity.getProperties().areTerminalSessionChangeToastsDisabled()) {
            TerminalSession session = mActivity.getCurrentSession();
            mActivity.showToast(toToastTitle(session), false);
        }
    }

    public void switchToSession(boolean forward) {
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return;

        TerminalSession currentTerminalSession = mActivity.getCurrentSession();
        int index = service.getIndexOfSession(currentTerminalSession);
        int size = service.getTermuxSessionsSize();
        if (forward) {
            if (++index >= size) index = 0;
        } else {
            if (--index < 0) index = size - 1;
        }

        TermuxSession termuxSession = service.getTermuxSession(index);
        if (termuxSession != null)
            setCurrentSession(termuxSession.getTerminalSession());
    }

    public void switchToSession(int index) {
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return;

        TermuxSession termuxSession = service.getTermuxSession(index);
        if (termuxSession != null)
            setCurrentSession(termuxSession.getTerminalSession());
    }

    public void renameSession(final TerminalSession sessionToRename) {
        if (sessionToRename == null) return;

        com.termux.app.ui.terminal.TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (bridge != null) {
            bridge.showRenameSessionDialog(sessionToRename);
        }
    }

    public void setSessionName(TerminalSession sessionToRename, String text) {
        if (sessionToRename == null) return;
        sessionToRename.mSessionName = text;
        TermuxService service = mActivity.getTermuxService();
        if (service != null) {
            TermuxSession termuxSession = service.getTermuxSessionForTerminalSession(sessionToRename);
            if (termuxSession != null)
                termuxSession.getExecutionCommand().shellName = text;
        }
        if (mActivity.isSplitPaneVisibleForSession(sessionToRename)) {
            mActivity.refreshSplitPaneHeaders();
        }
        termuxSessionListNotifyUpdated();
    }

    /**
     * Creates a new {@link TerminalSession} for filling an empty split pane without
     * altering the currently focused single-pane session or closing the drawer prematurely.
     */
    @Nullable
    public TerminalSession createAdditionalSessionForSplit() {
        return createSessionWithOptions(
            TerminalSession.SessionMode.SHELL,
            true,
            false,
            null,
            null,
            null,
            false
        );
    }

    /**
     * Creates a new {@link TerminalSession} with explicit mode/input/remainOnExit options
     * without altering the currently focused session.
     */
    @Nullable
    public TerminalSession createSessionWithOptions(@NonNull TerminalSession.SessionMode mode,
                                                    boolean inputEnabled,
                                                    boolean remainOnExit,
                                                    @Nullable String sessionName,
                                                    @Nullable String explicitTitle,
                                                    @Nullable String execCommand,
                                                    boolean showMaxDialog) {
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return null;

        if (service.getTermuxSessionsSize() >= MAX_SESSIONS) {
            if (showMaxDialog && !mActivity.isFinishing() && !mActivity.isDestroyed()) {
                com.termux.app.ui.terminal.TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
                if (bridge != null) {
                    bridge.showMaxSessionsDialog(MAX_SESSIONS);
                }
            }
            return null;
        }

        TermuxSession newTermuxSession;
        if (mode == TerminalSession.SessionMode.VIEWER) {
            newTermuxSession = service.createViewerTermuxSession(sessionName, inputEnabled);
        } else if (mode == TerminalSession.SessionMode.MEDIA) {
            newTermuxSession = service.createMediaTermuxSession(sessionName, execCommand);
        } else {
            TerminalSession currentSession = mActivity.getCurrentSession();
            String workingDirectory = (currentSession == null)
                ? mActivity.getProperties().getDefaultWorkingDirectory()
                : currentSession.getCwd();
            if (mode == TerminalSession.SessionMode.EXEC) {
                newTermuxSession = service.createExecTermuxSession(execCommand, workingDirectory, sessionName, inputEnabled, remainOnExit);
            } else {
                newTermuxSession = service.createTermuxSession(null, null, null, workingDirectory, false, sessionName);
            }
        }
        if (newTermuxSession == null) return null;

        TerminalSession created = newTermuxSession.getTerminalSession();
        if (created != null) {
            created.setSessionMode(mode);
            created.setInputEnabled(inputEnabled);
            created.setRemainOnExit(remainOnExit);
            if (explicitTitle != null && !explicitTitle.trim().isEmpty()) {
                created.setExplicitTitle(explicitTitle.trim());
            }
        }
        return created;
    }

    private void renameSession(TerminalSession sessionToRename, String text) {
        setSessionName(sessionToRename, text);
    }

    public void addNewSession(boolean isFailSafe, String sessionName) {
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return;

        if (service.getTermuxSessionsSize() >= MAX_SESSIONS) {
            if (!mActivity.isFinishing() && !mActivity.isDestroyed()) {
                com.termux.app.ui.terminal.TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
                if (bridge != null) {
                    bridge.showMaxSessionsDialog(MAX_SESSIONS);
                }
            }
        } else {
            TerminalSession currentSession = mActivity.getCurrentSession();

            String workingDirectory;
            if (currentSession == null) {
                workingDirectory = mActivity.getProperties().getDefaultWorkingDirectory();
            } else {
                workingDirectory = currentSession.getCwd();
            }

            TermuxSession newTermuxSession = service.createTermuxSession(null, null, null, workingDirectory, isFailSafe, sessionName);
            if (newTermuxSession == null) return;

            TerminalSession newTerminalSession = newTermuxSession.getTerminalSession();
            setCurrentSession(newTerminalSession);

            androidx.drawerlayout.widget.DrawerLayout drawer = mActivity.getDrawer();
            if (drawer != null) drawer.closeDrawers();
        }
    }

    public void setCurrentStoredSession() {
        if (mActivity.getPreferences() == null) return;
        TerminalSession currentSession = mActivity.getCurrentSession();
        if (currentSession != null)
            mActivity.getPreferences().setCurrentSession(currentSession.mHandle);
        else
            mActivity.getPreferences().setCurrentSession(null);
    }

    /** The current session as stored or the last one if that does not exist. */
    public TerminalSession getCurrentStoredSessionOrLast() {
        TerminalSession stored = getCurrentStoredSession();

        if (stored != null) {
            // If a stored session is in the list of currently running sessions, then return it
            return stored;
        } else {
            // Else return the last input-enabled session, or last session if none accept input
            TermuxService service = mActivity.getTermuxService();
            if (service == null) return null;

            List<TermuxSession> sessions = service.getTermuxSessions();
            for (int i = sessions.size() - 1; i >= 0; i--) {
                TerminalSession ts = sessions.get(i).getTerminalSession();
                if (ts != null && ts.isInputEnabled()) {
                    return ts;
                }
            }
            TermuxSession termuxSession = service.getLastTermuxSession();
            if (termuxSession != null)
                return termuxSession.getTerminalSession();
            else
                return null;
        }
    }

    private TerminalSession getCurrentStoredSession() {
        if (mActivity.getPreferences() == null) return null;
        String sessionHandle = mActivity.getPreferences().getCurrentSession();

        // If no session is stored in shared preferences
        if (sessionHandle == null)
            return null;

        // Check if the session handle found matches one of the currently running sessions
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return null;

        return service.getTerminalSessionForHandle(sessionHandle);
    }

    public void removeFinishedSession(TerminalSession finishedSession) {
        // Return pressed with finished session - remove it.
        TermuxService service = mActivity.getTermuxService();
        if (service == null || finishedSession == null) return;

        int index = service.getIndexOfSession(finishedSession);
        if (index < 0) return;

        int sizeBeforeRemove = service.getTermuxSessionsSize();
        TerminalSession fallbackSession = null;
        if (sizeBeforeRemove > 1) {
            int fallbackIndex = (index + 1 < sizeBeforeRemove) ? (index + 1) : (index - 1);
            TermuxSession nextTermux = service.getTermuxSession(fallbackIndex);
            if (nextTermux != null) {
                fallbackSession = nextTermux.getTerminalSession();
            }
        }

        if (mActivity.isSessionVisibleInAnyPane(finishedSession)) {
            mActivity.onSessionRemovedFromService(finishedSession, fallbackSession);
        } else {
            mActivity.prunePreZoomSplitState(finishedSession.mHandle);
            mActivity.clearMediaPlaybackState(finishedSession.mHandle);
            if (finishedSession == mActivity.getCurrentSession()) {
                if (fallbackSession != null && fallbackSession != finishedSession) {
                    setCurrentSession(fallbackSession);
                } else {
                    TerminalView terminalView = mActivity.getTerminalView();
                    if (terminalView != null && terminalView.getCurrentSession() == finishedSession) {
                        terminalView.attachSession(null);
                    }
                }
            }
        }

        int removedIndex = service.removeTermuxSession(finishedSession);
        if (removedIndex < 0) return;

        int sizeAfterRemove = service.getTermuxSessionsSize();
        if (sizeAfterRemove == 0) {
            // There are no sessions to show, so finish the activity.
            mActivity.finishActivityIfNotFinishing();
        } else {
            mActivity.refreshSplitPaneHeaders();
            termuxSessionListNotifyUpdated();
        }
    }

    public void removeSession(TerminalSession session) {
        removeFinishedSession(session);
    }

    public void termuxSessionListNotifyUpdated() {
        mActivity.termuxSessionListNotifyUpdated();
    }


    String toToastTitle(TerminalSession session) {
        TermuxService service = mActivity.getTermuxService();
        if (service == null) return null;

        final int indexOfSession = service.getIndexOfSession(session);
        if (indexOfSession < 0) return null;
        StringBuilder toastTitle = new StringBuilder("[" + (indexOfSession + 1) + "]");
        if (!TextUtils.isEmpty(session.mSessionName)) {
            toastTitle.append(" ").append(session.mSessionName);
        }
        String title = session.getTitle();
        if (!TextUtils.isEmpty(title)) {
            // Space to "[${NR}] or newline after session name:
            toastTitle.append(session.mSessionName == null ? " " : "\n");
            toastTitle.append(title);
        }
        return toastTitle.toString();
    }


    private static Typeface buildVariableVariant(File fontFile, String variationSettings) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null;
        try {
            return new Typeface.Builder(fontFile).setFontVariationSettings(variationSettings).build();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void ensureDefaultAssetFontsLoaded(Context context) {
        if (sAssetFontsLoaded) return;
        try {
            sAssetRegular = Typeface.createFromAsset(context.getAssets(), "fonts/JetBrainsMonoNerdFont-Regular.ttf");
        } catch (Exception e) {
            sAssetRegular = Typeface.MONOSPACE;
        }
        sAssetBold = null;
        sAssetItalic = null;
        sAssetBoldItalic = null;
        sAssetThin = null;
        sAssetFontsLoaded = true;
    }

    public void checkForFontAndColors() {
        reloadColors();
        reloadFont(false);
    }

    public void reloadColors() {
        try {
            NativeStyling.loadActivePalette(
                TermuxConstants.TERMUX_DATA_HOME_DIR_PATH,
                TerminalColors.COLOR_SCHEME.mDefaultColors
            );

            TerminalSession currentSession = mActivity.getCurrentSession();
            boolean resetCurrent = false;
            TermuxService service = mActivity.getTermuxService();
            if (service != null) {
                List<TermuxSession> sessions = service.getTermuxSessions();
                if (sessions != null) {
                    for (int i = 0; i < sessions.size(); i++) {
                        TerminalSession ts = sessions.get(i).getTerminalSession();
                        if (ts != null && ts.getEmulator() != null) {
                            ts.getEmulator().mColors.reset();
                            if (ts == currentSession) {
                                resetCurrent = true;
                            }
                        }
                    }
                }
            }
            if (!resetCurrent && currentSession != null && currentSession.getEmulator() != null) {
                currentSession.getEmulator().mColors.reset();
            }

            updateBackgroundColor();
            for (TerminalView terminalView : mActivity.getAllVisibleTerminalViews()) {
                terminalView.invalidate();
            }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Error in reloadColors()", e);
        }
    }

    public void reloadFont(boolean force) {
        final int generation = mFontLoadGeneration.incrementAndGet();
        final boolean prevApplied = mHasAppliedFont;
        final long prevSignature = mLastFontSignature;
        final Context appContext = mActivity.getApplicationContext();

        sFontLoadExecutor.execute(() -> {
            try {
                long[] meta = new long[3];
                String[] paths = NativeStyling.inspectFontState(TermuxConstants.TERMUX_DATA_HOME_DIR_PATH, meta);
                long signature = meta[0];
                boolean hasCustomFont = meta[1] == 1L;
                boolean isVariableFont = meta[2] == 1L;

                if (!force && prevApplied && signature == prevSignature) {
                    return;
                }

                Typeface regularTypeface = null;
                Typeface boldTypeface = null;
                Typeface italicTypeface = null;
                Typeface boldItalicTypeface = null;
                Typeface thinTypeface = null;
                File customRegularFile = null;

                if (hasCustomFont && paths != null && paths.length >= 5 && paths[0] != null) {
                    try {
                        File fontFile = new File(paths[0]);
                        regularTypeface = Typeface.createFromFile(fontFile);
                        customRegularFile = fontFile;
                        boldTypeface = paths[1] != null ? Typeface.createFromFile(paths[1]) : null;
                        italicTypeface = paths[2] != null ? Typeface.createFromFile(paths[2]) : null;
                        boldItalicTypeface = paths[3] != null ? Typeface.createFromFile(paths[3]) : null;
                        thinTypeface = paths[4] != null ? Typeface.createFromFile(paths[4]) : null;

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isVariableFont) {
                            if (thinTypeface == null) {
                                thinTypeface = buildVariableVariant(fontFile, "'wght' 300");
                            }
                            if (boldTypeface == null) {
                                boldTypeface = buildVariableVariant(fontFile, "'wght' 700");
                            }
                            if (italicTypeface == null) {
                                italicTypeface = buildVariableVariant(fontFile, "'wght' 400, 'ital' 1");
                                if (italicTypeface == null) {
                                    italicTypeface = buildVariableVariant(fontFile, "'wght' 400, 'slnt' -10");
                                }
                            }
                            if (boldItalicTypeface == null) {
                                boldItalicTypeface = buildVariableVariant(fontFile, "'wght' 700, 'ital' 1");
                                if (boldItalicTypeface == null) {
                                    boldItalicTypeface = buildVariableVariant(fontFile, "'wght' 700, 'slnt' -10");
                                }
                            }
                        }
                    } catch (Exception e) {
                        Logger.logStackTraceWithMessage(LOG_TAG, "Failed loading custom font, falling back to default", e);
                        regularTypeface = null;
                        customRegularFile = null;
                    }
                }

                if (regularTypeface == null) {
                    ensureDefaultAssetFontsLoaded(appContext);
                    regularTypeface = sAssetRegular;
                    boldTypeface = sAssetBold;
                    italicTypeface = sAssetItalic;
                    boldItalicTypeface = sAssetBoldItalic;
                    thinTypeface = sAssetThin;
                }

                byte[] loadedAssetFontBytes = null;
                boolean shouldSetDefaultAssetBytes = false;
                if (customRegularFile == null && regularTypeface == sAssetRegular && regularTypeface != Typeface.MONOSPACE) {
                    if (TerminalFontMetrics.getActiveSignature() != DEFAULT_ASSET_FONT_SIGNATURE) {
                        try (InputStream is = appContext.getAssets().open(DEFAULT_ASSET_FONT_PATH)) {
                            byte[] fontBytes = new byte[is.available() > 0 ? is.available() : 65536];
                            int total = 0;
                            int n;
                            while ((n = is.read(fontBytes, total, fontBytes.length - total)) != -1) {
                                total += n;
                                if (total == fontBytes.length) {
                                    fontBytes = java.util.Arrays.copyOf(fontBytes, fontBytes.length * 2);
                                }
                            }
                            if (total > 0) {
                                loadedAssetFontBytes = total == fontBytes.length ? fontBytes : java.util.Arrays.copyOf(fontBytes, total);
                                shouldSetDefaultAssetBytes = true;
                            }
                        } catch (Exception e) {
                            Logger.logStackTraceWithMessage(LOG_TAG, "Failed loading default font metrics", e);
                        }
                    }
                }

                final Typeface finalRegular = regularTypeface;
                final Typeface finalBold = boldTypeface;
                final Typeface finalItalic = italicTypeface;
                final Typeface finalBoldItalic = boldItalicTypeface;
                final Typeface finalThin = thinTypeface;
                final File finalCustomRegularFile = customRegularFile;
                final byte[] finalAssetFontBytes = loadedAssetFontBytes;
                final boolean finalShouldSetDefaultAssetBytes = shouldSetDefaultAssetBytes;
                final boolean finalUseAssetRegular = (customRegularFile == null && regularTypeface == sAssetRegular && regularTypeface != Typeface.MONOSPACE);

                mMainHandler.post(() -> {
                    if (mFontLoadGeneration.get() != generation || !isActivityActive()) {
                        return;
                    }
                    if (finalCustomRegularFile != null) {
                        TerminalFontMetrics.setActiveFontFile(
                            finalCustomRegularFile.getAbsolutePath(),
                            signature == 0L ? 1L : signature
                        );
                    } else if (finalUseAssetRegular) {
                        if (finalShouldSetDefaultAssetBytes && finalAssetFontBytes != null) {
                            TerminalFontMetrics.setActiveFontBytes(finalAssetFontBytes, DEFAULT_ASSET_FONT_SIGNATURE);
                        }
                    } else {
                        TerminalFontMetrics.clearActiveFont();
                    }

                    mLastFontSignature = signature;
                    mHasAppliedFont = true;
                    mLastRegular = finalRegular;
                    mLastBold = finalBold;
                    mLastItalic = finalItalic;
                    mLastBoldItalic = finalBoldItalic;
                    mLastThin = finalThin;
                    for (TerminalView terminalView : mActivity.getAllPooledTerminalViews()) {
                        terminalView.setTypefaces(finalRegular, finalBold, finalItalic, finalBoldItalic, finalThin);
                    }
                });
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Error in reloadFont()", e);
            }
        });
    }

    public void applyCurrentTypefacesTo(@Nullable TerminalView view) {
        if (view == null || !mHasAppliedFont || mLastRegular == null) return;
        view.setTypefaces(mLastRegular, mLastBold, mLastItalic, mLastBoldItalic, mLastThin);
    }

    public void updateBackgroundColor() {
        if (!mActivity.isVisible()) return;
        TerminalSession session = mActivity.getCurrentSession();
        if (session != null && session.getEmulator() != null) {
            mActivity.getWindow().getDecorView().setBackgroundColor(session.getEmulator().mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND]);
        }
        mActivity.syncToolbarWithTerminalColors();
    }

}
