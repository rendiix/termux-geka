package com.termux.app;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.app.terminal.split.SplitLayoutPreset;
import com.termux.app.terminal.split.TermuxPaneIpcServer;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

final class TermuxServicePaneIpcBridge implements TermuxPaneIpcServer.PaneIpcBridge {

    private final TermuxService mService;
    private final Handler mMainHandler;
    private final AtomicBoolean mDestroyed;
    private final ThreadLocal<String> mLastCreateFailureReason = new ThreadLocal<>();
    private final Set<CountDownLatch> mActiveMainSyncLatches =
        Collections.newSetFromMap(new ConcurrentHashMap<>());

    TermuxServicePaneIpcBridge(@NonNull TermuxService service,
                              @NonNull Handler mainHandler,
                              @NonNull AtomicBoolean destroyed) {
        mService = service;
        mMainHandler = mainHandler;
        mDestroyed = destroyed;
    }

    void releasePendingMainSyncLatches() {
        for (CountDownLatch latch : mActiveMainSyncLatches) {
            latch.countDown();
        }
        mActiveMainSyncLatches.clear();
    }

    private <T> T runOnMainSync(Callable<T> task, T fallback) {
        if (mDestroyed.get()) {
            return fallback;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                return task.call();
            } catch (Throwable t) {
                return fallback;
            }
        }
        AtomicReference<T> result = new AtomicReference<>(fallback);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);
        mActiveMainSyncLatches.add(latch);
        Runnable runnable = () -> {
            try {
                if (!cancelled.get() && !mDestroyed.get()) {
                    result.set(task.call());
                }
            } catch (Throwable ignored) {
            } finally {
                latch.countDown();
            }
        };
        if (!mMainHandler.post(runnable)) {
            mActiveMainSyncLatches.remove(latch);
            return fallback;
        }
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) {
                cancelled.set(true);
                mMainHandler.removeCallbacks(runnable);
            }
        } catch (InterruptedException e) {
            cancelled.set(true);
            mMainHandler.removeCallbacks(runnable);
            Thread.currentThread().interrupt();
        } finally {
            mActiveMainSyncLatches.remove(latch);
        }
        return result.get();
    }

    @Override
    public List<SessionInfo> listSessions() {
        return runOnMainSync(() -> {
            TermuxTerminalSessionActivityClient client = mService.getTermuxTerminalSessionActivityClient();
            TermuxActivity activity = (client != null && client.isActivityActive()) ? client.getActivity() : null;
            TerminalSession activeSession = activity != null ? activity.getCurrentSession() : null;
            List<TermuxSession> sessions = mService.getTermuxSessions();
            List<SessionInfo> result = new ArrayList<>(sessions.size());
            for (int i = 0; i < sessions.size(); i++) {
                TerminalSession ts = sessions.get(i).getTerminalSession();
                if (ts == null) continue;
                int paneSlot = activity != null ? activity.getSplitPaneSlotForHandle(ts.mHandle) : -1;
                int paneNumber = paneSlot >= 0 ? (paneSlot + 1) : ((ts == activeSession) ? 1 : -1);
                boolean isActive = (ts == activeSession) || (activeSession == null && i == 0);
                String name = ts.mSessionName != null ? ts.mSessionName.trim() : "";
                String title = ts.getTitle() != null ? ts.getTitle().trim() : "";
                result.add(new SessionInfo(
                    i + 1,
                    paneNumber,
                    isActive,
                    ts.mHandle,
                    ts.getPid(),
                    ts.isRunning(),
                    name,
                    title,
                    ts.getSessionMode().getWireName(),
                    ts.isInputEnabled(),
                    paneNumber
                ));
            }
            return result;
        }, new ArrayList<>());
    }

    @Override
    public boolean sendText(@NonNull String handle, @NonNull String text) {
        TerminalSession ts = mService.getTerminalSessionForHandle(handle);
        if (ts == null || !ts.isRunning() || !ts.isInputEnabled() || ts.isHeadlessMode()) return false;
        ts.write(text);
        return true;
    }

    @Override
    public String readTranscript(@NonNull String handle, int lines, boolean joined) {
        TerminalSession ts = mService.getTerminalSessionForHandle(handle);
        TerminalEmulator emulator = ts != null ? ts.getEmulator() : null;
        return emulator != null ? emulator.getTranscriptText(joined) : null;
    }

    @Override
    public String readTranscriptTail(@NonNull String handle, int lines, boolean joined) {
        TerminalSession ts = mService.getTerminalSessionForHandle(handle);
        TerminalEmulator emulator = ts != null ? ts.getEmulator() : null;
        if (emulator == null) return null;
        return emulator.getTranscriptTailText(lines, joined);
    }

    @Override
    public long getSnapshotVersion(@NonNull String handle) {
        TerminalSession ts = mService.getTerminalSessionForHandle(handle);
        TerminalEmulator emulator = ts != null ? ts.getEmulator() : null;
        return emulator != null ? emulator.getSnapshotVersion() : 0L;
    }

    @Override
    public boolean isSessionRunning(@NonNull String handle) {
        TerminalSession ts = mService.getTerminalSessionForHandle(handle);
        return ts != null && ts.isRunning();
    }

    @Override
    public SplitLayoutPreset applySplitOptions(@Nullable SplitLayoutPreset preset,
                                               boolean autoSplit,
                                               @Nullable String targetHandle,
                                               @Nullable Integer slotIndex,
                                               boolean focus) {
        return runOnMainSync(() -> {
            TermuxTerminalSessionActivityClient client = mService.getTermuxTerminalSessionActivityClient();
            TermuxActivity activity = (client != null && client.isActivityActive()) ? client.getActivity() : null;
            if (activity == null) return null;
            String handle = targetHandle;
            if (handle == null) {
                TerminalSession current = activity.getCurrentSession();
                handle = current != null ? current.mHandle : null;
            }
            if (handle == null) return null;
            if (!autoSplit && preset != null && focus && slotIndex != null) {
                int clamped = Math.max(0, Math.min(slotIndex, preset.getSlotCount() - 1));
                activity.applySplitLayout(handle, preset, clamped, true);
            } else {
                activity.applyPanePlacement(handle, preset, autoSplit, slotIndex, focus);
                if (!autoSplit && preset != null && preset != SplitLayoutPreset.SINGLE
                    && activity.getCurrentSplitPreset().getSlotCount() < preset.getSlotCount()) {
                    int existingSlot = activity.getSplitPaneSlotForHandle(handle);
                    int resolvedSlot = slotIndex != null
                        ? Math.max(0, Math.min(slotIndex, preset.getSlotCount() - 1))
                        : (existingSlot >= 0 ? Math.min(existingSlot, preset.getSlotCount() - 1) : 0);
                    activity.applySplitLayout(handle, preset, resolvedSlot, focus);
                }
            }
            return activity.getCurrentSplitPreset();
        }, null);
    }

    @Override
    public boolean focusTarget(@NonNull String handle) {
        return runOnMainSync(() -> {
            TermuxTerminalSessionActivityClient client = mService.getTermuxTerminalSessionActivityClient();
            TermuxActivity activity = (client != null && client.isActivityActive()) ? client.getActivity() : null;
            TerminalSession ts = mService.getTerminalSessionForHandle(handle);
            if (activity == null || ts == null || !ts.isInputEnabled()) return false;
            int slot = activity.getSplitPaneSlotForHandle(handle);
            if (slot >= 0) {
                activity.focusSplitPane(slot);
            } else {
                client.setCurrentSession(ts);
            }
            return true;
        }, false);
    }

    @Override
    @Nullable
    public String getLastCreateFailureReason() {
        return mLastCreateFailureReason.get();
    }

    @Override
    public SessionInfo createSession(@NonNull CreateOrEnsureRequest request) {
        AtomicReference<String> failureReason = new AtomicReference<>(null);
        SessionInfo result = runOnMainSync(() -> createSessionOnMain(request, failureReason), null);
        mLastCreateFailureReason.set(failureReason.get());
        return result;
    }

    @Nullable
    private SessionInfo createSessionOnMain(@NonNull CreateOrEnsureRequest request,
                                            @NonNull AtomicReference<String> failureReason) {
        TermuxTerminalSessionActivityClient client = mService.getTermuxTerminalSessionActivityClient();
        TermuxActivity activity = (client != null && client.isActivityActive()) ? client.getActivity() : null;
        if (activity == null) {
            failureReason.set("Termux activity is not active");
            return null;
        }
        if (mService.getTermuxSessionsSize() >= TermuxTerminalSessionActivityClient.getMaxSessions()) {
            failureReason.set("Maximum session limit (" + TermuxTerminalSessionActivityClient.getMaxSessions() + ") reached");
            return null;
        }
        TerminalSession.SessionMode mode = TerminalSession.SessionMode.fromWireName(request.getMode());
        TerminalSession created = client.createSessionWithOptions(
            mode,
            request.getInputEnabled(),
            request.getRemainOnExit(),
            request.getName(),
            request.getTitle(),
            request.getExecCommand(),
            false
        );
        if (created == null) {
            failureReason.set("Failed to create session (limit reached or unavailable)");
            return null;
        }
        if (request.getSplitPreset() != null || request.getAutoSplit() || request.getSlotIndex() != null) {
            activity.applyPanePlacement(
                created.mHandle,
                request.getSplitPreset(),
                request.getAutoSplit(),
                request.getSlotIndex(),
                request.getFocus()
            );
        } else if (request.getFocus() && created.isInputEnabled()) {
            client.setCurrentSession(created);
        } else {
            if (!created.isMediaMode() && created.getEmulator() == null && !created.isExited()) {
                created.initializeEmulator(80, 24, 0, 0);
            }
            created.setForeground(false);
        }
        return findSessionInfo(created.mHandle);
    }

    @Override
    public SessionInfo ensureSession(@NonNull CreateOrEnsureRequest request) {
        AtomicReference<String> failureReason = new AtomicReference<>(null);
        SessionInfo result = runOnMainSync(() -> {
            TermuxTerminalSessionActivityClient client = mService.getTermuxTerminalSessionActivityClient();
            TermuxActivity activity = (client != null && client.isActivityActive()) ? client.getActivity() : null;
            if (activity == null) {
                failureReason.set("Termux activity is not active");
                return null;
            }

            String requestedName = request.getName() != null ? request.getName().trim() : "";
            TerminalSession existing = null;
            if (!requestedName.isEmpty()) {
                List<TermuxSession> sessions = mService.getTermuxSessions();
                for (int i = 0; i < sessions.size(); i++) {
                    TerminalSession ts = sessions.get(i).getTerminalSession();
                    if (ts != null && ts.isRunning() && ts.mSessionName != null
                        && ts.mSessionName.trim().equalsIgnoreCase(requestedName)) {
                        existing = ts;
                        break;
                    }
                }
            }

            if (existing != null) {
                if (request.getTitle() != null && !request.getTitle().trim().isEmpty()) {
                    existing.setExplicitTitle(request.getTitle().trim());
                }
                boolean mediaSourceUpdated = false;
                if (existing.isMediaMode() && request.getExecCommand() != null && !request.getExecCommand().trim().isEmpty()) {
                    existing.setMediaSource(request.getExecCommand().trim());
                    mediaSourceUpdated = true;
                }
                if (request.getSplitPreset() != null || request.getAutoSplit()
                    || request.getSlotIndex() != null || !activity.isSessionVisibleInAnyPane(existing)) {
                    activity.applyPanePlacement(
                        existing.mHandle,
                        request.getSplitPreset(),
                        request.getAutoSplit(),
                        request.getSlotIndex(),
                        request.getFocus()
                    );
                } else {
                    if (mediaSourceUpdated) {
                        activity.refreshMediaPanes();
                    }
                    if (request.getFocus() && existing.isInputEnabled()) {
                        int slot = activity.getSplitPaneSlotForHandle(existing.mHandle);
                        if (slot >= 0) activity.focusSplitPane(slot);
                    }
                }
                return findSessionInfo(existing.mHandle);
            }

            return createSessionOnMain(request, failureReason);
        }, null);
        mLastCreateFailureReason.set(failureReason.get());
        return result;
    }

    @Override
    public boolean writeDirect(@NonNull String handle,
                               @NonNull byte[] data,
                               boolean clear,
                               @Nullable String title,
                               @NonNull String scrollMode) {
        TerminalSession ts = mService.getTerminalSessionForHandle(handle);
        if (ts == null || ts.isExited() || ts.isMediaMode()) return false;
        if (ts.getEmulator() == null) {
            boolean initialized = runOnMainSync(() -> {
                if (ts.getEmulator() == null && !ts.isExited()) {
                    ts.initializeEmulator(80, 24, 0, 0);
                }
                return ts.getEmulator() != null;
            }, false);
            if (!initialized) return false;
        }
        if (!ts.isRunning()) return false;
        boolean ok = ts.appendDirectOutput(data, clear, scrollMode);
        if (ok && title != null && !title.trim().isEmpty()) {
            ts.setExplicitTitle(title.trim());
        }
        return ok;
    }

    @Override
    public int closeSessions(@NonNull List<String> handles) {
        return runOnMainSync(() -> {
            TermuxTerminalSessionActivityClient client = mService.getTermuxTerminalSessionActivityClient();
            TermuxActivity activity = (client != null && client.isActivityActive()) ? client.getActivity() : null;
            if (activity != null) {
                return activity.closeSessionsAndReflow(handles);
            }
            int closed = 0;
            for (String h : handles) {
                if (mService.getTermuxSessionsSize() <= 1) break;
                TerminalSession ts = mService.getTerminalSessionForHandle(h);
                if (ts != null && mService.removeTermuxSession(ts) >= 0) {
                    closed++;
                }
            }
            return closed;
        }, 0);
    }

    @Nullable
    private SessionInfo findSessionInfo(@NonNull String handle) {
        List<SessionInfo> all = listSessions();
        for (SessionInfo info : all) {
            if (info.getHandle().equals(handle)) {
                return info;
            }
        }
        return null;
    }
}
