package com.termux.shared.theme;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;

import com.termux.shared.logger.Logger;

import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicReference;

/** The modes used by to decide night mode for themes. */
public enum NightMode {

    /** Night theme should be enabled. */
    TRUE("true", AppCompatDelegate.MODE_NIGHT_YES),

    /** Light theme should be enabled. */
    FALSE("false", AppCompatDelegate.MODE_NIGHT_NO),

    /**
     * Use night or dark theme depending on system night mode.
     * https://developer.android.com/guide/topics/resources/providing-resources#NightQualifier
     */
    SYSTEM("system", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);

    /** The current app wide night mode used by various libraries. Defaults to {@link #SYSTEM}. */
    private static final AtomicReference<NightMode> APP_NIGHT_MODE = new AtomicReference<>(SYSTEM);

    private static final CopyOnWriteArraySet<Runnable> APP_NIGHT_MODE_LISTENERS = new CopyOnWriteArraySet<>();

    private static final String LOG_TAG = "NightMode";

    private final String name;
    private final @AppCompatDelegate.NightMode int mode;

    NightMode(final String name, int mode) {
        this.name = name;
        this.mode = mode;
    }

    public String getName() {
        return name;
    }

    public int getMode() {
        return mode;
    }


    /** Get {@link NightMode} for {@code name} if found, otherwise {@code null}. */
    @Nullable
    public static NightMode modeOf(String name) {
        for (NightMode v : NightMode.values()) {
            if (v.name.equals(name)) {
                return v;
            }
        }

        return null;
    }

    /** Get {@link NightMode} for {@code name} if found, otherwise {@code def}. */
    @NonNull
    public static NightMode modeOf(@Nullable String name, @NonNull NightMode def) {
        NightMode nightMode = modeOf(name);
        return nightMode != null ? nightMode : def;
    }

    public static void addAppNightModeListener(@NonNull Runnable listener) {
        APP_NIGHT_MODE_LISTENERS.add(listener);
    }

    public static void removeAppNightModeListener(@NonNull Runnable listener) {
        APP_NIGHT_MODE_LISTENERS.remove(listener);
    }


    /** Set {@link #APP_NIGHT_MODE}. */
    public static void setAppNightMode(@Nullable String name) {
        NightMode next;
        if (name == null || name.isEmpty()) {
            next = SYSTEM;
        } else {
            next = NightMode.modeOf(name);
            if (next == null) {
                Logger.logError(LOG_TAG, "Invalid APP_NIGHT_MODE \"" + name + "\"");
                return;
            }
        }

        NightMode previous = APP_NIGHT_MODE.getAndSet(next);
        Logger.logVerbose(LOG_TAG, "Set APP_NIGHT_MODE to \"" + next.getName() + "\"");
        if (previous != next) {
            for (Runnable listener : APP_NIGHT_MODE_LISTENERS) {
                try {
                    listener.run();
                } catch (Throwable t) {
                    Logger.logError(LOG_TAG, "Error running APP_NIGHT_MODE listener: " + t.getMessage());
                }
            }
        }
    }

    /** Get {@link #APP_NIGHT_MODE}. */
    @NonNull
    public static NightMode getAppNightMode() {
        return APP_NIGHT_MODE.get();
    }

}
