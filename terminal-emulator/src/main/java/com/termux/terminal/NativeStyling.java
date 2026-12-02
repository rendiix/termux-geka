package com.termux.terminal;

import androidx.annotation.Keep;

@Keep
public final class NativeStyling {
    static {
        System.loadLibrary("termux_core");
    }

    private NativeStyling() {}

    public static native long getColorGeneration();
    public static native long getFontGeneration();
    public static native boolean loadActivePalette(String termuxDir, int[] outArgb259);
    public static native boolean parseColorPalette(String content, int[] outArgb259);
    public static native int getColorThemeCount();
    public static native String[] queryColorThemes(String query, int filterMode, int[] outFlatInts);
    public static native String getColorThemeLicense(String themeId);
    public static native String detectActiveColorId(String termuxDir);
    public static native String applyColorTheme(String termuxDir, String themeId, int[] outArgb259);
    public static native String[] inspectFontState(String termuxDir, long[] outMeta3);
    public static native String detectActiveFontId(String termuxDir);
    public static native String applyFontFiles(
        String termuxDir,
        String fontId,
        byte[] regular,
        byte[] bold,
        byte[] italic,
        byte[] boldItalic,
        byte[] thin
    );
    public static native String formatDisplayName(String fileName);
    public static native boolean loadFontMetricsFromFile(String fontPath, long signature, float[] outProfile198);
    public static native boolean loadFontMetricsFromBytes(byte[] fontBytes, long signature, float[] outProfile198);
    public static native void clearFontMetrics();
    public static native boolean computeGlyphConstraint(int codePoint, int wCols, float[] outConstraint8);
}
