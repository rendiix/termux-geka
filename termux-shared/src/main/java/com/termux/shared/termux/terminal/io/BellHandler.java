package com.termux.shared.termux.terminal.io;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

import com.termux.shared.logger.Logger;

public class BellHandler {
    private static volatile BellHandler instance = null;
    private static final Object lock = new Object();

    private static final String LOG_TAG = "BellHandler";

    public static BellHandler getInstance(Context context) {
        BellHandler current = instance;
        if (current == null) {
            synchronized (lock) {
                current = instance;
                if (current == null) {
                    Context appContext = context != null ? context.getApplicationContext() : null;
                    Vibrator vibrator = resolveVibrator(appContext);
                    current = new BellHandler(vibrator);
                    instance = current;
                }
            }
        }

        return current;
    }

    @SuppressWarnings("deprecation")
    private static Vibrator resolveVibrator(Context appContext) {
        if (appContext == null) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager manager = (VibratorManager) appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (manager != null) {
                return manager.getDefaultVibrator();
            }
        }
        return (Vibrator) appContext.getSystemService(Context.VIBRATOR_SERVICE);
    }

    private static final long DURATION = 50;
    private static final long MIN_PAUSE = 3 * DURATION;

    private final Handler handler;
    private long lastBell = 0;
    private boolean pendingBell = false;
    private final Runnable bellRunnable;

    private BellHandler(final Vibrator vibrator) {
        HandlerThread handlerThread = new HandlerThread("TermuxBellHandler");
        handlerThread.start();
        Looper looper = handlerThread.getLooper();
        this.handler = looper != null ? new Handler(looper) : new Handler(Looper.getMainLooper());
        this.bellRunnable = new Runnable() {
            @Override
            public void run() {
                synchronized (BellHandler.this) {
                    pendingBell = false;
                }
                if (vibrator != null && vibrator.hasVibrator()) {
                    try {
                        VibrationEffect effect = VibrationEffect.createOneShot(DURATION, VibrationEffect.DEFAULT_AMPLITUDE);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            VibrationAttributes attrs = new VibrationAttributes.Builder()
                                .setUsage(VibrationAttributes.USAGE_TOUCH)
                                .build();
                            vibrator.vibrate(effect, attrs);
                        } else {
                            vibrator.vibrate(effect);
                        }
                    } catch (Exception e) {
                        // Issue on samsung devices on android 8
                        // java.lang.NullPointerException: Attempt to read from field 'android.os.VibrationEffect com.android.server.VibratorService$Vibration.mEffect' on a null object reference
                        Logger.logStackTraceWithMessage(LOG_TAG, "Failed to run vibrator", e);
                    }
                }
            }
        };
    }

    public synchronized void doBell() {
        long now = now();
        long timeSinceLastBell = now - lastBell;

        if (pendingBell || timeSinceLastBell < 0) {
            // there is a next bell pending; don't schedule another one
        } else if (timeSinceLastBell < MIN_PAUSE) {
            // there was a bell recently, schedule the next one off the main thread
            long scheduledAt = lastBell + MIN_PAUSE;
            long delay = Math.max(0L, scheduledAt - now);
            lastBell = scheduledAt;
            pendingBell = true;
            handler.postDelayed(bellRunnable, delay);
        } else {
            // the last bell was long ago, schedule immediately on the bell handler thread
            lastBell = now;
            pendingBell = true;
            handler.post(bellRunnable);
        }
    }

    private long now() {
        return SystemClock.uptimeMillis();
    }
}
