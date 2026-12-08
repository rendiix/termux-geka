package com.termux.terminal;

import java.util.Arrays;

/**
 * Thread-safe cache bridging the Rust {@code ttf-parser} font metrics engine and Java rendering.
 * Stores dimensionless glyph constraints so font-size changes (pinch-to-zoom) reuse cached entries.
 */
public final class TerminalFontMetrics {

    public static final int PROFILE_ARRAY_LEN = 198;
    public static final int CONSTRAINT_ARRAY_LEN = 8;

    public static final int NERD_NONE = 0;
    public static final int NERD_MONO = 1;
    public static final int NERD_NON_MONO = 2;

    private static volatile Profile sActiveProfile = null;
    private static final Object LOAD_LOCK = new Object();

    private TerminalFontMetrics() {}

    public static final class Profile {
        private static final int CACHE_BITS = 11;
        private static final int CACHE_SIZE = 1 << CACHE_BITS;
        private static final int CACHE_MASK = CACHE_SIZE - 1;
        private static final int MAX_PROBES = 8;

        public final long signature;
        public final boolean isMonospace;
        public final int nerdVariant;
        public final float unitsPerEm;
        public final float refCellWidth;
        public final float ascender;
        public final float descender;
        public final float capHeight;
        public final float[] asciiScale;
        public final float[] asciiDxCells;

        private final Object mCacheLock = new Object();
        private final int[] mKeys = new int[CACHE_SIZE];
        private final float[] mValues = new float[CACHE_SIZE * CONSTRAINT_ARRAY_LEN];

        Profile(long signature, float[] data198) {
            this.signature = signature;
            this.isMonospace = data198[1] >= 0.5f;
            this.nerdVariant = Math.round(data198[2]);
            this.unitsPerEm = data198[3] > 0f ? data198[3] : 1000f;
            this.refCellWidth = data198[4] > 0f ? data198[4] : 600f;
            this.ascender = data198[5];
            this.descender = data198[6];
            this.capHeight = data198[7];
            this.asciiScale = new float[95];
            this.asciiDxCells = new float[95];
            System.arraycopy(data198, 8, this.asciiScale, 0, 95);
            System.arraycopy(data198, 103, this.asciiDxCells, 0, 95);
            Arrays.fill(mKeys, -1);
        }

        /**
         * Look up or compute the 8-float constraint tuple for {@code (codePoint, wCols)}.
         * Layout: {@code [status, scale1, dx1Cells, dy1Upem, scale2, dx2Cells, dy2Upem, overflow]}.
         * Returns {@code false} if the glyph is missing from the primary TTF (needs Paint fallback).
         */
        public boolean getGlyphConstraint(int codePoint, int wCols, float[] out8) {
            if (codePoint < 0 || codePoint > 0x10FFFF || out8 == null || out8.length < CONSTRAINT_ARRAY_LEN) {
                return false;
            }
            if (sActiveProfile != this) {
                return false;
            }
            synchronized (mCacheLock) {
                if (sActiveProfile != this) {
                    return false;
                }
                int colsClamped = (wCols <= 1) ? 1 : 2;
                int key = (codePoint << 2) | colsClamped;
                int baseSlot = ((key ^ (key >>> 11)) * 0x9E3779B9) >>> (32 - CACHE_BITS);

                int targetSlot = -1;
                for (int p = 0; p < MAX_PROBES; p++) {
                    int slot = (baseSlot + p) & CACHE_MASK;
                    int existing = mKeys[slot];
                    if (existing == key) {
                        int valOff = slot * CONSTRAINT_ARRAY_LEN;
                        if (mValues[valOff] <= 0f) {
                            return false;
                        }
                        System.arraycopy(mValues, valOff, out8, 0, CONSTRAINT_ARRAY_LEN);
                        return true;
                    }
                    if (existing == -1) {
                        targetSlot = slot;
                        break;
                    }
                }
                if (targetSlot < 0) {
                    targetSlot = baseSlot;
                }

                boolean ok;
                try {
                    ok = NativeStyling.computeGlyphConstraint(codePoint, colsClamped, out8);
                } catch (UnsatisfiedLinkError e) {
                    ok = false;
                }
                if (sActiveProfile != this) {
                    return false;
                }

                mKeys[targetSlot] = key;
                int valOff = targetSlot * CONSTRAINT_ARRAY_LEN;
                if (ok && out8[0] > 0f) {
                    System.arraycopy(out8, 0, mValues, valOff, CONSTRAINT_ARRAY_LEN);
                    return true;
                } else {
                    mValues[valOff] = 0f;
                    return false;
                }
            }
        }
    }

    public static Profile setActiveFontFile(String path, long signature) {
        if (path == null || path.isEmpty()) {
            clearActiveFont();
            return null;
        }
        synchronized (LOAD_LOCK) {
            Profile cur = sActiveProfile;
            if (cur != null && signature != 0L && cur.signature == signature) {
                return cur;
            }
            float[] buf = new float[PROFILE_ARRAY_LEN];
            boolean ok;
            try {
                ok = NativeStyling.loadFontMetricsFromFile(path, signature, buf);
            } catch (UnsatisfiedLinkError e) {
                ok = false;
            }
            if (!ok || buf[0] <= 0f) {
                try {
                    NativeStyling.clearFontMetrics();
                } catch (UnsatisfiedLinkError ignored) {
                }
                sActiveProfile = null;
                return null;
            }
            Profile profile = new Profile(signature, buf);
            sActiveProfile = profile;
            return profile;
        }
    }

    public static Profile setActiveFontBytes(byte[] bytes, long signature) {
        if (bytes == null || bytes.length == 0) {
            clearActiveFont();
            return null;
        }
        synchronized (LOAD_LOCK) {
            Profile cur = sActiveProfile;
            if (cur != null && signature != 0L && cur.signature == signature) {
                return cur;
            }
            float[] buf = new float[PROFILE_ARRAY_LEN];
            boolean ok;
            try {
                ok = NativeStyling.loadFontMetricsFromBytes(bytes, signature, buf);
            } catch (UnsatisfiedLinkError e) {
                ok = false;
            }
            if (!ok || buf[0] <= 0f) {
                try {
                    NativeStyling.clearFontMetrics();
                } catch (UnsatisfiedLinkError ignored) {
                }
                sActiveProfile = null;
                return null;
            }
            Profile profile = new Profile(signature, buf);
            sActiveProfile = profile;
            return profile;
        }
    }

    public static void clearActiveFont() {
        synchronized (LOAD_LOCK) {
            sActiveProfile = null;
            try {
                NativeStyling.clearFontMetrics();
            } catch (UnsatisfiedLinkError ignored) {
            }
        }
    }

    public static Profile getActiveProfile() {
        return sActiveProfile;
    }

    public static long getActiveSignature() {
        Profile cur = sActiveProfile;
        return cur != null ? cur.signature : 0L;
    }
}
