package com.termux.shared.termux.extrakeys;

import androidx.annotation.NonNull;

import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;

/** The {@link Class} that implements special buttons for {@link ExtraKeysView}. */
public class SpecialButton {

    private static final HashMap<String, SpecialButton> map = new HashMap<>();

    public static final SpecialButton CTRL = new SpecialButton("CTRL");
    public static final SpecialButton ALT = new SpecialButton("ALT");
    public static final SpecialButton SHIFT = new SpecialButton("SHIFT");
    public static final SpecialButton FN = new SpecialButton("FN");

    /** The special button key. */
    private final String key;
    private final int mHash;

    /**
     * Initialize a {@link SpecialButton}.
     *
     * @param key The unique key name for the special button. The key is registered in {@link #map}
     *            with which the {@link SpecialButton} can be retrieved via a call to
     *            {@link #valueOf(String)}.
     */
    public SpecialButton(@NonNull final String key) {
        this.key = key;
        this.mHash = key.hashCode();
        map.put(key, this);
    }

    /** Get {@link #key} for this {@link SpecialButton}. */
    public String getKey() {
        return key;
    }

    /**
     * Get the {@link SpecialButton} for {@code key}.
     *
     * @param key The unique key name for the special button.
     */
    public static SpecialButton valueOf(String key) {
        if (key == null) return null;
        SpecialButton button = map.get(key);
        if (button == null) {
            button = map.get(key.toUpperCase(Locale.ROOT));
        }
        return button;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        SpecialButton that = (SpecialButton) o;
        return Objects.equals(key, that.key);
    }

    @Override
    public int hashCode() {
        return mHash;
    }

    @NonNull
    @Override
    public String toString() {
        return key;
    }

}
