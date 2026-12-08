package com.termux.app.terminal

import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.Insets
import android.os.Build
import android.view.ViewGroup
import android.view.WindowInsets
import com.termux.app.TermuxActivity
import com.termux.app.TermuxService
import com.termux.shared.shell.command.ExecutionCommand
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import com.termux.shared.termux.settings.properties.TermuxSharedProperties
import com.termux.shared.termux.shell.TermuxShellManager
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession
import com.termux.shared.ui.TermuxToastBus
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class TermuxActivityRootViewTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        clearShellManager()
        TermuxToastBus.dismiss()
    }

    @After
    fun tearDown() {
        TermuxToastBus.dismiss()
        clearShellManager()
    }

    private fun clearShellManager() {
        TermuxShellManager.getShellManager()?.let {
            it.mTermuxSessions.clear()
            it.mTermuxTasks.clear()
            it.mPendingPluginExecutionCommands.clear()
        }
    }

    @Test
    fun setImeVisibleFalse_cancelsPendingMarginAndPreventsStaleLastMarginBounce() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            // Simulate a previously applied non-zero margin and a stale pending runnable
            val lp = rootView.layoutParams as ViewGroup.MarginLayoutParams
            lp.setMargins(0, 0, 0, 180)
            rootView.layoutParams = lp
            rootView.marginBottom = 180
            rootView.lastMarginBottom = 180

            // Schedule a pending non-zero margin update via reflection
            val postMethod = TermuxActivityRootView::class.java.getDeclaredMethod("postApplyMarginBottom", Int::class.javaPrimitiveType)
            postMethod.isAccessible = true
            postMethod.invoke(rootView, 220)

            // Swipe-back dismisses IME -> setImeVisible(false)
            rootView.setImeVisible(false)
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
            assertEquals(0, rootView.marginBottom)
            assertNull(rootView.lastMarginBottom)

            // Flushing main looper must NOT re-apply the cancelled 220px margin
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Repeated onGlobalLayout() calls while IME is hidden must keep margin at 0 without bouncing
            repeat(5) {
                rootView.onGlobalLayout()
                ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
                assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
                assertNull(rootView.lastMarginBottom)
            }
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun setImeAnimationInProgress_suppressesMutationDuringAnimationAndReconcilesAfter() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val lp = rootView.layoutParams as ViewGroup.MarginLayoutParams
            lp.setMargins(0, 0, 0, 120)
            rootView.layoutParams = lp
            rootView.setImeVisible(true)

            // Schedule a pending margin change, then start IME animation -> must cancel pending change
            val postMethod = TermuxActivityRootView::class.java.getDeclaredMethod("postApplyMarginBottom", Int::class.javaPrimitiveType)
            postMethod.isAccessible = true
            postMethod.invoke(rootView, 240)

            rootView.setImeAnimationInProgress(true)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(120, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Calling onGlobalLayout during animation must not change margin
            rootView.onGlobalLayout()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(120, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Ending animation reconciles cleanly (in Robolectric bottomSpaceView is unshown or 0 overlap)
            rootView.setImeAnimationInProgress(false)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun nonFullscreenInsetsDispatch_preservesExistingPaddingWithoutSpuriousReset() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            // Simulate padding already present while fitsSystemWindows is false so default
            // v.onApplyWindowInsets(insets) leaves padding untouched; any spurious reset to (0,0)
            // in the non-fullscreen listener branch would fail the assertions below.
            rootView.fitsSystemWindows = false
            rootView.setPadding(0, 72, 0, 48)

            val insets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 72, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false)
                .build()

            // Repeated inset dispatches in non-fullscreen mode must NOT zero out fitsSystemWindows padding
            rootView.dispatchApplyWindowInsets(insets)
            assertEquals(72, rootView.paddingTop)
            assertEquals(48, rootView.paddingBottom)

            // Transitioning to fullscreen applies cutout/IME padding, and back to non-fullscreen clears it once
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true
            applyFullscreen.invoke(activity, true)

            val imeInsets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(0, 64, 0, 0))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 600))
                .setVisible(WindowInsets.Type.ime(), true)
                .build()
            rootView.dispatchApplyWindowInsets(imeInsets)
            assertEquals(64, rootView.paddingTop)
            assertEquals(600, rootView.paddingBottom)

            // Transition back to non-fullscreen clears stale fullscreen padding cleanly
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = false
            rootView.dispatchApplyWindowInsets(insets)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    private fun createAttachedActivityAndService(): Pair<ActivityController<TermuxActivity>, ServiceController<TermuxService>> {
        val serviceController = Robolectric.buildService(TermuxService::class.java).create()
        val service = serviceController.get()

        val cmd = ExecutionCommand(
            TermuxShellManager.getNextShellId(),
            "/system/bin/sh",
            null,
            null,
            "/",
            ExecutionCommand.Runner.TERMINAL_SESSION.getName(),
            true
        )
        cmd.shellName = "seed"
        val seedSession = TermuxSession.execute(
            app,
            cmd,
            NoOpSessionClient,
            null,
            TermuxShellEnvironment(),
            null,
            false
        )!!
        TermuxShellManager.getShellManager().mTermuxSessions.add(seedSession)

        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, TermuxService::class.java),
            service.onBind(Intent(app, TermuxService::class.java))
        )

        val activityController = Robolectric.buildActivity(TermuxActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        return activityController to serviceController
    }

    private object NoOpSessionClient : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {}
        override fun onTitleChanged(updatedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(changedSession: TerminalSession) {}
        override fun onTerminalCursorStateChange(cursorVisible: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }
}
