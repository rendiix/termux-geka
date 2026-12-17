package com.termux.app

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.PopupMenu
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.viewpager.widget.ViewPager
import com.termux.R
import com.termux.app.terminal.TermuxActivityRootView
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import com.termux.shared.termux.settings.properties.TermuxSharedProperties
import com.termux.shared.activities.ReportActivity
import com.termux.shared.models.ReportInfo
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.shared.shell.command.ExecutionCommand
import com.termux.shared.termux.shell.TermuxShellManager
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession
import com.termux.shared.ui.TermuxToastBus
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class TermuxActivityLifecycleAndSessionTest {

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
    fun termuxActivity_lifecycleAndBackPress_closesDrawerBeforeFinishing() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity = activityController.get()

        assertFalse(activity.isFinishing)
        assertTrue(activity.isVisible)

        val drawer = activity.drawer
        assertNotNull(drawer)
        layoutDrawer(drawer)

        // Open drawer, press back -> closes drawer and does NOT finish activity
        drawer.openDrawer(Gravity.LEFT, false)
        assertTrue(drawer.isDrawerOpen(Gravity.LEFT))

        activity.onBackPressedDispatcher.onBackPressed()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        pumpDrawerAnimations(drawer)

        assertFalse(drawer.isDrawerOpen(Gravity.LEFT))
        assertFalse(activity.isFinishing)

        // Press back again while drawer is closed -> finishes activity
        activity.onBackPressedDispatcher.onBackPressed()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertTrue(activity.isFinishing)

        activityController.pause().stop().destroy()
        serviceController.destroy()
    }

    @Test
    fun termuxActivity_legacyOnBackPressedAndOnStop_preserveDrawerAndLifecycleSafety() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity = activityController.get()

        val drawer = activity.drawer
        layoutDrawer(drawer)
        drawer.openDrawer(Gravity.LEFT, false)
        assertTrue(drawer.isDrawerOpen(Gravity.LEFT))

        // onStop must close open drawers safely
        activityController.pause().stop()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        pumpDrawerAnimations(drawer)
        assertFalse(activity.isVisible)
        assertFalse(drawer.isDrawerOpen(Gravity.LEFT))

        // Restart and verify legacy onBackPressed() delegates to OnBackPressedDispatcher
        activityController.start().resume()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertTrue(activity.isVisible)
        assertFalse(activity.isFinishing)

        @Suppress("DEPRECATION")
        activity.onBackPressed()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertTrue(activity.isFinishing)

        activityController.pause().stop().destroy()
        serviceController.destroy()
    }

    @Test
    fun termuxActivity_fullscreenMode_clearsLegacyFlagAndZeroesRootMargin() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView
        assertNotNull(rootView)

        try {
            TermuxActivityRootView.setStatusBarHeight(48)

            // Enable fullscreen in shared properties internal map so TermuxActivityRootView sees it
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            assertTrue(activity.properties.isUsingFullScreen)

            // Set an artificial bottomMargin, then apply fullscreen and invoke onGlobalLayout
            val lp = rootView.layoutParams as ViewGroup.MarginLayoutParams
            lp.setMargins(0, 0, 0, 120)
            rootView.layoutParams = lp

            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true
            applyFullscreen.invoke(activity, true)

            @Suppress("DEPRECATION")
            val legacyFullscreenMask = WindowManager.LayoutParams.FLAG_FULLSCREEN
            assertEquals(0, activity.window.attributes.flags and legacyFullscreenMask)
            assertFalse(rootView.fitsSystemWindows)
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                assertEquals(
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
                    activity.window.attributes.layoutInDisplayCutoutMode
                )
            }

            // Even if a non-zero margin is set later while fullscreen is active, onGlobalLayout resets it to 0
            lp.setMargins(0, 0, 0, 96)
            rootView.layoutParams = lp
            rootView.onGlobalLayout()
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Switching fullscreen off restores fitsSystemWindows and clears padding
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = false
            applyFullscreen.invoke(activity, false)
            assertTrue(rootView.fitsSystemWindows)
            assertEquals(0, rootView.paddingBottom)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_nullBinderOnServiceConnected_finishesWithoutCrash() {
        val serviceController = Robolectric.buildService(TermuxService::class.java).create()
        // Real bindService() path returning an invalid non-LocalBinder IBinder during setup()
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, TermuxService::class.java),
            Binder()
        )
        val activityController = Robolectric.buildActivity(TermuxActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val activity = activityController.get()

        assertNull(activity.termuxService)
        assertTrue(activity.isFinishing)

        activityController.pause().stop().destroy()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        serviceController.destroy()

        // Also verify direct null IBinder call finishes gracefully
        clearShellManager()
        val (ac2, sc2) = createAttachedActivityAndService(initialSessions = 1)
        val activity2 = ac2.get()
        activity2.mTermuxService = null
        activity2.onServiceConnected(ComponentName(app, TermuxService::class.java), null)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertNull(activity2.termuxService)
        assertTrue(activity2.isFinishing)

        ac2.pause().stop().destroy()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        sc2.destroy()
    }

    @Test
    fun onSessionFinished_nullServiceOrWantsToStop_finishesActivity() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity = activityController.get()
        val client = activity.termuxTerminalSessionClient
        val service = serviceController.get()
        val dummySession = service.getTermuxSession(0)!!.terminalSession

        // Case 1: null service
        activity.mTermuxService = null
        client.onSessionFinished(dummySession)
        assertTrue(activity.isFinishing)

        activityController.pause().stop().destroy()
        serviceController.destroy()

        // Case 2: non-null service with wantsToStop == true
        clearShellManager()
        val (activityController2, serviceController2) = createAttachedActivityAndService(initialSessions = 1)
        val activity2 = activityController2.get()
        val service2 = serviceController2.get()
        val dummySession2 = service2.getTermuxSession(0)!!.terminalSession
        service2.mWantsToStop = true

        activity2.termuxTerminalSessionClient.onSessionFinished(dummySession2)
        assertTrue(activity2.isFinishing)

        activityController2.pause().stop().destroy()
        serviceController2.destroy()
    }

    @Test
    fun oldActivityDestroy_afterNewActivityBound_doesNotClobberSessionClient() {
        val (ac1, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity1 = ac1.get()
        val service = serviceController.get()
        val session = service.getTermuxSession(0)!!.terminalSession

        // Activity 1 finishes (e.g. Back gesture), while Activity 2 is created & bound before Activity 1 destroys
        activity1.finish()
        ac1.pause()

        val ac2 = Robolectric.buildActivity(TermuxActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val activity2 = ac2.get()
        assertEquals(activity2.termuxTerminalSessionClient, service.termuxTerminalSessionClient)

        // Late onStop/onDestroy from finishing Activity 1 must not unset Activity 2's client or background sessions
        ac1.stop().destroy()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        assertEquals(activity2.termuxTerminalSessionClient, service.termuxTerminalSessionClient)
        assertTrue(session.isForeground)

        val extraSession = createTestTermuxSession(service.termuxTerminalSessionClient, "extra", exitCode = 0, pendingPluginResult = false)
        TermuxShellManager.getShellManager().mTermuxSessions.add(extraSession)
        activity2.termuxTerminalSessionClient.setCurrentSession(extraSession.terminalSession)
        assertEquals(activity2.termuxTerminalSessionClient, service.termuxTerminalSessionClient)

        ac2.pause().stop()
        assertFalse(extraSession.terminalSession.isForeground)
        ac2.destroy()
        serviceController.destroy()
    }

    @Test
    fun onSessionFinished_zeroOr130Exit_removesSessionAndSwitchesOrFinishes() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 0)
        val activity = activityController.get()
        val service = serviceController.get()
        val client = activity.termuxTerminalSessionClient

        val ts1 = createTestTermuxSession(client, "first", exitCode = 0, pendingPluginResult = false)
        val ts2 = createTestTermuxSession(client, "second", exitCode = 130, pendingPluginResult = false)
        TermuxShellManager.getShellManager().mTermuxSessions.add(ts1)
        TermuxShellManager.getShellManager().mTermuxSessions.add(ts2)
        client.setCurrentSession(ts1.terminalSession)
        assertEquals(ts1.terminalSession, activity.currentSession)

        // First session exits with 0 -> removed, activity stays open and switches to second
        client.onSessionFinished(ts1.terminalSession)
        assertEquals(1, service.termuxSessionsSize)
        assertFalse(activity.isFinishing)
        assertEquals(ts2.terminalSession, activity.currentSession)

        // Last session exits with 130 -> removed and activity finishes
        client.onSessionFinished(ts2.terminalSession)
        assertEquals(0, service.termuxSessionsSize)
        assertTrue(activity.isFinishing)

        activityController.pause().stop().destroy()
        serviceController.destroy()
    }

    @Test
    fun onSessionFinished_nonZeroExit_retainsSessionAndShowsToastForBackgroundSession() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 0)
        val activity = activityController.get()
        val service = serviceController.get()
        val client = activity.termuxTerminalSessionClient

        val ts1 = createTestTermuxSession(client, "main", exitCode = 0, pendingPluginResult = false)
        val ts2 = createTestTermuxSession(client, "bg", exitCode = 2, pendingPluginResult = false)
        TermuxShellManager.getShellManager().mTermuxSessions.add(ts1)
        TermuxShellManager.getShellManager().mTermuxSessions.add(ts2)
        client.setCurrentSession(ts1.terminalSession)
        TermuxToastBus.dismiss()

        // Background session exits with code 2 -> stays in list and shows floating pill toast
        client.onSessionFinished(ts2.terminalSession)
        assertEquals(2, service.termuxSessionsSize)
        assertFalse(activity.isFinishing)
        val toastText = TermuxToastBus.currentToast.value?.message
        assertNotNull(toastText)
        assertTrue(toastText!!.contains("bg"))
        assertTrue(toastText.contains("exited"))

        activityController.pause().stop().destroy()
        serviceController.destroy()
    }

    @Test
    fun onSessionFinished_pendingPluginResultWithNonZeroExit_forceRemovesSession() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 0)
        val activity = activityController.get()
        val service = serviceController.get()
        val client = activity.termuxTerminalSessionClient

        val ts = createTestTermuxSession(client, "plugin", exitCode = 1, pendingPluginResult = true)
        TermuxShellManager.getShellManager().mTermuxSessions.add(ts)
        client.setCurrentSession(ts.terminalSession)

        client.onSessionFinished(ts.terminalSession)
        assertEquals(0, service.termuxSessionsSize)
        assertTrue(activity.isFinishing)

        activityController.pause().stop().destroy()
        serviceController.destroy()
    }

    @Test
    fun onSessionFinished_leanbackFeature_keepsLastSessionOnZeroAndRemovesExtraSessionOnNonZero() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)

        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 0)
        val activity = activityController.get()
        val service = serviceController.get()
        val client = activity.termuxTerminalSessionClient

        val ts1 = createTestTermuxSession(client, "tv1", exitCode = 1, pendingPluginResult = false)
        val ts2 = createTestTermuxSession(client, "tv2", exitCode = 0, pendingPluginResult = false)
        TermuxShellManager.getShellManager().mTermuxSessions.add(ts1)
        TermuxShellManager.getShellManager().mTermuxSessions.add(ts2)
        client.setCurrentSession(ts2.terminalSession)

        // > 1 session on Leanback removes even non-zero exit session
        client.onSessionFinished(ts1.terminalSession)
        assertEquals(1, service.termuxSessionsSize)
        assertFalse(activity.isFinishing)

        // Last session on Leanback with exit code 0 is retained (unlike phone)
        client.onSessionFinished(ts2.terminalSession)
        assertEquals(1, service.termuxSessionsSize)
        assertFalse(activity.isFinishing)

        activityController.pause().stop().destroy()
        serviceController.destroy()
    }

    @Test
    fun termuxActivity_nullClientsAndViews_doNotCrash() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity = activityController.get()

        activity.mTermuxTerminalSessionActivityClient = null
        activity.mTermuxTerminalViewClient = null
        activity.mTerminalView = null
        val prefsField = TermuxActivity::class.java.getDeclaredField("mPreferences")
        prefsField.isAccessible = true
        prefsField.set(activity, null)

        // toggleTerminalToolbar, setKeepScreenOnEnabled, showToast and resetTerminalSession must not crash when null
        activity.toggleTerminalToolbar()
        activity.setKeepScreenOnEnabled(true)
        activity.showToast("test", false)
        activity.resetTerminalSession(null)

        // Menu hooks with null clients / mTerminalView must not crash
        val menu = PopupMenu(activity, activity.window.decorView).menu
        activity.onCreateOptionsMenu(menu)

        // Drawer open + back press with GravityCompat.START still closes drawer safely
        val drawer = activity.drawer
        layoutDrawer(drawer)
        drawer.openDrawer(GravityCompat.START, false)
        assertTrue(drawer.isDrawerOpen(GravityCompat.START))
        activity.onBackPressedDispatcher.onBackPressed()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        pumpDrawerAnimations(drawer)
        assertFalse(drawer.isDrawerOpen(GravityCompat.START))
        assertFalse(activity.isFinishing)

        activityController.pause().stop().destroy()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        serviceController.destroy()
    }

    @Test
    fun termuxActivity_configurationChangeAndToolbarSavedState_preserveStateSafely() {
        val serviceController = Robolectric.buildService(TermuxService::class.java).create()
        val service = serviceController.get()
        val seedSession = createTestTermuxSession(NoOpSessionClient, "seed", exitCode = 0, pendingPluginResult = false)
        TermuxShellManager.getShellManager().mTermuxSessions.add(seedSession)
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, TermuxService::class.java),
            service.onBind(Intent(app, TermuxService::class.java))
        )

        val savedState = Bundle().apply {
            putString("terminal_toolbar_text_input", "echo restored")
            putBoolean("activity_recreated", true)
        }
        val activityController = Robolectric.buildActivity(TermuxActivity::class.java).setup(savedState)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val activity = activityController.get()
        assertTrue(activity.isActivityRecreated)

        val vp = activity.terminalToolbarViewPager
        assertNotNull(vp)
        vp.setCurrentItem(1, false)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val editText = vp.findViewById<EditText>(R.id.terminal_toolbar_text_input)
        assertNotNull(editText)
        assertEquals("echo restored", editText.text.toString())

        // Trigger onConfigurationChanged cleanly
        activity.onConfigurationChanged(Configuration(activity.resources.configuration))
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertFalse(activity.isFinishing)

        activityController.pause().stop().destroy()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        serviceController.destroy()
    }

    @Test
    fun reportActivity_missingBundle_handleSaveStateAndMenuSafely() {
        val reportController = Robolectric.buildActivity(ReportActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val reportActivity = reportController.get()
        assertTrue(reportActivity.isFinishing)
        reportController.saveInstanceState(Bundle())
        reportController.pause().stop().destroy()
    }

    @Test
    fun reportActivity_backPress_finishesActivityCleanly() {
        val info = ReportInfo("test_action", "test_sender", "Test Report").apply {
            reportString = "Hello report"
        }
        val intent = ReportActivity.newInstance(app, info).contentIntent
        val controller = Robolectric.buildActivity(ReportActivity::class.java, intent).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val activity = controller.get()

        assertFalse(activity.isFinishing)
        activity.onBackPressedDispatcher.onBackPressed()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertTrue(activity.isFinishing)

        controller.pause().stop().destroy()
    }

    @Test
    fun termuxActivity_backKeyMappedToEscape_doesNotFinishActivityOnBackPressed() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity = activityController.get()
        val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
        sharedPropsField.isAccessible = true
        val sharedProps = sharedPropsField.get(activity.properties)
        val mapField = sharedProps.javaClass.getDeclaredField("mMap")
        mapField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
        val hadPrevious = internalMap.containsKey(TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR)
        val previousValue = internalMap[TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR]
        try {
            internalMap[TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR] =
                TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_ESCAPE

            assertTrue(activity.properties.isBackKeyTheEscapeKey)
            assertFalse(activity.isFinishing)

            activity.onBackPressedDispatcher.onBackPressed()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertFalse("Activity should stay open when back-key is mapped to escape", activity.isFinishing)
        } finally {
            if (hadPrevious && previousValue != null) {
                internalMap[TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR] = previousValue
            } else {
                internalMap.remove(TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR)
            }
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_syncPendingStylingChanges_appliesCursorStyleAndBellBehaviour() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        val activity = activityController.get()
        val view = activity.terminalView
        assertNotNull(view)
        try {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 800, 1200)
            view.updateSize()

            val session = activity.currentSession
            assertNotNull(session)
            val emulator = session!!.emulator
            assertNotNull(emulator)

            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            internalMap[TermuxPropertyConstants.KEY_TERMINAL_CURSOR_STYLE] =
                com.termux.terminal.TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE
            internalMap[TermuxPropertyConstants.KEY_BELL_BEHAVIOUR] =
                TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_BEEP

            val applySessionsMethod = TermuxActivity::class.java.getDeclaredMethod(
                "applyRuntimePropertiesToSessions",
                Boolean::class.javaPrimitiveType
            )
            applySessionsMethod.isAccessible = true
            applySessionsMethod.invoke(activity, true)

            assertEquals(
                com.termux.terminal.TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE,
                emulator!!.cursorStyle
            )

            activity.termuxTerminalSessionClient.syncBellBehaviour()
            val poolField = com.termux.app.terminal.TermuxTerminalSessionActivityClient::class.java
                .getDeclaredField("mBellSoundPool")
            poolField.isAccessible = true
            assertNotNull(poolField.get(activity.termuxTerminalSessionClient))

            internalMap[TermuxPropertyConstants.KEY_BELL_BEHAVIOUR] =
                TermuxPropertyConstants.IVALUE_BELL_BEHAVIOUR_IGNORE
            activity.termuxTerminalSessionClient.syncBellBehaviour()
            assertNull(poolField.get(activity.termuxTerminalSessionClient))
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_multiPaneSplitLifecycle_handlesDistinctSessionsOutputFocusAndExit() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        try {
            val activity = activityController.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            // Trigger SPLIT extra key -> opens SplitLayoutPicker dialog without crashing
            activity.termuxTerminalExtraKeys.onTerminalExtraKeyButtonClick(null, "SPLIT", false, false, false, false)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertNotNull(activity.terminalUiOverlayBridge)
            activity.terminalUiOverlayBridge?.dismissTransientPopups()

            // Apply 3-pane split placing secondSession at bottom-right slot 2 -> creates 1 additional session
            activity.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_3_TOP_WIDE, 2)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, activity.currentSplitPreset)
            assertEquals(3, activity.allVisibleTerminalViews.size)
            assertEquals(2, activity.activeSplitSlotIndex)
            assertSame(secondSession, activity.currentSession)

            // Every visible pane has a distinct session and is visible/foreground
            val visibleSessions = activity.allVisibleTerminalViews.mapNotNull { it.currentSession }
            assertEquals(3, visibleSessions.distinct().size)
            assertTrue(activity.isSessionVisibleInAnyPane(firstSession))
            assertTrue(activity.isSessionVisibleInAnyPane(secondSession))
            assertEquals(0, activity.getSplitPaneSlotForHandle(firstSession.mHandle))
            assertEquals(2, activity.getSplitPaneSlotForHandle(secondSession.mHandle))

            // Secondary visible pane receives onTextChanged updates safely
            activity.focusSplitPane(0)
            assertSame(firstSession, activity.currentSession)
            activity.termuxTerminalSessionClient.onTextChanged(secondSession)

            // Selecting an already-visible session focuses its pane instead of duplicating it
            activity.termuxTerminalSessionClient.setCurrentSession(secondSession)
            assertEquals(2, activity.activeSplitSlotIndex)
            assertEquals(3, activity.allVisibleTerminalViews.size)

            // Finished visible pane session collapses cleanly back to 2 panes
            activity.termuxTerminalSessionClient.removeFinishedSession(secondSession)
            assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, activity.currentSplitPreset)
            assertEquals(2, activity.allVisibleTerminalViews.size)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_stopAndStart_preservesMultiPaneLayoutAndActiveSlot() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        try {
            val activity = activityController.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_2_HORIZONTAL, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL, activity.currentSplitPreset)
            assertEquals(2, activity.allVisibleTerminalViews.size)
            assertEquals(1, activity.activeSplitSlotIndex)
            assertSame(secondSession, activity.currentSession)

            // Minimize (pause -> stop) and return (start -> resume) without destroying activity
            activityController.pause().stop()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertFalse(activity.isVisible)

            activityController.start().resume()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertTrue(activity.isVisible)
            assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL, activity.currentSplitPreset)
            assertEquals(2, activity.allVisibleTerminalViews.size)
            assertEquals(1, activity.activeSplitSlotIndex)
            assertSame(secondSession, activity.currentSession)
            assertTrue(activity.isSessionVisibleInAnyPane(firstSession))
            assertTrue(activity.isSessionVisibleInAnyPane(secondSession))
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_finishAndRelaunchWithoutSavedState_restoresMultiPaneFromService() {
        val (ac1, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        var ac2: ActivityController<TermuxActivity>? = null
        try {
            val activity1 = ac1.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity1.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity1.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_3_TOP_WIDE, 2)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            val expectedHandles = activity1.allVisibleTerminalViews.mapNotNull { it.currentSession?.mHandle }
            assertEquals(3, expectedHandles.size)
            assertEquals(2, activity1.activeSplitSlotIndex)
            assertSame(secondSession, activity1.currentSession)

            // Simulate user pressing Back to finish/minimize while TermuxService stays alive
            activity1.finish()
            ac1.pause().stop().destroy()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // Relaunch TermuxActivity cleanly with savedInstanceState == null
            ac2 = Robolectric.buildActivity(TermuxActivity::class.java).setup()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val activity2 = ac2.get()

            assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, activity2.currentSplitPreset)
            assertEquals(3, activity2.allVisibleTerminalViews.size)
            assertEquals(2, activity2.activeSplitSlotIndex)
            assertSame(secondSession, activity2.currentSession)
            assertEquals(expectedHandles, activity2.allVisibleTerminalViews.mapNotNull { it.currentSession?.mHandle })
            assertTrue(activity2.isSessionVisibleInAnyPane(firstSession))
            assertTrue(activity2.isSessionVisibleInAnyPane(secondSession))
        } finally {
            ac2?.pause()?.stop()?.destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_sessionRemovedWhileDetached_downgradesRestoredMultiPaneAndPreservesActiveHandle() {
        val (ac1, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        var ac2: ActivityController<TermuxActivity>? = null
        try {
            val activity1 = ac1.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity1.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            val thirdTermux = createTestTermuxSession(activity1.termuxTerminalSessionClient, "third", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            TermuxShellManager.getShellManager().mTermuxSessions.add(thirdTermux)
            val secondSession = secondTermux.terminalSession!!
            val thirdSession = thirdTermux.terminalSession!!

            activity1.applySplitLayout(thirdSession.mHandle, SplitLayoutPreset.SPLIT_3_TOP_WIDE, 2)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            activity1.focusSplitPane(2)
            assertSame(thirdSession, activity1.currentSession)

            // Destroy activity while service keeps running
            activity1.finish()
            ac1.pause().stop().destroy()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // Non-active pane (firstSession) exits/is removed directly in TermuxService while detached
            service.removeTermuxSession(firstSession)
            assertEquals(2, service.termuxSessionsSize)

            // Relaunch TermuxActivity -> downgrades 3->2 panes cleanly and preserves focus on thirdSession
            ac2 = Robolectric.buildActivity(TermuxActivity::class.java).setup()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val activity2 = ac2.get()

            assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, activity2.currentSplitPreset)
            assertEquals(2, activity2.allVisibleTerminalViews.size)
            assertSame(thirdSession, activity2.currentSession)
            assertTrue(activity2.isSessionVisibleInAnyPane(secondSession))
            assertTrue(activity2.isSessionVisibleInAnyPane(thirdSession))
        } finally {
            ac2?.pause()?.stop()?.destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_exitSplitModeAndRelaunch_staysSinglePane() {
        val (ac1, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        var ac2: ActivityController<TermuxActivity>? = null
        try {
            val activity1 = ac1.get()
            val secondTermux = createTestTermuxSession(activity1.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity1.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_2_VERTICAL, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, activity1.currentSplitPreset)

            // Explicitly exit back to single pane
            activity1.exitSplitMode()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(SplitLayoutPreset.SINGLE, activity1.currentSplitPreset)
            assertEquals(1, activity1.allVisibleTerminalViews.size)

            activity1.finish()
            ac1.pause().stop().destroy()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            ac2 = Robolectric.buildActivity(TermuxActivity::class.java).setup()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val activity2 = ac2.get()

            assertEquals(SplitLayoutPreset.SINGLE, activity2.currentSplitPreset)
            assertEquals(1, activity2.allVisibleTerminalViews.size)
            assertSame(secondSession, activity2.currentSession)
        } finally {
            ac2?.pause()?.stop()?.destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_saveInstanceStateBeforeServiceConnected_preservesPendingSplitState() {
        val serviceController = Robolectric.buildService(TermuxService::class.java).create()
        val service = serviceController.get()
        val s1 = createTestTermuxSession(NoOpSessionClient, "s1", exitCode = 0, pendingPluginResult = false)
        val s2 = createTestTermuxSession(NoOpSessionClient, "s2", exitCode = 0, pendingPluginResult = false)
        TermuxShellManager.getShellManager().mTermuxSessions.add(s1)
        TermuxShellManager.getShellManager().mTermuxSessions.add(s2)

        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, TermuxService::class.java),
            service.onBind(Intent(app, TermuxService::class.java))
        )

        val initialSavedState = Bundle().apply {
            putBoolean("activity_recreated", true)
            putString("split_preset", SplitLayoutPreset.SPLIT_2_HORIZONTAL.id)
            putStringArrayList("split_handles", arrayListOf(s1.terminalSession!!.mHandle, s2.terminalSession!!.mHandle))
            putInt("split_active_slot", 1)
        }

        // Create and save state BEFORE main looper delivers onServiceConnected
        val activityController = Robolectric.buildActivity(TermuxActivity::class.java).create(initialSavedState)
        val activity = activityController.get()
        assertNull(activity.termuxService)

        val outState = Bundle()
        activityController.saveInstanceState(outState)

        assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL.id, outState.getString("split_preset"))
        assertEquals(
            arrayListOf(s1.terminalSession!!.mHandle, s2.terminalSession!!.mHandle),
            outState.getStringArrayList("split_handles")
        )
        assertEquals(1, outState.getInt("split_active_slot", -1))

        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        activityController.pause().stop().destroy()
        serviceController.destroy()
    }

    @Test
    fun termuxActivity_minimizeClearRecentAndRelaunch_restoresMultiPaneLayout() {
        val (ac1, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        var ac2: ActivityController<TermuxActivity>? = null
        try {
            val activity1 = ac1.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity1.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity1.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_2_HORIZONTAL, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL, activity1.currentSplitPreset)
            assertEquals(1, activity1.activeSplitSlotIndex)
            assertSame(secondSession, activity1.currentSession)

            // Minimize -> saveInstanceState -> clear Recents (activity destroyed + service.onTaskRemoved)
            ac1.pause().stop().saveInstanceState(Bundle()).destroy()
            service.onTaskRemoved(Intent(Intent.ACTION_MAIN))
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // Relaunch cleanly without savedInstanceState
            ac2 = Robolectric.buildActivity(TermuxActivity::class.java).setup()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val activity2 = ac2.get()

            assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL, activity2.currentSplitPreset)
            assertEquals(2, activity2.allVisibleTerminalViews.size)
            assertEquals(1, activity2.activeSplitSlotIndex)
            assertSame(secondSession, activity2.currentSession)
            assertTrue(activity2.isSessionVisibleInAnyPane(firstSession))
            assertTrue(activity2.isSessionVisibleInAnyPane(secondSession))
        } finally {
            ac2?.pause()?.stop()?.destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_serviceInMemorySplitStateCleared_restoresFromSharedPreferences() {
        val (ac1, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        var ac2: ActivityController<TermuxActivity>? = null
        try {
            val activity1 = ac1.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity1.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity1.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_3_TOP_WIDE, 2)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val expectedHandles = activity1.allVisibleTerminalViews.mapNotNull { it.currentSession?.mHandle }
            assertEquals(3, expectedHandles.size)

            ac1.pause().stop().destroy()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // Simulate TermuxService instance & static fields cleared while sessions + prefs remain
            val savedPrefsValue = activity1.preferences.splitPaneState
            assertNotNull(savedPrefsValue)
            val mSplitField = TermuxService::class.java.getDeclaredField("mSplitPaneState")
            mSplitField.isAccessible = true
            mSplitField.set(service, null)
            val sSplitField = TermuxService::class.java.getDeclaredField("sLastSplitPaneState")
            sSplitField.isAccessible = true
            sSplitField.set(null, null)

            ac2 = Robolectric.buildActivity(TermuxActivity::class.java).setup()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val activity2 = ac2.get()

            assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, activity2.currentSplitPreset)
            assertEquals(3, activity2.allVisibleTerminalViews.size)
            assertEquals(2, activity2.activeSplitSlotIndex)
            assertSame(secondSession, activity2.currentSession)
            assertTrue(activity2.isSessionVisibleInAnyPane(firstSession))
            assertTrue(activity2.isSessionVisibleInAnyPane(secondSession))
        } finally {
            ac2?.pause()?.stop()?.destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_relaunchWithActionRun_preservesSavedMultiPaneLayout() {
        val (ac1, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        var ac2: ActivityController<TermuxActivity>? = null
        try {
            val activity1 = ac1.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity1.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity1.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_2_VERTICAL, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            ac1.pause().stop().destroy()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            val actionRunIntent = Intent(app, TermuxActivity::class.java).apply {
                action = Intent.ACTION_RUN
            }
            ac2 = Robolectric.buildActivity(TermuxActivity::class.java, actionRunIntent).setup()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            val activity2 = ac2.get()

            assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, activity2.currentSplitPreset)
            assertEquals(2, activity2.allVisibleTerminalViews.size)
            assertTrue(activity2.isSessionVisibleInAnyPane(firstSession))
            assertEquals(3, service.termuxSessionsSize)
        } finally {
            ac2?.pause()?.stop()?.destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun termuxActivity_stalePersistedSplitHandlesAfterProcessRestart_fallsBackToSinglePane() {
        val prefs = com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences.build(app)!!
        prefs.setSplitPaneState("v1|split_2_h|1|stale-uuid-1,stale-uuid-2", true)

        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        try {
            val activity = activityController.get()
            assertEquals(SplitLayoutPreset.SINGLE, activity.currentSplitPreset)
            assertEquals(1, activity.allVisibleTerminalViews.size)
            assertNull(prefs.splitPaneState)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun closeSplitPaneByHandle_closesOnlyPaneAndKeepsSessionInService() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        try {
            val activity = activityController.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_2_VERTICAL, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, activity.currentSplitPreset)
            assertEquals(2, activity.allVisibleTerminalViews.size)
            assertEquals(2, service.termuxSessionsSize)

            activity.closeSplitPaneByHandle(secondSession.mHandle, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertEquals(SplitLayoutPreset.SINGLE, activity.currentSplitPreset)
            assertEquals(1, activity.allVisibleTerminalViews.size)
            assertEquals(2, service.termuxSessionsSize)
            assertNotNull(service.getTerminalSessionForHandle(firstSession.mHandle))
            assertNotNull(service.getTerminalSessionForHandle(secondSession.mHandle))
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun closeSplitPaneAndKillSession_closesPaneAndRemovesSessionFromService() {
        val (activityController, serviceController) = createAttachedActivityAndService(initialSessions = 1)
        try {
            val activity = activityController.get()
            val service = serviceController.get()
            val firstSession = service.getTermuxSession(0)!!.terminalSession!!
            val secondTermux = createTestTermuxSession(activity.termuxTerminalSessionClient, "second", exitCode = 0, pendingPluginResult = false)
            TermuxShellManager.getShellManager().mTermuxSessions.add(secondTermux)
            val secondSession = secondTermux.terminalSession!!

            activity.applySplitLayout(secondSession.mHandle, SplitLayoutPreset.SPLIT_2_VERTICAL, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, activity.currentSplitPreset)
            assertEquals(2, service.termuxSessionsSize)

            activity.closeSplitPaneAndKillSession(secondSession.mHandle, 1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertEquals(SplitLayoutPreset.SINGLE, activity.currentSplitPreset)
            assertEquals(1, activity.allVisibleTerminalViews.size)
            assertEquals(1, service.termuxSessionsSize)
            assertNotNull(service.getTerminalSessionForHandle(firstSession.mHandle))
            assertNull(service.getTerminalSessionForHandle(secondSession.mHandle))
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    private fun createAttachedActivityAndService(
        initialSessions: Int
    ): Pair<ActivityController<TermuxActivity>, ServiceController<TermuxService>> {
        val serviceController = Robolectric.buildService(TermuxService::class.java).create()
        val service = serviceController.get()

        // Ensure at least one session exists during bindService so TermuxActivity does not invoke TermuxInstaller
        val seedSession = createTestTermuxSession(NoOpSessionClient, "seed", exitCode = 0, pendingPluginResult = false)
        TermuxShellManager.getShellManager().mTermuxSessions.add(seedSession)

        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, TermuxService::class.java),
            service.onBind(Intent(app, TermuxService::class.java))
        )

        val activityController = Robolectric.buildActivity(TermuxActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        if (initialSessions == 0) {
            TermuxShellManager.getShellManager().mTermuxSessions.clear()
        }

        return activityController to serviceController
    }

    private fun createTestTermuxSession(
        client: TerminalSessionClient,
        name: String,
        exitCode: Int,
        pendingPluginResult: Boolean
    ): TermuxSession {
        val cmd = ExecutionCommand(
            TermuxShellManager.getNextShellId(),
            "/system/bin/sh",
            null,
            null,
            "/",
            ExecutionCommand.Runner.TERMINAL_SESSION.getName(),
            true
        )
        cmd.shellName = name
        if (pendingPluginResult) {
            cmd.isPluginExecutionCommand = true
            cmd.resultConfig.resultPendingIntent = PendingIntent.getBroadcast(
                app,
                0,
                Intent("com.termux.TEST_PLUGIN_RESULT"),
                PendingIntent.FLAG_IMMUTABLE
            )
        }
        val termuxSession = TermuxSession.execute(
            app,
            cmd,
            client,
            null,
            TermuxShellEnvironment(),
            null,
            false
        )!!
        setExitStatus(termuxSession.terminalSession, exitCode)
        return termuxSession
    }

    private fun setExitStatus(session: TerminalSession, exitCode: Int) {
        val field = TerminalSession::class.java.getDeclaredField("mShellExitStatus")
        field.isAccessible = true
        field.setInt(session, exitCode)
    }

    private fun layoutDrawer(drawer: DrawerLayout) {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        drawer.measure(widthSpec, heightSpec)
        drawer.layout(0, 0, 1080, 1920)
    }

    private fun pumpDrawerAnimations(drawer: DrawerLayout) {
        repeat(60) {
            ShadowLooper.idleMainLooper(16, java.util.concurrent.TimeUnit.MILLISECONDS)
            drawer.computeScroll()
        }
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
