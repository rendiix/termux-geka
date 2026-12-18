package com.termux.app;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.IntentCompat;

import com.termux.R;
import com.termux.app.event.SystemEventReceiver;
import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.app.terminal.TermuxTerminalSessionServiceClient;
import com.termux.app.terminal.split.SplitPaneLayoutEngine;
import com.termux.app.terminal.split.SplitPaneState;
import com.termux.app.terminal.split.TermuxPaneIpcServer;
import com.termux.shared.termux.plugins.TermuxPluginUtils;
import com.termux.shared.data.IntentUtils;
import com.termux.shared.net.uri.UriUtils;
import com.termux.shared.errors.Errno;
import com.termux.shared.shell.ShellUtils;
import com.termux.shared.shell.command.runner.app.AppShell;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;
import com.termux.shared.termux.shell.TermuxShellUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.shared.termux.shell.TermuxShellManager;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.termux.terminal.TermuxTerminalSessionClientBase;
import com.termux.shared.logger.Logger;
import com.termux.shared.notification.NotificationUtils;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.data.DataUtils;
import com.termux.shared.shell.command.ExecutionCommand;
import com.termux.shared.shell.command.ExecutionCommand.Runner;
import com.termux.shared.shell.command.ExecutionCommand.ShellCreateMode;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A service holding a list of {@link TermuxSession} in {@link TermuxShellManager#mTermuxSessions} and background {@link AppShell}
 * in {@link TermuxShellManager#mTermuxTasks}, showing a foreground notification while running so that it is not terminated.
 * The user interacts with the session through {@link TermuxActivity}, but this service may outlive
 * the activity when the user or the system disposes of the activity. In that case the user may
 * restart {@link TermuxActivity} later to yet again access the sessions.
 * <p/>
 * In order to keep both terminal sessions and spawned processes (who may outlive the terminal sessions) alive as long
 * as wanted by the user this service is a foreground service, {@link Service#startForeground(int, Notification)}.
 * <p/>
 * Optionally may hold a wake and a wifi lock, in which case that is shown in the notification - see
 * {@link #buildNotification()}.
 */
public final class TermuxService extends Service implements AppShell.AppShellClient, TermuxSession.TermuxSessionClient {

    /** This service is only bound from inside the same process and never uses IPC. */
    class LocalBinder extends Binder {
        public final TermuxService service = TermuxService.this;
    }

    private final IBinder mBinder = new LocalBinder();

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mPaneIpcIoExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TermuxPaneIpcIo");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean mDestroyed = new AtomicBoolean(false);
    private volatile TermuxServicePaneIpcBridge mPaneIpcBridge;
    private volatile TermuxPaneIpcServer mPaneIpcServer;
    private volatile SplitPaneState mSplitPaneState;
    private static volatile SplitPaneState sLastSplitPaneState;
    private volatile SplitPaneState mPreZoomSplitPaneState;
    private static volatile SplitPaneState sLastPreZoomSplitPaneState;


    /** The full implementation of the {@link TerminalSessionClient} interface to be used by {@link TerminalSession}
     * that holds activity references for activity related functions.
     * Note that the service may often outlive the activity, so need to clear this reference.
     */
    private volatile TermuxTerminalSessionActivityClient mTermuxTerminalSessionActivityClient;

    /** The basic implementation of the {@link TerminalSessionClient} interface to be used by {@link TerminalSession}
     * that does not hold activity references and only a service reference.
     */
    private final TermuxTerminalSessionServiceClient mTermuxTerminalSessionServiceClient = new TermuxTerminalSessionServiceClient(this);

    /**
     * Termux app shared properties manager, loaded from termux.properties
     */
    private TermuxAppSharedProperties mProperties;

    /**
     * Termux app shell manager
     */
    private TermuxShellManager mShellManager;

    /** The wake lock and wifi lock are always acquired and released together. */
    private volatile PowerManager.WakeLock mWakeLock;
    private volatile WifiManager.WifiLock mWifiLock;

    /** If the user has executed the {@link TERMUX_SERVICE#ACTION_STOP_SERVICE} intent. */
    volatile boolean mWantsToStop = false;

    private boolean mIsForeground = false;
    private int mLastNotifSessionCount = -1;
    private int mLastNotifTaskCount = -1;
    private boolean mLastNotifWakeLockHeld = false;

    private static final String LOG_TAG = "TermuxService";

    @Override
    public void onCreate() {
        Logger.logVerbose(LOG_TAG, "onCreate");

        // Get Termux app SharedProperties without loading from disk since TermuxApplication handles
        // load and TermuxActivity handles reloads
        mProperties = TermuxAppSharedProperties.getProperties();

        mShellManager = TermuxShellManager.init(this);
        if (mSplitPaneState == null) {
            SplitPaneState hydrated = sLastSplitPaneState;
            if (hydrated == null) {
                hydrated = loadSplitPaneStateFromPreferences();
                if (hydrated != null) {
                    sLastSplitPaneState = hydrated;
                }
            }
            mSplitPaneState = hydrated;
        }
        if (mPreZoomSplitPaneState == null) {
            mPreZoomSplitPaneState = sLastPreZoomSplitPaneState;
        }

        runStartForeground();

        SystemEventReceiver.registerPackageUpdateEvents(this);

        TermuxServicePaneIpcBridge bridge = new TermuxServicePaneIpcBridge(this, mHandler, mDestroyed);
        mPaneIpcBridge = bridge;
        TermuxPaneIpcServer server = new TermuxPaneIpcServer(new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH), bridge);
        mPaneIpcServer = server;
        mPaneIpcIoExecutor.execute(() -> {
            if (mDestroyed.get()) return;
            server.start();
            if (mDestroyed.get()) {
                server.stop();
            }
        });
    }

    @SuppressLint("Wakelock")
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Logger.logDebug(LOG_TAG, "onStartCommand");

        // Run again only if not yet foregrounded
        if (!mIsForeground) {
            runStartForeground();
        }

        String action = null;
        if (intent != null) {
            Logger.logVerboseExtended(LOG_TAG, "Intent Received:\n" + IntentUtils.getIntentString(intent));
            action = intent.getAction();
        }

        if (action != null) {
            switch (action) {
                case TERMUX_SERVICE.ACTION_STOP_SERVICE:
                    Logger.logDebug(LOG_TAG, "ACTION_STOP_SERVICE intent received");
                    actionStopService();
                    break;
                case TERMUX_SERVICE.ACTION_WAKE_LOCK:
                    Logger.logDebug(LOG_TAG, "ACTION_WAKE_LOCK intent received");
                    actionAcquireWakeLock();
                    break;
                case TERMUX_SERVICE.ACTION_WAKE_UNLOCK:
                    Logger.logDebug(LOG_TAG, "ACTION_WAKE_UNLOCK intent received");
                    actionReleaseWakeLock(true);
                    break;
                case TERMUX_SERVICE.ACTION_SERVICE_EXECUTE:
                    Logger.logDebug(LOG_TAG, "ACTION_SERVICE_EXECUTE intent received");
                    actionServiceExecute(intent);
                    break;
                default:
                    Logger.logError(LOG_TAG, "Invalid action: \"" + action + "\"");
                    break;
            }
        }

        // If this service really do get killed, there is no point restarting it automatically - let the user do on next
        // start of {@link Term):
        return Service.START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        Logger.logVerbose(LOG_TAG, "onDestroy");
        mDestroyed.set(true);

        if (mPaneIpcServer != null) {
            mPaneIpcServer.stop();
            mPaneIpcServer = null;
        }
        mPaneIpcIoExecutor.shutdownNow();

        mHandler.removeCallbacksAndMessages(null);
        if (mPaneIpcBridge != null) {
            mPaneIpcBridge.releasePendingMainSyncLatches();
            mPaneIpcBridge = null;
        }
        unsetTermuxTerminalSessionClient();
        mSplitPaneState = null;
        mPreZoomSplitPaneState = null;

        TermuxShellUtils.clearTermuxTMPDIR(true);

        actionReleaseWakeLock(false);
        if (!mWantsToStop)
            killAllTermuxExecutionCommands();
        if (mWantsToStop || isTermuxSessionsEmpty()) {
            sLastSplitPaneState = null;
            sLastPreZoomSplitPaneState = null;
            persistSplitPaneStateToPreferences(null, false);
        }

        TermuxShellManager.onAppExit(this);

        SystemEventReceiver.unregisterPackageUpdateEvents(this);

        runStopForeground();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        Logger.logDebug(LOG_TAG, "onTaskRemoved");
        SplitPaneState preZoom = getSavedPreZoomSplitPaneState();
        SplitPaneState state = (preZoom != null && preZoom.isSplitMode()) ? preZoom : getSavedSplitPaneState();
        if (state != null) {
            persistSplitPaneStateToPreferences(state, true);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        Logger.logVerbose(LOG_TAG, "onBind");
        return mBinder;
    }

    @Override
    public synchronized boolean onUnbind(Intent intent) {
        Logger.logVerbose(LOG_TAG, "onUnbind");

        // Since we cannot rely on {@link TermuxActivity.onDestroy()} to always complete,
        // we unset clients here as well if it failed, so that we do not leave service and session
        // clients with references to the activity.
        TermuxTerminalSessionActivityClient client = mTermuxTerminalSessionActivityClient;
        if (client != null && !client.isActivityActive())
            unsetTermuxTerminalSessionClient(client);
        return false;
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (mDestroyed.get() || mShellManager == null) return;
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            boolean trimForeground = (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            List<TermuxSession> sessions;
            synchronized (mShellManager.mTermuxSessions) {
                sessions = new ArrayList<>(mShellManager.mTermuxSessions);
            }
            for (int i = 0; i < sessions.size(); i++) {
                TerminalSession ts = sessions.get(i).getTerminalSession();
                if (ts == null) continue;
                if (trimForeground || !ts.isForeground()) {
                    TerminalEmulator emu = ts.getEmulator();
                    if (emu != null) {
                        emu.trimMemory(true);
                    }
                }
            }
        }
    }

    /** Make service run in foreground mode. */
    private void runStartForeground() {
        setupNotificationChannel();
        int sessionCount = getTermuxSessionsSize();
        int taskCount;
        synchronized (mShellManager.mTermuxTasks) {
            taskCount = mShellManager.mTermuxTasks.size();
        }
        boolean wakeLockHeld = mWakeLock != null;
        Notification notification = buildNotification(sessionCount, taskCount, wakeLockHeld);
        if (notification != null) {
            startForeground(TermuxConstants.TERMUX_APP_NOTIFICATION_ID, notification);
            mIsForeground = true;
            mLastNotifSessionCount = sessionCount;
            mLastNotifTaskCount = taskCount;
            mLastNotifWakeLockHeld = wakeLockHeld;
        }
    }

    /** Make service leave foreground mode. */
    private void runStopForeground() {
        mIsForeground = false;
        mLastNotifSessionCount = -1;
        stopForeground(true);
    }

    /** Request to stop service. */
    private void requestStopService() {
        Logger.logDebug(LOG_TAG, "Requesting to stop service");
        runStopForeground();
        stopSelf();
    }

    /** Process action to stop service. */
    private void actionStopService() {
        mWantsToStop = true;
        setSavedPreZoomSplitPaneState(null);
        setSavedSplitPaneState(null, true);
        killAllTermuxExecutionCommands();
        requestStopService();
    }

    /** Kill all TermuxSessions and TermuxTasks by sending SIGKILL to their processes.
     *
     * For TermuxSessions, all sessions will be killed, whether user manually exited Termux or if
     * onDestroy() was directly called because of unintended shutdown. The processing of results
     * will only be done if user manually exited termux or if the session was started by a plugin
     * which **expects** the result back via a pending intent.
     *
     * For TermuxTasks, only tasks that were started by a plugin which **expects** the result
     * back via a pending intent will be killed, whether user manually exited Termux or if
     * onDestroy() was directly called because of unintended shutdown. The processing of results
     * will always be done for the tasks that are killed. The remaining processes will keep on
     * running until the termux app process is killed by android, like by OOM, so we let them run
     * as long as they can.
     *
     * Some plugin execution commands may not have been processed and added to mTermuxSessions and
     * mTermuxTasks lists before the service is killed, so we maintain a separate
     * mPendingPluginExecutionCommands list for those, so that we can notify the pending intent
     * creators that execution was cancelled.
     *
     * Note that if user didn't manually exit Termux and if onDestroy() was directly called because
     * of unintended shutdown, like android deciding to kill the service, then there will be no
     * guarantee that onDestroy() will be allowed to finish and termux app process may be killed before
     * it has finished. This means that in those cases some results may not be sent back to their
     * creators for plugin commands but we still try to process whatever results can be processed
     * despite the unreliable behaviour of onDestroy().
     *
     * Note that if don't kill the processes started by plugins which **expect** the result back
     * and notify their creators that they have been killed, then they may get stuck waiting for
     * the results forever like in case of commands started by Termux:Tasker or RUN_COMMAND intent,
     * since once TermuxService has been killed, no result will be sent back. They may still get
     * stuck if termux app process gets killed, so for this case reasonable timeout values should
     * be used, like in Tasker for the Termux:Tasker actions.
     *
     * We make copies of each list since items are removed inside the loop.
     */
    private synchronized void killAllTermuxExecutionCommands() {
        boolean processResult;

        List<TermuxSession> termuxSessions;
        synchronized (mShellManager.mTermuxSessions) {
            termuxSessions = new ArrayList<>(mShellManager.mTermuxSessions);
        }
        List<AppShell> termuxTasks;
        synchronized (mShellManager.mTermuxTasks) {
            termuxTasks = new ArrayList<>(mShellManager.mTermuxTasks);
        }
        List<ExecutionCommand> pendingPluginExecutionCommands;
        synchronized (mShellManager.mPendingPluginExecutionCommands) {
            pendingPluginExecutionCommands = new ArrayList<>(mShellManager.mPendingPluginExecutionCommands);
        }

        Logger.logDebug(LOG_TAG, "Killing TermuxSessions=" + termuxSessions.size() +
            ", TermuxTasks=" + termuxTasks.size() +
            ", PendingPluginExecutionCommands=" + pendingPluginExecutionCommands.size());

        for (int i = 0; i < termuxSessions.size(); i++) {
            TermuxSession termuxSession = termuxSessions.get(i);
            ExecutionCommand executionCommand = termuxSession.getExecutionCommand();
            processResult = mWantsToStop || (executionCommand != null && executionCommand.isPluginExecutionCommandWithPendingResult());
            termuxSession.killIfExecuting(this, processResult);
            TerminalSession ts = termuxSession.getTerminalSession();
            if (ts != null && (!processResult || mDestroyed.get() || mWantsToStop || ts.isHeadlessMode())) {
                ts.destroyNative();
            }
            if (!processResult) {
                synchronized (mShellManager.mTermuxSessions) {
                    mShellManager.mTermuxSessions.remove(termuxSession);
                }
            }
        }


        for (int i = 0; i < termuxTasks.size(); i++) {
            ExecutionCommand executionCommand = termuxTasks.get(i).getExecutionCommand();
            if (executionCommand != null && executionCommand.isPluginExecutionCommandWithPendingResult()) {
                termuxTasks.get(i).killIfExecuting(this, true);
            } else {
                synchronized (mShellManager.mTermuxTasks) {
                    mShellManager.mTermuxTasks.remove(termuxTasks.get(i));
                }
            }
        }

        for (int i = 0; i < pendingPluginExecutionCommands.size(); i++) {
            ExecutionCommand executionCommand = pendingPluginExecutionCommands.get(i);
            if (!executionCommand.shouldNotProcessResults() && executionCommand.isPluginExecutionCommandWithPendingResult()) {
                if (executionCommand.setStateFailed(Errno.ERRNO_CANCELLED.getCode(), this.getString(com.termux.shared.R.string.error_execution_cancelled))) {
                    TermuxPluginUtils.processPluginExecutionCommandResult(this, LOG_TAG, executionCommand);
                }
            }
        }
    }



    /** Process action to acquire Power and Wi-Fi WakeLocks. */
    @SuppressLint({"WakelockTimeout", "BatteryLife"})
    private synchronized void actionAcquireWakeLock() {
        if (mWakeLock != null) {
            Logger.logDebug(LOG_TAG, "Ignoring acquiring WakeLocks since they are already held");
            return;
        }

        Logger.logDebug(LOG_TAG, "Acquiring WakeLocks");

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm == null) {
            Logger.logError(LOG_TAG, "PowerManager unavailable; cannot acquire WakeLock");
            return;
        }
        PowerManager.WakeLock wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TermuxConstants.TERMUX_APP_NAME.toLowerCase() + ":service-wakelock");
        wakeLock.acquire();
        mWakeLock = wakeLock;

        // Only acquire WifiLock on pre-Android 10 devices where Wi-Fi can sleep when the screen is off.
        // On Android 10+ (API 29+), WIFI_MODE_FULL_LOW_LATENCY disables Wi-Fi power-save (DTIM) and
        // continuously drains battery even with no network traffic; PARTIAL_WAKE_LOCK keeps active sockets alive.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // http://tools.android.com/tech-docs/lint-in-studio-2-3#TOC-WifiManager-Leak
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiManager.WifiLock wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, TermuxConstants.TERMUX_APP_NAME.toLowerCase());
                wifiLock.acquire();
                mWifiLock = wifiLock;
            }
        }

        if (!PermissionUtils.checkIfBatteryOptimizationsDisabled(this)) {
            PermissionUtils.requestDisableBatteryOptimizations(this);
        }

        updateNotification();

        Logger.logDebug(LOG_TAG, "WakeLocks acquired successfully");

    }

    /** Process action to release Power and Wi-Fi WakeLocks. */
    private synchronized void actionReleaseWakeLock(boolean updateNotification) {
        PowerManager.WakeLock wakeLock = mWakeLock;
        WifiManager.WifiLock wifiLock = mWifiLock;
        if (wakeLock == null && wifiLock == null) {
            Logger.logDebug(LOG_TAG, "Ignoring releasing WakeLocks since none are already held");
            return;
        }

        Logger.logDebug(LOG_TAG, "Releasing WakeLocks");

        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (RuntimeException e) {
                Logger.logWarn(LOG_TAG, "Failed releasing WakeLock: " + e.getMessage());
            } finally {
                mWakeLock = null;
            }
        }

        if (wifiLock != null) {
            try {
                if (wifiLock.isHeld()) {
                    wifiLock.release();
                }
            } catch (RuntimeException e) {
                Logger.logWarn(LOG_TAG, "Failed releasing WifiLock: " + e.getMessage());
            } finally {
                mWifiLock = null;
            }
        }

        if (updateNotification)
            updateNotification();

        Logger.logDebug(LOG_TAG, "WakeLocks released successfully");
    }

    /** Process {@link TERMUX_SERVICE#ACTION_SERVICE_EXECUTE} intent to execute a shell command in
     * a foreground TermuxSession or in a background TermuxTask. */
    private void actionServiceExecute(Intent intent) {
        if (intent == null) {
            Logger.logError(LOG_TAG, "Ignoring null intent to actionServiceExecute");
            return;
        }

        ExecutionCommand executionCommand = new ExecutionCommand(TermuxShellManager.getNextShellId());

        executionCommand.executableUri = intent.getData();
        executionCommand.isPluginExecutionCommand = true;

        // If EXTRA_RUNNER is passed, use that, otherwise check EXTRA_BACKGROUND and default to Runner.TERMINAL_SESSION
        executionCommand.runner = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_RUNNER,
            (intent.getBooleanExtra(TERMUX_SERVICE.EXTRA_BACKGROUND, false) ? Runner.APP_SHELL.getName() : Runner.TERMINAL_SESSION.getName()));
        if (Runner.runnerOf(executionCommand.runner) == null) {
            String errmsg = this.getString(R.string.error_termux_service_invalid_execution_command_runner, executionCommand.runner);
            executionCommand.setStateFailed(Errno.ERRNO_FAILED.getCode(), errmsg);
            TermuxPluginUtils.processPluginExecutionCommandError(this, LOG_TAG, executionCommand, false);
            return;
        }

        if (executionCommand.executableUri != null) {
            Logger.logVerbose(LOG_TAG, "uri: \"" + executionCommand.executableUri + "\", path: \"" + executionCommand.executableUri.getPath() + "\", fragment: \"" + executionCommand.executableUri.getFragment() + "\"");

            // Get full path including fragment (anything after last "#")
            executionCommand.executable = UriUtils.getUriFilePathWithFragment(executionCommand.executableUri);
            executionCommand.arguments = IntentUtils.getStringArrayExtraIfSet(intent, TERMUX_SERVICE.EXTRA_ARGUMENTS, null);
            if (Runner.APP_SHELL.equalsRunner(executionCommand.runner))
                executionCommand.stdin = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_STDIN, null);
            executionCommand.backgroundCustomLogLevel = IntentUtils.getIntegerExtraIfSet(intent, TERMUX_SERVICE.EXTRA_BACKGROUND_CUSTOM_LOG_LEVEL, null);
        }

        executionCommand.workingDirectory = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_WORKDIR, null);
        executionCommand.isFailsafe = intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
        executionCommand.sessionAction = intent.getStringExtra(TERMUX_SERVICE.EXTRA_SESSION_ACTION);
        executionCommand.shellName = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_SHELL_NAME, null);
        executionCommand.shellCreateMode = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_SHELL_CREATE_MODE, null);
        executionCommand.commandLabel = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_COMMAND_LABEL, "Execution Intent Command");
        executionCommand.commandDescription = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_COMMAND_DESCRIPTION, null);
        executionCommand.commandHelp = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_COMMAND_HELP, null);
        executionCommand.pluginAPIHelp = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_PLUGIN_API_HELP, null);
        executionCommand.resultConfig.resultPendingIntent = IntentCompat.getParcelableExtra(intent, TERMUX_SERVICE.EXTRA_PENDING_INTENT, PendingIntent.class);
        executionCommand.resultConfig.resultDirectoryPath = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_RESULT_DIRECTORY, null);
        if (executionCommand.resultConfig.resultDirectoryPath != null) {
            executionCommand.resultConfig.resultSingleFile = intent.getBooleanExtra(TERMUX_SERVICE.EXTRA_RESULT_SINGLE_FILE, false);
            executionCommand.resultConfig.resultFileBasename = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_RESULT_FILE_BASENAME, null);
            executionCommand.resultConfig.resultFileOutputFormat = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_RESULT_FILE_OUTPUT_FORMAT, null);
            executionCommand.resultConfig.resultFileErrorFormat = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_RESULT_FILE_ERROR_FORMAT, null);
            executionCommand.resultConfig.resultFilesSuffix = IntentUtils.getStringExtraIfSet(intent, TERMUX_SERVICE.EXTRA_RESULT_FILES_SUFFIX, null);
        }

        if (executionCommand.shellCreateMode == null)
            executionCommand.shellCreateMode = ShellCreateMode.ALWAYS.getMode();

        // Add the execution command to pending plugin execution commands list
        synchronized (mShellManager.mPendingPluginExecutionCommands) {
            mShellManager.mPendingPluginExecutionCommands.add(executionCommand);
        }

        if (Runner.APP_SHELL.equalsRunner(executionCommand.runner))
            executeTermuxTaskCommand(executionCommand);
        else if (Runner.TERMINAL_SESSION.equalsRunner(executionCommand.runner))
            executeTermuxSessionCommand(executionCommand);
        else {
            String errmsg = getString(R.string.error_termux_service_unsupported_execution_command_runner, executionCommand.runner);
            executionCommand.setStateFailed(Errno.ERRNO_FAILED.getCode(), errmsg);
            TermuxPluginUtils.processPluginExecutionCommandError(this, LOG_TAG, executionCommand, false);
        }
    }





    /** Execute a shell command in background TermuxTask. */
    private void executeTermuxTaskCommand(ExecutionCommand executionCommand) {
        if (executionCommand == null) return;

        Logger.logDebug(LOG_TAG, "Executing background \"" + executionCommand.getCommandIdAndLabelLogString() + "\" TermuxTask command");

        // Transform executable path to shell/session name, e.g. "/bin/do-something.sh" => "do-something.sh".
        if (executionCommand.shellName == null && executionCommand.executable != null)
            executionCommand.shellName = ShellUtils.getExecutableBasename(executionCommand.executable);

        AppShell newTermuxTask = null;
        ShellCreateMode shellCreateMode = processShellCreateMode(executionCommand);
        if (shellCreateMode == null) return;
        if (ShellCreateMode.NO_SHELL_WITH_NAME.equals(shellCreateMode)) {
            newTermuxTask = getTermuxTaskForShellName(executionCommand.shellName);
            if (newTermuxTask != null)
                Logger.logVerbose(LOG_TAG, "Existing TermuxTask with \"" + executionCommand.shellName + "\" shell name found for shell create mode \"" + shellCreateMode.getMode() + "\"");
            else
                Logger.logVerbose(LOG_TAG, "No existing TermuxTask with \"" + executionCommand.shellName + "\" shell name found for shell create mode \"" + shellCreateMode.getMode() + "\"");
        }

        if (newTermuxTask == null)
            newTermuxTask = createTermuxTask(executionCommand);
    }

    /** Create a TermuxTask. */
    @Nullable
    public AppShell createTermuxTask(String executablePath, String[] arguments, String stdin, String workingDirectory) {
        return createTermuxTask(new ExecutionCommand(TermuxShellManager.getNextShellId(), executablePath,
            arguments, stdin, workingDirectory, Runner.APP_SHELL.getName(), false));
    }

    /** Create a TermuxTask. */
    @Nullable
    public synchronized AppShell createTermuxTask(ExecutionCommand executionCommand) {
        if (executionCommand == null) return null;

        Logger.logDebug(LOG_TAG, "Creating \"" + executionCommand.getCommandIdAndLabelLogString() + "\" TermuxTask");

        if (!Runner.APP_SHELL.equalsRunner(executionCommand.runner)) {
            Logger.logDebug(LOG_TAG, "Ignoring wrong runner \"" + executionCommand.runner + "\" command passed to createTermuxTask()");
            return null;
        }

        executionCommand.setShellCommandShellEnvironment = true;

        if (Logger.getLogLevel() >= Logger.LOG_LEVEL_VERBOSE)
            Logger.logVerboseExtended(LOG_TAG, executionCommand.toString());

        AppShell newTermuxTask = AppShell.execute(this, executionCommand, this,
            new TermuxShellEnvironment(), null,false);
        if (newTermuxTask == null) {
            Logger.logError(LOG_TAG, "Failed to execute new TermuxTask command for:\n" + executionCommand.getCommandIdAndLabelLogString());
            // If the execution command was started for a plugin, then process the error
            if (executionCommand.isPluginExecutionCommand)
                TermuxPluginUtils.processPluginExecutionCommandError(this, LOG_TAG, executionCommand, false);
            else {
                Logger.logError(LOG_TAG, "Set log level to debug or higher to see error in logs");
                Logger.logErrorPrivateExtended(LOG_TAG, executionCommand.toString());
            }
            return null;
        }

        synchronized (mShellManager.mTermuxTasks) {
            mShellManager.mTermuxTasks.add(newTermuxTask);
        }

        // Remove the execution command from the pending plugin execution commands list since it has
        // now been processed
        if (executionCommand.isPluginExecutionCommand) {
            synchronized (mShellManager.mPendingPluginExecutionCommands) {
                mShellManager.mPendingPluginExecutionCommands.remove(executionCommand);
            }
        }

        updateNotification();

        return newTermuxTask;
    }

    /** Callback received when a TermuxTask finishes. */
    @Override
    public void onAppShellExited(final AppShell termuxTask) {
        if (mDestroyed.get()) return;
        mHandler.post(() -> {
            if (mDestroyed.get()) return;
            if (termuxTask != null) {
                ExecutionCommand executionCommand = termuxTask.getExecutionCommand();

                Logger.logVerbose(LOG_TAG, "The onTermuxTaskExited() callback called for \"" +
                    (executionCommand != null ? executionCommand.getCommandIdAndLabelLogString() : "<null>") +
                    "\" TermuxTask command");

                // If the execution command was started for a plugin, then process the results
                if (executionCommand != null && executionCommand.isPluginExecutionCommand)
                    TermuxPluginUtils.processPluginExecutionCommandResult(this, LOG_TAG, executionCommand);

                synchronized (mShellManager.mTermuxTasks) {
                    mShellManager.mTermuxTasks.remove(termuxTask);
                }
            }

            updateNotification();
        });
    }





    /** Execute a shell command in a foreground {@link TermuxSession}. */
    private void executeTermuxSessionCommand(ExecutionCommand executionCommand) {
        if (executionCommand == null) return;

        Logger.logDebug(LOG_TAG, "Executing foreground \"" + executionCommand.getCommandIdAndLabelLogString() + "\" TermuxSession command");

        // Transform executable path to shell/session name, e.g. "/bin/do-something.sh" => "do-something.sh".
        if (executionCommand.shellName == null && executionCommand.executable != null)
            executionCommand.shellName = ShellUtils.getExecutableBasename(executionCommand.executable);

        TermuxSession newTermuxSession = null;
        ShellCreateMode shellCreateMode = processShellCreateMode(executionCommand);
        if (shellCreateMode == null) return;
        if (ShellCreateMode.NO_SHELL_WITH_NAME.equals(shellCreateMode)) {
            newTermuxSession = getTermuxSessionForShellName(executionCommand.shellName);
            if (newTermuxSession != null)
                Logger.logVerbose(LOG_TAG, "Existing TermuxSession with \"" + executionCommand.shellName + "\" shell name found for shell create mode \"" + shellCreateMode.getMode() + "\"");
            else
                Logger.logVerbose(LOG_TAG, "No existing TermuxSession with \"" + executionCommand.shellName + "\" shell name found for shell create mode \"" + shellCreateMode.getMode() + "\"");
        }

        if (newTermuxSession == null)
            newTermuxSession = createTermuxSession(executionCommand);
        if (newTermuxSession == null) return;

        handleSessionAction(DataUtils.getIntFromString(executionCommand.sessionAction,
            TERMUX_SERVICE.VALUE_EXTRA_SESSION_ACTION_SWITCH_TO_NEW_SESSION_AND_OPEN_ACTIVITY),
            newTermuxSession.getTerminalSession());
    }

    /**
     * Create a {@link TermuxSession}.
     * Currently called by {@link TermuxTerminalSessionActivityClient#addNewSession(boolean, String)} to add a new {@link TermuxSession}.
     */
    @Nullable
    public TermuxSession createTermuxSession(String executablePath, String[] arguments, String stdin,
                                             String workingDirectory, boolean isFailSafe, String sessionName) {
        ExecutionCommand executionCommand = new ExecutionCommand(TermuxShellManager.getNextShellId(),
            executablePath, arguments, stdin, workingDirectory, Runner.TERMINAL_SESSION.getName(), isFailSafe);
        executionCommand.shellName = sessionName;
        return createTermuxSession(executionCommand);
    }

    /** Create a headless viewer {@link TermuxSession} bypassing {@code ~/.termux/shell}. */
    @Nullable
    public synchronized TermuxSession createViewerTermuxSession(@Nullable String sessionName, boolean inputEnabled) {
        ExecutionCommand executionCommand = new ExecutionCommand(TermuxShellManager.getNextShellId(),
            null, null, null, null, Runner.TERMINAL_SESSION.getName(), true);
        executionCommand.shellName = sessionName;
        executionCommand.terminalTranscriptRows = mProperties.getTerminalTranscriptRows();
        ensurePaneIpcFilesInstalled();

        TermuxSession newTermuxSession = TermuxSession.createViewerSession(
            executionCommand, getTermuxTerminalSessionClient(), this, inputEnabled);
        if (newTermuxSession == null) return null;

        synchronized (mShellManager.mTermuxSessions) {
            mShellManager.mTermuxSessions.add(newTermuxSession);
        }
        TermuxTerminalSessionActivityClient activityClient = mTermuxTerminalSessionActivityClient;
        if (activityClient != null)
            activityClient.termuxSessionListNotifyUpdated();
        updateNotification();
        return newTermuxSession;
    }

    /** Create a headless native media pane {@link TermuxSession} bypassing {@code ~/.termux/shell}. */
    @Nullable
    public synchronized TermuxSession createMediaTermuxSession(@Nullable String sessionName,
                                                               @Nullable String mediaSource) {
        ExecutionCommand executionCommand = new ExecutionCommand(TermuxShellManager.getNextShellId(),
            null, null, null, null, Runner.TERMINAL_SESSION.getName(), true);
        executionCommand.shellName = sessionName;
        executionCommand.terminalTranscriptRows = mProperties.getTerminalTranscriptRows();
        ensurePaneIpcFilesInstalled();

        TermuxSession newTermuxSession = TermuxSession.createMediaSession(
            executionCommand, getTermuxTerminalSessionClient(), this, mediaSource);
        if (newTermuxSession == null) return null;

        synchronized (mShellManager.mTermuxSessions) {
            mShellManager.mTermuxSessions.add(newTermuxSession);
        }
        TermuxTerminalSessionActivityClient activityClient = mTermuxTerminalSessionActivityClient;
        if (activityClient != null)
            activityClient.termuxSessionListNotifyUpdated();
        updateNotification();
        return newTermuxSession;
    }

    /** Create an exec-mode {@link TermuxSession} bypassing {@code ~/.termux/shell}. */
    @Nullable
    public TermuxSession createExecTermuxSession(@Nullable String command, @Nullable String workingDirectory,
                                                 @Nullable String sessionName, boolean inputEnabled,
                                                 boolean remainOnExit) {
        String trimmed = command != null ? command.trim() : "";
        String prefixBin = TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH;
        File shFile = new File(prefixBin, "sh");
        String defaultSh = shFile.canExecute() ? shFile.getAbsolutePath() : "/system/bin/sh";

        String executablePath;
        String[] arguments = null;
        if (trimmed.isEmpty()) {
            executablePath = defaultSh;
        } else if (containsShellMetacharacters(trimmed)) {
            executablePath = defaultSh;
            arguments = new String[]{"-c", trimmed};
        } else {
            String[] tokens = trimmed.split("\\s+");
            String first = tokens[0];
            File candidate;
            if (first.startsWith("/")) {
                candidate = new File(first);
            } else if (first.indexOf('/') >= 0) {
                String baseDir = (workingDirectory != null && !workingDirectory.trim().isEmpty())
                    ? workingDirectory
                    : TermuxConstants.TERMUX_HOME_DIR_PATH;
                candidate = new File(baseDir, first);
            } else {
                candidate = new File(prefixBin, first);
            }
            if (candidate.isFile() && candidate.canExecute()) {
                executablePath = candidate.getAbsolutePath();
                if (tokens.length > 1) {
                    arguments = new String[tokens.length - 1];
                    System.arraycopy(tokens, 1, arguments, 0, tokens.length - 1);
                }
            } else {
                executablePath = defaultSh;
                arguments = new String[]{"-c", trimmed};
            }
        }

        TermuxSession created = createTermuxSession(executablePath, arguments, null, workingDirectory, true, sessionName);
        if (created != null && created.getTerminalSession() != null) {
            TerminalSession ts = created.getTerminalSession();
            ts.setSessionMode(TerminalSession.SessionMode.EXEC);
            ts.setInputEnabled(inputEnabled);
            ts.setRemainOnExit(remainOnExit);
        }
        return created;
    }

    /** Create a {@link TermuxSession}. */
    @Nullable
    public synchronized TermuxSession createTermuxSession(ExecutionCommand executionCommand) {
        if (executionCommand == null) return null;

        Logger.logDebug(LOG_TAG, "Creating \"" + executionCommand.getCommandIdAndLabelLogString() + "\" TermuxSession");

        if (!Runner.TERMINAL_SESSION.equalsRunner(executionCommand.runner)) {
            Logger.logDebug(LOG_TAG, "Ignoring wrong runner \"" + executionCommand.runner + "\" command passed to createTermuxSession()");
            return null;
        }

        executionCommand.setShellCommandShellEnvironment = true;
        executionCommand.terminalTranscriptRows = mProperties.getTerminalTranscriptRows();

        if (Logger.getLogLevel() >= Logger.LOG_LEVEL_VERBOSE)
            Logger.logVerboseExtended(LOG_TAG, executionCommand.toString());

        ensurePaneIpcFilesInstalled();

        // If the execution command was started for a plugin, only then will the stdout be set
        // Otherwise if command was manually started by the user like by adding a new terminal session,
        // then no need to set stdout
        TermuxSession newTermuxSession = TermuxSession.execute(this, executionCommand, getTermuxTerminalSessionClient(),
            this, new TermuxShellEnvironment(), null, executionCommand.isPluginExecutionCommand);
        if (newTermuxSession == null) {
            Logger.logError(LOG_TAG, "Failed to execute new TermuxSession command for:\n" + executionCommand.getCommandIdAndLabelLogString());
            // If the execution command was started for a plugin, then process the error
            if (executionCommand.isPluginExecutionCommand)
                TermuxPluginUtils.processPluginExecutionCommandError(this, LOG_TAG, executionCommand, false);
            else {
                Logger.logError(LOG_TAG, "Set log level to debug or higher to see error in logs");
                Logger.logErrorPrivateExtended(LOG_TAG, executionCommand.toString());
            }
            return null;
        }

        boolean isFirstSession;
        synchronized (mShellManager.mTermuxSessions) {
            mShellManager.mTermuxSessions.add(newTermuxSession);
            isFirstSession = (mShellManager.mTermuxSessions.size() == 1);
        }

        // Remove the execution command from the pending plugin execution commands list since it has
        // now been processed
        if (executionCommand.isPluginExecutionCommand) {
            synchronized (mShellManager.mPendingPluginExecutionCommands) {
                mShellManager.mPendingPluginExecutionCommands.remove(executionCommand);
            }
        }

        // Notify session drawer that sessions list has been updated if activity is in foreground
        TermuxTerminalSessionActivityClient activityClient = mTermuxTerminalSessionActivityClient;
        if (activityClient != null)
            activityClient.termuxSessionListNotifyUpdated();

        updateNotification();

        if (isFirstSession) {
            // No need to recreate the activity since it likely just started and theme should already have applied
            TermuxActivity.updateTermuxActivityStyling(this, false);
        }

        return newTermuxSession;
    }

    private static boolean containsShellMetacharacters(@NonNull String command) {
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            switch (c) {
                case '|':
                case '&':
                case ';':
                case '<':
                case '>':
                case '$':
                case '`':
                case '\'':
                case '"':
                case '\n':
                case '*':
                case '?':
                case '[':
                case ']':
                case '~':
                case '\\':
                case '#':
                case '(':
                case ')':
                case '{':
                case '}':
                    return true;
                default:
                    break;
            }
        }
        return false;
    }

    /** Remove a TermuxSession. */
    public synchronized int removeTermuxSession(TerminalSession sessionToRemove) {
        int index = getIndexOfSession(sessionToRemove);

        if (index >= 0) {
            TermuxSession termuxSession;
            synchronized (mShellManager.mTermuxSessions) {
                if (index >= mShellManager.mTermuxSessions.size()) return -1;
                termuxSession = mShellManager.mTermuxSessions.get(index);
            }
            if (sessionToRemove.isRunning()) {
                termuxSession.killIfExecuting(this, true);
            } else {
                termuxSession.finish();
            }

            sessionToRemove.finishIfRunning();
            sessionToRemove.destroyNative();

            boolean removed;
            synchronized (mShellManager.mTermuxSessions) {
                removed = mShellManager.mTermuxSessions.remove(termuxSession);
            }
            if (removed) {
                pruneSavedSplitPaneState(sessionToRemove);
                TermuxTerminalSessionActivityClient activityClient = mTermuxTerminalSessionActivityClient;
                if (activityClient != null)
                    activityClient.termuxSessionListNotifyUpdated();
                updateNotification();
            }
        }

        return index;
    }

    /** Callback received when a {@link TermuxSession} finishes. */
    @Override
    public synchronized void onTermuxSessionExited(final TermuxSession termuxSession) {
        if (termuxSession != null) {
            ExecutionCommand executionCommand = termuxSession.getExecutionCommand();

            Logger.logVerbose(LOG_TAG, "The onTermuxSessionExited() callback called for \"" +
                (executionCommand != null ? executionCommand.getCommandIdAndLabelLogString() : "<null>") +
                "\" TermuxSession command");

            // If the execution command was started for a plugin, then process the results
            if (executionCommand != null && executionCommand.isPluginExecutionCommand)
                TermuxPluginUtils.processPluginExecutionCommandResult(this, LOG_TAG, executionCommand);

            synchronized (mShellManager.mTermuxSessions) {
                mShellManager.mTermuxSessions.remove(termuxSession);
            }
            pruneSavedSplitPaneState(termuxSession.getTerminalSession());

            // Notify session drawer that sessions list has been updated if activity is in foreground
            TermuxTerminalSessionActivityClient activityClient = mTermuxTerminalSessionActivityClient;
            if (activityClient != null)
                activityClient.termuxSessionListNotifyUpdated();
        }

        updateNotification();
    }





    private ShellCreateMode processShellCreateMode(@NonNull ExecutionCommand executionCommand) {
        if (ShellCreateMode.ALWAYS.equalsMode(executionCommand.shellCreateMode))
            return ShellCreateMode.ALWAYS; // Default
        else if (ShellCreateMode.NO_SHELL_WITH_NAME.equalsMode(executionCommand.shellCreateMode))
            if (DataUtils.isNullOrEmpty(executionCommand.shellName)) {
                TermuxPluginUtils.setAndProcessPluginExecutionCommandError(this, LOG_TAG, executionCommand, false,
                    getString(R.string.error_termux_service_execution_command_shell_name_unset, executionCommand.shellCreateMode));
                return null;
            } else {
               return ShellCreateMode.NO_SHELL_WITH_NAME;
            }
        else {
            TermuxPluginUtils.setAndProcessPluginExecutionCommandError(this, LOG_TAG, executionCommand, false,
                getString(R.string.error_termux_service_unsupported_execution_command_shell_create_mode, executionCommand.shellCreateMode));
            return null;
        }
    }

    /** Process session action for new session. */
    private void handleSessionAction(int sessionAction, TerminalSession newTerminalSession) {
        Logger.logDebug(LOG_TAG, "Processing sessionAction \"" + sessionAction + "\" for session \"" + newTerminalSession.mSessionName + "\"");

        switch (sessionAction) {
            case TERMUX_SERVICE.VALUE_EXTRA_SESSION_ACTION_SWITCH_TO_NEW_SESSION_AND_OPEN_ACTIVITY:
                setCurrentStoredTerminalSession(newTerminalSession);
                if (mTermuxTerminalSessionActivityClient != null) {
                    mTermuxTerminalSessionActivityClient.setCurrentSession(newTerminalSession);
                } else {
                    selectSessionInSavedSplitState(newTerminalSession.mHandle);
                }
                startTermuxActivity();
                break;
            case TERMUX_SERVICE.VALUE_EXTRA_SESSION_ACTION_KEEP_CURRENT_SESSION_AND_OPEN_ACTIVITY:
                if (getTermuxSessionsSize() == 1)
                    setCurrentStoredTerminalSession(newTerminalSession);
                startTermuxActivity();
                break;
            case TERMUX_SERVICE.VALUE_EXTRA_SESSION_ACTION_SWITCH_TO_NEW_SESSION_AND_DONT_OPEN_ACTIVITY:
                setCurrentStoredTerminalSession(newTerminalSession);
                if (mTermuxTerminalSessionActivityClient != null) {
                    mTermuxTerminalSessionActivityClient.setCurrentSession(newTerminalSession);
                } else {
                    selectSessionInSavedSplitState(newTerminalSession.mHandle);
                }
                break;
            case TERMUX_SERVICE.VALUE_EXTRA_SESSION_ACTION_KEEP_CURRENT_SESSION_AND_DONT_OPEN_ACTIVITY:
                if (getTermuxSessionsSize() == 1)
                    setCurrentStoredTerminalSession(newTerminalSession);
                break;
            default:
                Logger.logError(LOG_TAG, "Invalid sessionAction: \"" + sessionAction + "\". Force using default sessionAction.");
                handleSessionAction(TERMUX_SERVICE.VALUE_EXTRA_SESSION_ACTION_SWITCH_TO_NEW_SESSION_AND_OPEN_ACTIVITY, newTerminalSession);
                break;
        }
    }

    /** Launch the {@link }TermuxActivity} to bring it to foreground. */
    private void startTermuxActivity() {
        // For android >= 10, apps require Display over other apps permission to start foreground activities
        // from background (services). If it is not granted, then TermuxSessions that are started will
        // show in Termux notification but will not run until user manually clicks the notification.
        if (PermissionUtils.validateDisplayOverOtherAppsPermissionForPostAndroid10(this, true)) {
            TermuxActivity.startTermuxActivity(this);
        } else {
            TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(this);
            if (preferences == null) return;
            if (preferences.arePluginErrorNotificationsEnabled(false))
                Logger.showToast(this, this.getString(R.string.error_display_over_other_apps_permission_not_granted_to_start_terminal), true);
        }
    }





    /** If {@link TermuxActivity} has not bound to the {@link TermuxService} yet or is destroyed, then
     * interface functions requiring the activity should not be available to the terminal sessions,
     * so we just return the {@link #mTermuxTerminalSessionServiceClient}. Once {@link TermuxActivity} bind
     * callback is received, it should call {@link #setTermuxTerminalSessionClient} to set the
     * {@link TermuxService#mTermuxTerminalSessionActivityClient} so that further terminal sessions are directly
     * passed the {@link TermuxTerminalSessionActivityClient} object which fully implements the
     * {@link TerminalSessionClient} interface.
     *
     * @return Returns the {@link TermuxTerminalSessionActivityClient} if {@link TermuxActivity} has bound with
     * {@link TermuxService}, otherwise {@link TermuxTerminalSessionServiceClient}.
     */
    public synchronized TermuxTerminalSessionClientBase getTermuxTerminalSessionClient() {
        if (mTermuxTerminalSessionActivityClient != null)
            return mTermuxTerminalSessionActivityClient;
        else
            return mTermuxTerminalSessionServiceClient;
    }

    /** This should be called when {@link TermuxActivity#onServiceConnected} is called to set the
     * {@link TermuxService#mTermuxTerminalSessionActivityClient} variable and update the {@link TerminalSession}
     * and {@link TerminalEmulator} clients in case they were passed {@link TermuxTerminalSessionServiceClient}
     * earlier.
     *
     * @param termuxTerminalSessionActivityClient The {@link TermuxTerminalSessionActivityClient} object that fully
     * implements the {@link TerminalSessionClient} interface.
     */
    public void setTermuxTerminalSessionClient(TermuxTerminalSessionActivityClient termuxTerminalSessionActivityClient) {
        synchronized (this) {
            mTermuxTerminalSessionActivityClient = termuxTerminalSessionActivityClient;

            List<TermuxSession> sessions;
            synchronized (mShellManager.mTermuxSessions) {
                sessions = new ArrayList<>(mShellManager.mTermuxSessions);
            }
            for (int i = 0; i < sessions.size(); i++) {
                TerminalSession ts = sessions.get(i).getTerminalSession();
                if (ts != null) {
                    ts.updateTerminalSessionClient(mTermuxTerminalSessionActivityClient);
                }
            }
        }
        ensurePaneIpcFilesInstalled();
    }

    public void ensurePaneIpcFilesInstalled() {
        TermuxPaneIpcServer server = mPaneIpcServer;
        if (server == null || mDestroyed.get()) return;
        try {
            mPaneIpcIoExecutor.execute(() -> {
                if (!mDestroyed.get()) {
                    server.ensureFilesInstalled(new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH));
                }
            });
        } catch (RejectedExecutionException ignored) {
            // Executor already shut down in onDestroy()
        }
    }

    @Nullable
    TermuxTerminalSessionActivityClient getTermuxTerminalSessionActivityClient() {
        return mTermuxTerminalSessionActivityClient;
    }

    /** This should be called when {@link TermuxActivity} has been destroyed and in {@link #onUnbind(Intent)}
     * so that the {@link TermuxService} and {@link TerminalSession} and {@link TerminalEmulator}
     * clients do not hold an activity references.
     */
    public synchronized void unsetTermuxTerminalSessionClient() {
        unsetTermuxTerminalSessionClient(null);
    }

    /**
     * Unset the active {@link TermuxTerminalSessionActivityClient} only if {@code caller} is null
     * or still owns the slot, preventing a finishing old activity's late {@code onDestroy()} from
     * clobbering a newly created activity that has already bound to this service.
     */
    public synchronized void unsetTermuxTerminalSessionClient(TermuxTerminalSessionActivityClient caller) {
        if (caller != null && mTermuxTerminalSessionActivityClient != caller) {
            return;
        }
        List<TermuxSession> sessions;
        synchronized (mShellManager.mTermuxSessions) {
            sessions = new ArrayList<>(mShellManager.mTermuxSessions);
        }
        for (int i = 0; i < sessions.size(); i++) {
            TerminalSession ts = sessions.get(i).getTerminalSession();
            if (ts != null) {
                ts.updateTerminalSessionClient(mTermuxTerminalSessionServiceClient);
            }
        }

        mTermuxTerminalSessionActivityClient = null;
    }





    private Notification buildNotification(int sessionCount, int taskCount, boolean wakeLockHeld) {
        Resources res = getResources();
        int pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT
            | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);

        // Set pending intent to be launched when notification is clicked
        Intent notificationIntent = TermuxActivity.newInstance(this);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, notificationIntent, pendingIntentFlags);


        // Set notification text
        String notificationText = sessionCount + " session" + (sessionCount == 1 ? "" : "s");
        if (taskCount > 0) {
            notificationText += ", " + taskCount + " task" + (taskCount == 1 ? "" : "s");
        }

        if (wakeLockHeld) notificationText += " (wake lock held)";


        // Set notification priority
        // If holding a wake or wifi lock consider the notification of high priority since it's using power,
        // otherwise use a low priority
        int priority = (wakeLockHeld) ? Notification.PRIORITY_HIGH : Notification.PRIORITY_LOW;


        // Build the notification
        Notification.Builder builder =  NotificationUtils.geNotificationBuilder(this,
            TermuxConstants.TERMUX_APP_NOTIFICATION_CHANNEL_ID, priority,
            TermuxConstants.TERMUX_APP_NAME, notificationText, null,
            contentIntent, null, NotificationUtils.NOTIFICATION_MODE_SILENT);
        if (builder == null)  return null;

        // No need to show a timestamp:
        builder.setShowWhen(false);

        // Set notification icon
        builder.setSmallIcon(R.drawable.ic_service_notification);

        // Set background color for small notification icon
        builder.setColor(0xFF607D8B);

        // TermuxSessions are always ongoing
        builder.setOngoing(true);


        // Set Exit button action
        Intent exitIntent = new Intent(this, TermuxService.class).setAction(TERMUX_SERVICE.ACTION_STOP_SERVICE);
        builder.addAction(android.R.drawable.ic_delete, res.getString(R.string.notification_action_exit), PendingIntent.getService(this, 0, exitIntent, pendingIntentFlags));


        // Set Wakelock button actions
        String newWakeAction = wakeLockHeld ? TERMUX_SERVICE.ACTION_WAKE_UNLOCK : TERMUX_SERVICE.ACTION_WAKE_LOCK;
        Intent toggleWakeLockIntent = new Intent(this, TermuxService.class).setAction(newWakeAction);
        String actionTitle = res.getString(wakeLockHeld ? R.string.notification_action_wake_unlock : R.string.notification_action_wake_lock);
        int actionIcon = wakeLockHeld ? android.R.drawable.ic_lock_idle_lock : android.R.drawable.ic_lock_lock;
        builder.addAction(actionIcon, actionTitle, PendingIntent.getService(this, 0, toggleWakeLockIntent, pendingIntentFlags));


        return builder.build();
    }

    private void setupNotificationChannel() {
        NotificationUtils.setupNotificationChannel(this, TermuxConstants.TERMUX_APP_NOTIFICATION_CHANNEL_ID,
            TermuxConstants.TERMUX_APP_NOTIFICATION_CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW);
    }

    /** Update the shown foreground service notification after making any changes that affect it. */
    private synchronized void updateNotification() {
        if (mDestroyed.get()) return;
        int sessionCount = getTermuxSessionsSize();
        int taskCount;
        synchronized (mShellManager.mTermuxTasks) {
            taskCount = mShellManager.mTermuxTasks.size();
        }
        boolean wakeLockHeld = mWakeLock != null;
        if (!wakeLockHeld && sessionCount == 0 && taskCount == 0) {
            // Exit if we are updating after the user disabled all locks with no sessions or tasks running.
            requestStopService();
        } else {
            if (mIsForeground
                    && sessionCount == mLastNotifSessionCount
                    && taskCount == mLastNotifTaskCount
                    && wakeLockHeld == mLastNotifWakeLockHeld) {
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            Notification notification = buildNotification(sessionCount, taskCount, wakeLockHeld);
            if (nm != null && notification != null) {
                nm.notify(TermuxConstants.TERMUX_APP_NOTIFICATION_ID, notification);
                mLastNotifSessionCount = sessionCount;
                mLastNotifTaskCount = taskCount;
                mLastNotifWakeLockHeld = wakeLockHeld;
            }
        }
    }





    private void setCurrentStoredTerminalSession(TerminalSession terminalSession) {
        if (terminalSession == null) return;
        // Make the newly created session the current one to be displayed
        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(this);
        if (preferences == null) return;
        preferences.setCurrentSession(terminalSession.mHandle);
    }

    public boolean isTermuxSessionsEmpty() {
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return true;
        synchronized (shellManager.mTermuxSessions) {
            return shellManager.mTermuxSessions.isEmpty();
        }
    }

    public int getTermuxSessionsSize() {
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return 0;
        synchronized (shellManager.mTermuxSessions) {
            return shellManager.mTermuxSessions.size();
        }
    }

    public List<TermuxSession> getTermuxSessions() {
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return new ArrayList<>();
        synchronized (shellManager.mTermuxSessions) {
            return new ArrayList<>(shellManager.mTermuxSessions);
        }
    }

    @Nullable
    public TermuxSession getTermuxSession(int index) {
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return null;
        synchronized (shellManager.mTermuxSessions) {
            if (index >= 0 && index < shellManager.mTermuxSessions.size())
                return shellManager.mTermuxSessions.get(index);
            else
                return null;
        }
    }

    @Nullable
    public TermuxSession getTermuxSessionForTerminalSession(TerminalSession terminalSession) {
        if (terminalSession == null) return null;
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return null;

        synchronized (shellManager.mTermuxSessions) {
            for (int i = 0; i < shellManager.mTermuxSessions.size(); i++) {
                if (terminalSession.equals(shellManager.mTermuxSessions.get(i).getTerminalSession()))
                    return shellManager.mTermuxSessions.get(i);
            }
        }

        return null;
    }

    public TermuxSession getLastTermuxSession() {
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return null;
        synchronized (shellManager.mTermuxSessions) {
            return shellManager.mTermuxSessions.isEmpty() ? null : shellManager.mTermuxSessions.get(shellManager.mTermuxSessions.size() - 1);
        }
    }

    public int getIndexOfSession(TerminalSession terminalSession) {
        if (terminalSession == null) return -1;
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return -1;

        synchronized (shellManager.mTermuxSessions) {
            for (int i = 0; i < shellManager.mTermuxSessions.size(); i++) {
                if (terminalSession.equals(shellManager.mTermuxSessions.get(i).getTerminalSession()))
                    return i;
            }
        }
        return -1;
    }

    public TerminalSession getTerminalSessionForHandle(String sessionHandle) {
        if (sessionHandle == null) return null;
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return null;
        TerminalSession terminalSession;
        synchronized (shellManager.mTermuxSessions) {
            for (int i = 0, len = shellManager.mTermuxSessions.size(); i < len; i++) {
                terminalSession = shellManager.mTermuxSessions.get(i).getTerminalSession();
                if (terminalSession != null && sessionHandle.equals(terminalSession.mHandle))
                    return terminalSession;
            }
        }
        return null;
    }

    public AppShell getTermuxTaskForShellName(String name) {
        if (DataUtils.isNullOrEmpty(name)) return null;
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return null;
        AppShell appShell;
        synchronized (shellManager.mTermuxTasks) {
            for (int i = 0, len = shellManager.mTermuxTasks.size(); i < len; i++) {
                appShell = shellManager.mTermuxTasks.get(i);
                ExecutionCommand cmd = appShell.getExecutionCommand();
                String shellName = cmd != null ? cmd.shellName : null;
                if (shellName != null && shellName.equals(name))
                    return appShell;
            }
        }
        return null;
    }

    public TermuxSession getTermuxSessionForShellName(String name) {
        if (DataUtils.isNullOrEmpty(name)) return null;
        TermuxShellManager shellManager = mShellManager;
        if (shellManager == null) return null;
        TermuxSession termuxSession;
        synchronized (shellManager.mTermuxSessions) {
            for (int i = 0, len = shellManager.mTermuxSessions.size(); i < len; i++) {
                termuxSession = shellManager.mTermuxSessions.get(i);
                ExecutionCommand cmd = termuxSession.getExecutionCommand();
                String shellName = cmd != null ? cmd.shellName : null;
                if (shellName != null && shellName.equals(name))
                    return termuxSession;
            }
        }
        return null;
    }



    @Nullable
    public SplitPaneState getSavedSplitPaneState() {
        SplitPaneState current = mSplitPaneState;
        if (current != null) {
            return current;
        }
        current = sLastSplitPaneState;
        if (current != null) {
            mSplitPaneState = current;
            return current;
        }
        current = loadSplitPaneStateFromPreferences();
        if (current != null) {
            sLastSplitPaneState = current;
            mSplitPaneState = current;
        }
        return current;
    }

    @Nullable
    public SplitPaneState getSavedPreZoomSplitPaneState() {
        SplitPaneState current = mPreZoomSplitPaneState;
        if (current != null) {
            return current;
        }
        current = sLastPreZoomSplitPaneState;
        if (current != null) {
            mPreZoomSplitPaneState = current;
        }
        return current;
    }

    public void setSavedPreZoomSplitPaneState(@Nullable SplitPaneState preZoomState) {
        mPreZoomSplitPaneState = preZoomState;
        sLastPreZoomSplitPaneState = preZoomState;
    }

    public void setSavedSplitPaneState(@Nullable SplitPaneState splitPaneState) {
        setSavedSplitPaneState(splitPaneState, false);
    }

    public void setSavedSplitPaneState(@Nullable SplitPaneState splitPaneState, boolean commitToFile) {
        mSplitPaneState = splitPaneState;
        sLastSplitPaneState = splitPaneState;
        SplitPaneState toPersist = splitPaneState;
        if ((toPersist == null || !toPersist.isSplitMode()) && mPreZoomSplitPaneState != null && mPreZoomSplitPaneState.isSplitMode()) {
            toPersist = mPreZoomSplitPaneState;
        }
        persistSplitPaneStateToPreferences(toPersist, commitToFile);
    }

    @Nullable
    private SplitPaneState loadSplitPaneStateFromPreferences() {
        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(this);
        if (preferences == null) return null;
        return SplitPaneLayoutEngine.deserializeState(preferences.getSplitPaneState());
    }

    private void persistSplitPaneStateToPreferences(@Nullable SplitPaneState state, boolean commitToFile) {
        TermuxAppSharedPreferences preferences = TermuxAppSharedPreferences.build(this);
        if (preferences != null) {
            String serialized = (state != null && state.isSplitMode())
                ? SplitPaneLayoutEngine.serializeState(state)
                : null;
            preferences.setSplitPaneState(serialized, commitToFile);
        }
    }

    private void selectSessionInSavedSplitState(@Nullable String sessionHandle) {
        if (sessionHandle == null) return;
        SplitPaneState preZoom = getSavedPreZoomSplitPaneState();
        if (preZoom != null && !preZoom.getPaneSessionHandles().contains(sessionHandle)) {
            setSavedPreZoomSplitPaneState(null);
        }
        SplitPaneState saved = getSavedSplitPaneState();
        if (saved != null) {
            SplitPaneState next = SplitPaneLayoutEngine.selectSession(saved, sessionHandle);
            if (next.isSplitMode()) {
                setSavedPreZoomSplitPaneState(null);
            }
            setSavedSplitPaneState(next);
        } else if (preZoom != null && getSavedPreZoomSplitPaneState() == null) {
            setSavedSplitPaneState(null);
        }
    }

    private void pruneSavedSplitPaneState(@Nullable TerminalSession removedSession) {
        if (removedSession == null || removedSession.mHandle == null) {
            return;
        }
        boolean preZoomChanged = false;
        SplitPaneState preZoom = getSavedPreZoomSplitPaneState();
        if (preZoom != null && preZoom.getPaneSessionHandles().contains(removedSession.mHandle)) {
            SplitPaneState prunedPreZoom = SplitPaneLayoutEngine.removeSession(preZoom, removedSession.mHandle, null);
            setSavedPreZoomSplitPaneState(prunedPreZoom.isSplitMode() ? prunedPreZoom : null);
            preZoomChanged = true;
        }
        SplitPaneState current = getSavedSplitPaneState();
        if (current == null || !current.getPaneSessionHandles().contains(removedSession.mHandle)) {
            if (preZoomChanged) {
                setSavedSplitPaneState(current);
            }
            return;
        }
        SplitPaneState updatedPreZoom = getSavedPreZoomSplitPaneState();
        String fallbackHandle = null;
        if (mShellManager != null) {
            synchronized (mShellManager.mTermuxSessions) {
                if (updatedPreZoom != null) {
                    for (String preZoomHandle : updatedPreZoom.getPaneSessionHandles()) {
                        TerminalSession ts = getTerminalSessionForHandle(preZoomHandle);
                        if (ts != null && ts.mHandle != null && ts.isInputEnabled()) {
                            fallbackHandle = ts.mHandle;
                            break;
                        }
                    }
                }
                if (fallbackHandle == null) {
                    for (int i = mShellManager.mTermuxSessions.size() - 1; i >= 0; i--) {
                        TerminalSession ts = mShellManager.mTermuxSessions.get(i).getTerminalSession();
                        if (ts != null && ts.mHandle != null && ts.isInputEnabled()) {
                            fallbackHandle = ts.mHandle;
                            break;
                        }
                    }
                }
                if (fallbackHandle == null && !mShellManager.mTermuxSessions.isEmpty()) {
                    TerminalSession last = mShellManager.mTermuxSessions.get(mShellManager.mTermuxSessions.size() - 1).getTerminalSession();
                    if (last != null) {
                        fallbackHandle = last.mHandle;
                    }
                }
            }
        }
        SplitPaneState nextCurrent = SplitPaneLayoutEngine.removeSession(current, removedSession.mHandle, fallbackHandle);
        if (updatedPreZoom != null) {
            String nextActiveHandle = nextCurrent.getActiveSessionHandle();
            if (nextCurrent.isSplitMode()
                || nextActiveHandle == null
                || !updatedPreZoom.getPaneSessionHandles().contains(nextActiveHandle)) {
                setSavedPreZoomSplitPaneState(null);
            }
        }
        setSavedSplitPaneState(nextCurrent);
    }

    public boolean wantsToStop() {
        return mWantsToStop;
    }

}
