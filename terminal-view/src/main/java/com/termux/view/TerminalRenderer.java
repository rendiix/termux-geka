package com.termux.view;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathEffect;
import android.graphics.PorterDuff;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.Typeface;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalFontMetrics;
import com.termux.terminal.TerminalUrlUtils;
import com.termux.terminal.TextStyle;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.regex.Matcher;

/**
 * Renderer of a {@link TerminalEmulator} into a {@link Canvas}.
 * <p/>
 * Saves font metrics, so needs to be recreated each time the typeface or font size changes.
 */
public final class TerminalRenderer {

    final int mTextSize;
    final Typeface mTypeface;
    public final Typeface mTypefaceRegular;
    public final Typeface mTypefaceBold;
    public final Typeface mTypefaceItalic;
    public final Typeface mTypefaceBoldItalic;
    public final Typeface mTypefaceThin;
    public final boolean mHasRealBold;
    public final boolean mHasRealItalic;
    public final boolean mHasRealBoldItalic;
    public final boolean mHasRealThin;
    private final boolean mBoldMatchesRegularAdvance;
    private final boolean mItalicMatchesRegularAdvance;
    private final boolean mBoldItalicMatchesRegularAdvance;
    private final boolean mThinMatchesRegularAdvance;

    private int mCachedLinkColorBg = 0;
    private int mCachedLinkColorPaletteId = 0;
    private int mCachedLinkColorValue = 0;
    private boolean mHasCachedLinkColor = false;

    private final Paint mTextPaint = new Paint();
    private final Paint mLigaturePaint = new Paint();
    private final TrackedPaint mTrackedTextPaint = new TrackedPaint(mTextPaint);
    private final TrackedPaint mTrackedLigaturePaint = new TrackedPaint(mLigaturePaint);
    private final Paint mMeasurePaint = new Paint();
    private final Paint mUnderlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mUnderlinePath = new Path();
    private final Paint mBoxFillPaint = new Paint();
    private final Rect mClipBounds = new Rect();
    private PathEffect mDottedPathEffect;
    private PathEffect mDashedPathEffect;

    private TerminalGraphicsRenderer mGraphicsRenderer = new TerminalGraphicsRenderer();
    private final TerminalGeometryRenderer mGeometryRenderer = new TerminalGeometryRenderer();

    private static final boolean[] LIGATURE_TRIGGER_ASCII = new boolean[128];
    private static final char[] PRINTABLE_ASCII = new char[95];
    static {
        String triggers = "!#$%&*+-./:;<=>?@\\^_|~";
        for (int i = 0; i < triggers.length(); i++) {
            LIGATURE_TRIGGER_ASCII[triggers.charAt(i)] = true;
        }
        for (int i = 0; i < PRINTABLE_ASCII.length; i++) {
            PRINTABLE_ASCII[i] = (char) (32 + i);
        }
    }

    private static final int URL_CACHE_SIZE = 128;
    private final long[] mUrlCacheHash = new long[URL_CACHE_SIZE];
    private final int[] mUrlCacheLen = new int[URL_CACHE_SIZE];
    private final int[][] mUrlCacheRanges = new int[URL_CACHE_SIZE][];

    // Reusable snapshot & per-row scratch buffers for zero-GC snapshot rendering
    private int[] mSnapInts = new int[0];
    private ByteBuffer mCachedSnapByteBuf;
    private IntBuffer mCachedSnapIntBuf;
    private TerminalEmulator mLastSnapshotEmulator;
    private long mLastSnapshotVersion = 0L;
    private int mLastSnapshotTotalInts = 0;
    private int mLastParsedCombining = 0;
    private final long[] mSnapshotVersionOut = new long[1];

    // Hardware-accelerated API 29+ position-independent per-row RenderNode cache
    private RowCache mApi29RowCache;
    private boolean mHasRowCacheConfig = false;
    private int mRowCacheColumns = 0;
    private int mRowCacheDefaultFg = 0;
    private int mRowCacheDefaultBg = 0;
    private boolean mRowCacheReverseVideo = false;
    private int mRowCacheLinkKey = 0;
    private int mRowCacheEpoch = 1;
    private int[] mActivePalette;
    private int[] mCachedRowInspect = new int[0];
    private long[] mCachedRowBaseHash = new long[0];
    private int mCachedRowMetaRows = 0;
    private int mCachedRowMetaCols = 0;
    private int mCachedRowMetaClearColor = 0;
    private boolean mCachedRowMetaReverseVideo = false;
    private boolean mCachedRowMetaValid = false;
    private final int[] mRowInspectOut = new int[1];
    private final int[] mCursorResolveOut = new int[5];
    private char[] mRowChars = new char[512];
    private int[] mColCharOffset = new int[256];
    private int[] mColCharCount = new int[256];
    private int[] mColFlags = new int[256];
    private int[] mColFg = new int[256];
    private int[] mColBg = new int[256];
    private int[] mColWidth = new int[256];
    private boolean[] mColIsUrl = new boolean[256];
    private int[] mCharToCol = new int[512];
    private int[] mCombiningCellIdx = new int[64];
    private int[] mCombiningOffset = new int[64];
    private int[] mCombiningLen = new int[64];
    private int[] mCombiningCodePoints = new int[128];
    private int mCombiningTableEndInt = 0;
    private int mLastParsedUnderlineColors = 0;
    private int[] mUnderlineColorCellIdx = new int[64];
    private int[] mUnderlineColorArgb = new int[64];
    private int[] mColUnderlineColor = new int[256];
    private Matcher mUrlMatcher;
    private final MutableCharArraySeq mUrlScanSeq = new MutableCharArraySeq();

    private static final class MutableCharArraySeq implements CharSequence {
        private char[] mBuf = new char[0];
        private int mLen = 0;

        MutableCharArraySeq set(char[] buf, int len) {
            mBuf = buf;
            mLen = len;
            return this;
        }

        @Override
        public int length() {
            return mLen;
        }

        @Override
        public char charAt(int index) {
            return mBuf[index];
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new String(mBuf, start, end - start);
        }
    }

    // Reusable per-row run buffers for 2-pass coalesced background + foreground rendering
    private int[] mRunStartCol = new int[128];
    private int[] mRunCols = new int[128];
    private int[] mRunStartChar = new int[128];
    private int[] mRunChars = new int[128];
    private int[] mRunFlags = new int[128];
    private int[] mRunResolvedFg = new int[128];
    private int[] mRunResolvedBg = new int[128];
    private float[] mRunMes = new float[128];
    private int[] mRunMeta = new int[128]; // bit 0: nextCellBlank, bit 1: isUrl
    private int[] mRunUnderlineColor = new int[128];
    final float mLineSpacingMultiplier;
    final boolean mFontLigaturesEnabled;
    private int mBackgroundAlpha = 255;

    private static final int RUN_META_NEXT_BLANK = 1;
    private static final int RUN_META_IS_URL = 2;

    private int[] mSearchMatches;
    private int mActiveSearchMatchIndex = -1;
    private final Paint mSearchStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Cached cursor cell snapshot from last render() to avoid redundant fillSnapshot() in renderCursor()
    private boolean mCursorCacheValid = false;
    private boolean mCachedCursorInViewport = false;
    private boolean mHasCachedCursor = false;
    private TerminalEmulator mCachedCursorEmulator;
    private int mCachedCursorTopRow;
    private int mCachedCursorRequestedTopRow;
    private int mCachedCursorCol;
    private int mCachedCursorRow;
    private int mCachedCursorStyle;
    private int mCachedCursorModeFlags;
    private int mCachedCursorColor;
    private int mCachedCursorDefaultFg;
    private int mCachedCursorDefaultBg;
    private int mCachedCursorFlags;
    private int mCachedCursorWidthCols;
    private int mCachedCursorDrawCol;
    private int mCachedCursorCharCount;
    private float mCachedCursorMeasuredWidth;
    private final char[] mCachedCursorChars = new char[16];

    /** The width of a single mono spaced character obtained by {@link Paint#measureText(String)} on a single 'X'. */
    final float mFontWidth;
    private final float mInvFontWidth;
    /** The {@link Paint#getFontSpacing()}. See http://www.fampennings.nl/maarten/android/08numgrid/font.png */
    final int mFontLineSpacing;
    /** The {@link Paint#ascent()}. See http://www.fampennings.nl/maarten/android/08numgrid/font.png */
    private final float mFontAscent;
    final float mFontDescent;
    final float mFontVerticalPadding;
    final float mCursorHeight;
    /** The {@link #mFontLineSpacing} + {@link #mFontAscent}. */
    final int mFontLineSpacingAndAscent;

    private final float[] asciiMeasures = new float[127];
    private final boolean[] mAsciiWidthMismatch = new boolean[127];
    private static final int MEASURE_CACHE_SETS = 512;
    private static final int MEASURE_CACHE_MASK = MEASURE_CACHE_SETS - 1;
    private final int[] mMeasureCacheKeys = new int[MEASURE_CACHE_SETS * 2];
    private final float[] mMeasureCacheValues = new float[MEASURE_CACHE_SETS * 2];

    private final TerminalFontMetrics.Profile mFontProfile;
    private final boolean mIsProportionalFont;
    private final float[] mTempConstraint = new float[TerminalFontMetrics.CONSTRAINT_ARRAY_LEN];

    static final int ROW_BLINK_SLOW = 1;
    static final int ROW_BLINK_RAPID = 2;
    static final int ROW_HAS_CONTENT = 4;

    private boolean mSlowTextBlinkVisible = true;
    private boolean mRapidTextBlinkVisible = true;
    private boolean mHasVisibleSlowBlinkCells = false;
    private boolean mHasVisibleRapidBlinkCells = false;

    public void setSlowTextBlinkVisible(boolean visible) {
        mSlowTextBlinkVisible = visible;
    }

    public void toggleSlowTextBlinkVisible() {
        mSlowTextBlinkVisible = !mSlowTextBlinkVisible;
    }

    public void setRapidTextBlinkVisible(boolean visible) {
        mRapidTextBlinkVisible = visible;
    }

    public void toggleRapidTextBlinkVisible() {
        mRapidTextBlinkVisible = !mRapidTextBlinkVisible;
    }

    public boolean hasVisibleSlowBlinkCells() {
        return mHasVisibleSlowBlinkCells;
    }

    public boolean hasVisibleRapidBlinkCells() {
        return mHasVisibleRapidBlinkCells;
    }

    public boolean hasVisibleBlinkCells() {
        return mHasVisibleSlowBlinkCells || mHasVisibleRapidBlinkCells;
    }

    static long inspectAndHashRow(int[] ints, int rowIntBase, int columns, int canvasClearColor, int visualAttrMask,
                                  int[] combCellIdx, int[] combOffset, int[] combLen, int[] combCps,
                                  int combStart, int combEnd, int rowCellBase, int[] outInspect) {
        return inspectAndHashRow(ints, rowIntBase, columns, canvasClearColor, false, visualAttrMask,
            combCellIdx, combOffset, combLen, combCps, combStart, combEnd,
            null, null, 0, 0, rowCellBase, outInspect);
    }

    static long inspectAndHashRow(int[] ints, int rowIntBase, int columns, int canvasClearColor, int visualAttrMask,
                                  int[] combCellIdx, int[] combOffset, int[] combLen, int[] combCps,
                                  int combStart, int combEnd,
                                  int[] ucolorCellIdx, int[] ucolorArgb, int ucolorStart, int ucolorEnd,
                                  int rowCellBase, int[] outInspect) {
        return inspectAndHashRow(ints, rowIntBase, columns, canvasClearColor, false, visualAttrMask,
            combCellIdx, combOffset, combLen, combCps, combStart, combEnd,
            ucolorCellIdx, ucolorArgb, ucolorStart, ucolorEnd, rowCellBase, outInspect);
    }

    static long inspectAndHashRow(int[] ints, int rowIntBase, int columns, int canvasClearColor, boolean reverseVideo,
                                  int visualAttrMask,
                                  int[] combCellIdx, int[] combOffset, int[] combLen, int[] combCps,
                                  int combStart, int combEnd,
                                  int[] ucolorCellIdx, int[] ucolorArgb, int ucolorStart, int ucolorEnd,
                                  int rowCellBase, int[] outInspect) {
        int mask = 0;
        long hash = 0xcbf29ce484222325L;
        hash ^= 0; // blinkStateMask = 0
        hash *= 0x100000001b3L;
        hash ^= columns;
        hash *= 0x100000001b3L;
        hash ^= -1; // selx1 = -1
        hash *= 0x100000001b3L;
        hash ^= -1; // selx2 = -1
        hash *= 0x100000001b3L;
        int end = rowIntBase + columns * 4;
        for (int off = rowIntBase; off < end; off += 4) {
            int cp = ints[off];
            int flags = ints[off + 1];
            int fg = ints[off + 2];
            int bg = ints[off + 3];
            if ((flags & TextStyle.CHARACTER_ATTRIBUTE_BLINK) != 0) {
                if ((flags & TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID) != 0) {
                    mask |= ROW_BLINK_RAPID;
                } else {
                    mask |= ROW_BLINK_SLOW;
                }
            }
            int effectiveBg = reverseVideo ? fg : bg;
            if ((cp != ' ' && cp != 0)
                    || effectiveBg != canvasClearColor
                    || (flags & (visualAttrMask | (1 << 16) | (1 << 17))) != 0) {
                mask |= ROW_HAS_CONTENT;
            }
            hash ^= cp;
            hash *= 0x100000001b3L;
            hash ^= flags;
            hash *= 0x100000001b3L;
            hash ^= fg;
            hash *= 0x100000001b3L;
            hash ^= bg;
            hash *= 0x100000001b3L;
        }
        for (int ci = combStart; ci < combEnd; ci++) {
            hash ^= (combCellIdx[ci] - rowCellBase);
            hash *= 0x100000001b3L;
            int len = combLen[ci];
            hash ^= len;
            hash *= 0x100000001b3L;
            int off = combOffset[ci];
            for (int k = 0; k < len; k++) {
                hash ^= combCps[off + k];
                hash *= 0x100000001b3L;
            }
        }
        for (int ui = ucolorStart; ui < ucolorEnd; ui++) {
            hash ^= (ucolorCellIdx[ui] - rowCellBase);
            hash *= 0x100000001b3L;
            hash ^= ucolorArgb[ui];
            hash *= 0x100000001b3L;
        }
        outInspect[0] = mask;
        return (hash == 0L) ? 1L : hash;
    }

    static int inspectRowFast(int[] ints, int rowIntBase, int columns, int canvasClearColor, int visualAttrMask) {
        return inspectRowFast(ints, rowIntBase, columns, canvasClearColor, false, visualAttrMask);
    }

    static int inspectRowFast(int[] ints, int rowIntBase, int columns, int canvasClearColor, boolean reverseVideo, int visualAttrMask) {
        int mask = 0;
        int end = rowIntBase + columns * 4;
        for (int off = rowIntBase; off < end; off += 4) {
            int cp = ints[off];
            int flags = ints[off + 1];
            int effectiveBg = reverseVideo ? ints[off + 2] : ints[off + 3];
            if ((flags & TextStyle.CHARACTER_ATTRIBUTE_BLINK) != 0) {
                if ((flags & TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID) != 0) {
                    mask |= ROW_BLINK_RAPID;
                } else {
                    mask |= ROW_BLINK_SLOW;
                }
            }
            if ((cp != ' ' && cp != 0)
                    || effectiveBg != canvasClearColor
                    || (flags & (visualAttrMask | (1 << 16) | (1 << 17))) != 0) {
                mask |= ROW_HAS_CONTENT;
            }
        }
        return mask;
    }

    static long mixRowCacheKey(long rowHash, int cursorX, int cursorColor, int cursorShape) {
        if (cursorX < 0) {
            return rowHash;
        }
        long h = rowHash;
        h ^= (cursorX + 1L) * 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h ^= ((long) cursorColor << 8) ^ (cursorShape & 0xFFL);
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        return (h == 0L) ? 1L : h;
    }

    static long computeRowHash(int[] ints, int rowIntBase, int columns, int selx1, int selx2,
                               int[] combCellIdx, int[] combOffset, int[] combLen, int[] combCps,
                               int combStart, int combEnd, int rowCellBase) {
        return computeRowHash(ints, rowIntBase, columns, selx1, selx2,
            combCellIdx, combOffset, combLen, combCps, combStart, combEnd, rowCellBase, 0);
    }

    static long computeRowHash(int[] ints, int rowIntBase, int columns, int selx1, int selx2,
                               int[] combCellIdx, int[] combOffset, int[] combLen, int[] combCps,
                               int combStart, int combEnd, int rowCellBase, boolean blinkHidden) {
        return computeRowHash(ints, rowIntBase, columns, selx1, selx2,
            combCellIdx, combOffset, combLen, combCps, combStart, combEnd, rowCellBase, blinkHidden ? 1 : 0);
    }

    static long computeRowHash(int[] ints, int rowIntBase, int columns, int selx1, int selx2,
                               int[] combCellIdx, int[] combOffset, int[] combLen, int[] combCps,
                               int combStart, int combEnd, int rowCellBase, int blinkStateMask) {
        return computeRowHash(ints, rowIntBase, columns, selx1, selx2,
            combCellIdx, combOffset, combLen, combCps, combStart, combEnd,
            null, null, 0, 0, rowCellBase, blinkStateMask);
    }

    static long computeRowHash(int[] ints, int rowIntBase, int columns, int selx1, int selx2,
                               int[] combCellIdx, int[] combOffset, int[] combLen, int[] combCps,
                               int combStart, int combEnd,
                               int[] ucolorCellIdx, int[] ucolorArgb, int ucolorStart, int ucolorEnd,
                               int rowCellBase, int blinkStateMask) {
        long hash = 0xcbf29ce484222325L;
        hash ^= blinkStateMask;
        hash *= 0x100000001b3L;
        hash ^= columns;
        hash *= 0x100000001b3L;
        hash ^= selx1;
        hash *= 0x100000001b3L;
        hash ^= selx2;
        hash *= 0x100000001b3L;
        int end = rowIntBase + columns * 4;
        for (int i = rowIntBase; i < end; i++) {
            hash ^= ints[i];
            hash *= 0x100000001b3L;
        }
        for (int ci = combStart; ci < combEnd; ci++) {
            hash ^= (combCellIdx[ci] - rowCellBase);
            hash *= 0x100000001b3L;
            int len = combLen[ci];
            hash ^= len;
            hash *= 0x100000001b3L;
            int off = combOffset[ci];
            for (int k = 0; k < len; k++) {
                hash ^= combCps[off + k];
                hash *= 0x100000001b3L;
            }
        }
        for (int ui = ucolorStart; ui < ucolorEnd; ui++) {
            hash ^= (ucolorCellIdx[ui] - rowCellBase);
            hash *= 0x100000001b3L;
            hash ^= ucolorArgb[ui];
            hash *= 0x100000001b3L;
        }
        return (hash == 0L) ? 1L : hash;
    }

    private static long packRowSelection(int row, int columns, int selectionY1, int selectionY2,
                                         int normSelY1, int normSelY2, int blockSelX1, int blockSelX2,
                                         int selectionX1, int selectionX2, boolean blockSelection) {
        int selx1 = -1, selx2 = -1;
        if (blockSelection) {
            if (row >= normSelY1 && row <= normSelY2) {
                selx1 = blockSelX1;
                selx2 = blockSelX2;
            }
        } else if (row >= selectionY1 && row <= selectionY2) {
            selx1 = (row == selectionY1) ? selectionX1 : 0;
            selx2 = (row == selectionY2) ? selectionX2 : columns - 1;
        }
        return (((long) selx1) << 32) | (selx2 & 0xffffffffL);
    }

    public TerminalRenderer(int textSize, Typeface typeface) {
        this(textSize, typeface,
            typeface != null ? Typeface.create(typeface, Typeface.BOLD) : null,
            typeface != null ? Typeface.create(typeface, Typeface.ITALIC) : null,
            typeface != null ? Typeface.create(typeface, Typeface.BOLD_ITALIC) : null,
            null);
    }

    public TerminalRenderer(int textSize, Typeface regular, Typeface bold, Typeface italic, Typeface boldItalic) {
        this(textSize, regular, bold, italic, boldItalic, null);
    }

    public TerminalRenderer(int textSize, Typeface regular, Typeface bold, Typeface italic, Typeface boldItalic, Typeface thin) {
        this(textSize, regular, bold, italic, boldItalic, thin, 1.0f, true);
    }

    public TerminalRenderer(int textSize, Typeface regular, Typeface bold, Typeface italic, Typeface boldItalic, Typeface thin,
                            float lineSpacingMultiplier, boolean fontLigaturesEnabled) {
        mTextSize = textSize;
        mLineSpacingMultiplier = (Float.isFinite(lineSpacingMultiplier) && lineSpacingMultiplier >= 1.0f)
            ? Math.min(2.0f, lineSpacingMultiplier) : 1.0f;
        mFontLigaturesEnabled = fontLigaturesEnabled;
        mTypeface = (regular != null) ? regular : Typeface.MONOSPACE;
        mTypefaceRegular = mTypeface;

        boolean isSystemMonospace = (regular == null || mTypefaceRegular == Typeface.MONOSPACE);
        Typeface resolvedBold = (bold != null) ? bold : (isSystemMonospace ? Typeface.create(mTypefaceRegular, Typeface.BOLD) : null);
        Typeface resolvedItalic = (italic != null) ? italic : (isSystemMonospace ? Typeface.create(mTypefaceRegular, Typeface.ITALIC) : null);
        Typeface resolvedBoldItalic = (boldItalic != null) ? boldItalic : (isSystemMonospace ? Typeface.create(mTypefaceRegular, Typeface.BOLD_ITALIC) : null);

        mTypefaceBold = resolvedBold;
        mTypefaceItalic = resolvedItalic;
        mTypefaceBoldItalic = resolvedBoldItalic;
        mTypefaceThin = thin;

        mHasRealBold = (mTypefaceBold != null && !mTypefaceBold.equals(mTypefaceRegular));
        mHasRealItalic = (mTypefaceItalic != null && !mTypefaceItalic.equals(mTypefaceRegular));
        mHasRealBoldItalic = (mTypefaceBoldItalic != null && !mTypefaceBoldItalic.equals(mTypefaceRegular) && !mTypefaceBoldItalic.equals(mTypefaceBold) && !mTypefaceBoldItalic.equals(mTypefaceItalic));
        mHasRealThin = (mTypefaceThin != null && !mTypefaceThin.equals(mTypefaceRegular));

        mTextPaint.setTypeface(mTypefaceRegular);
        mTextPaint.setAntiAlias(true);
        mTextPaint.setSubpixelText(true);
        mTextPaint.setTextSize(textSize);
        mTextPaint.setFontFeatureSettings("'liga' 0, 'calt' 0, 'dlig' 0");

        mLigaturePaint.setTypeface(mTypefaceRegular);
        mLigaturePaint.setAntiAlias(true);
        mLigaturePaint.setSubpixelText(true);
        mLigaturePaint.setTextSize(textSize);
        mLigaturePaint.setFontFeatureSettings(mFontLigaturesEnabled ? "'calt' 1, 'liga' 1" : "'liga' 0, 'calt' 0, 'dlig' 0");
        mTrackedTextPaint.initFromPaint(mTypefaceRegular);
        mTrackedLigaturePaint.initFromPaint(mTypefaceRegular);

        mMeasurePaint.setTypeface(mTypefaceRegular);
        mMeasurePaint.setAntiAlias(true);
        mMeasurePaint.setSubpixelText(true);
        mMeasurePaint.setTextSize(textSize);
        mMeasurePaint.setFontFeatureSettings("'liga' 0, 'calt' 0, 'dlig' 0");

        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        mFontAscent = fm.ascent;
        mFontDescent = fm.descent;
        float fontHeight = mFontDescent - fm.ascent;
        int baseLineSpacing = Math.max(1, (int) Math.ceil(Math.max(mTextPaint.getFontSpacing(), fontHeight)));
        mFontLineSpacing = Math.max(baseLineSpacing, (int) Math.ceil(baseLineSpacing * mLineSpacingMultiplier));
        mFontLineSpacingAndAscent = Math.round(mFontLineSpacing + mFontAscent);

        mFontProfile = isSystemMonospace ? null : TerminalFontMetrics.getActiveProfile();
        mIsProportionalFont = (mFontProfile != null && !mFontProfile.isMonospace);

        for (int i = 0; i < PRINTABLE_ASCII.length; i++) {
            asciiMeasures[32 + i] = measureExactAdvance(mTextPaint, PRINTABLE_ASCII, i, 1);
        }
        float measuredX = mIsProportionalFont ? Math.max(asciiMeasures['X'], asciiMeasures['0']) : asciiMeasures['X'];
        mFontWidth = (measuredX > 0f) ? measuredX : Math.max(1f, textSize * 0.6f);
        mInvFontWidth = 1f / mFontWidth;
        if (!mIsProportionalFont) {
            for (int c = 32; c < asciiMeasures.length; c++) {
                mAsciiWidthMismatch[c] = Math.abs(asciiMeasures[c] * mInvFontWidth - 1f) > 0.01f;
            }
        }

        mBoldMatchesRegularAdvance = !mIsProportionalFont && typefaceMatchesWidth(mHasRealBold, mTypefaceBold, mMeasurePaint, mFontWidth);
        mItalicMatchesRegularAdvance = !mIsProportionalFont && typefaceMatchesWidth(mHasRealItalic, mTypefaceItalic, mMeasurePaint, mFontWidth);
        mBoldItalicMatchesRegularAdvance = !mIsProportionalFont && typefaceMatchesWidth(mHasRealBoldItalic, mTypefaceBoldItalic, mMeasurePaint, mFontWidth);
        mThinMatchesRegularAdvance = !mIsProportionalFont && typefaceMatchesWidth(mHasRealThin, mTypefaceThin, mMeasurePaint, mFontWidth);
        mMeasurePaint.setTypeface(mTypefaceRegular);

        if (fontHeight > mFontLineSpacing) {
            fontHeight = mFontLineSpacing;
        }
        mCursorHeight = fontHeight;
        mFontVerticalPadding = Math.max(0f, (mFontLineSpacing - fontHeight) / 2f);

        mUnderlinePaint.setStyle(Paint.Style.STROKE);
        mUnderlinePaint.setStrokeWidth(Math.max(1.5f, textSize / 14f));
        mBoxFillPaint.setStyle(Paint.Style.FILL);
        mBoxFillPaint.setAntiAlias(false);

        mSearchStrokePaint.setStyle(Paint.Style.STROKE);
        mSearchStrokePaint.setStrokeWidth(Math.max(2f, textSize / 12f));
        mSearchStrokePaint.setColor(0xFFFFAB40);

        float dotSize = Math.max(1.5f, mFontWidth * 0.2f);
        mDottedPathEffect = new DashPathEffect(new float[]{dotSize, dotSize * 1.5f}, 0);
        mDashedPathEffect = new DashPathEffect(new float[]{mFontWidth * 0.4f, mFontWidth * 0.3f}, 0);

        Arrays.fill(mMeasureCacheKeys, -1);
    }

    private static boolean typefaceMatchesWidth(boolean hasStyle, Typeface tf, Paint paint, float refWidth) {
        if (!hasStyle || tf == null || refWidth <= 0f) return true;
        paint.setTypeface(tf);
        char[] probe = new char[] { 'X' };
        float adv = measureExactAdvance(paint, probe, 0, 1);
        return adv > 0f && Math.abs(adv - refWidth) <= refWidth * 0.005f;
    }

    static float measureExactAdvance(Paint paint, char[] text, int index, int count) {
        if (text == null || count <= 0) return 0f;
        int end = index + count;
        float adv = paint.getRunAdvance(text, index, end, index, end, false, end);
        if (adv > 0f) {
            return adv;
        }
        return paint.measureText(text, index, count);
    }

    private float measureCodePoint(char[] line, int index, int count, int codePoint) {
        if (count == 1 && codePoint >= 32 && codePoint < asciiMeasures.length) {
            return asciiMeasures[codePoint];
        }
        boolean singleCodePoint = (count == 1) || (count == 2 && Character.isHighSurrogate(line[index]));
        if (!singleCodePoint) {
            return measureExactAdvance(mMeasurePaint, line, index, count);
        }
        int base = ((codePoint ^ (codePoint >>> 10)) & MEASURE_CACHE_MASK) << 1;
        if (mMeasureCacheKeys[base] == codePoint) {
            return mMeasureCacheValues[base];
        }
        int way1 = base + 1;
        if (mMeasureCacheKeys[way1] == codePoint) {
            float hitVal = mMeasureCacheValues[way1];
            mMeasureCacheKeys[way1] = mMeasureCacheKeys[base];
            mMeasureCacheValues[way1] = mMeasureCacheValues[base];
            mMeasureCacheKeys[base] = codePoint;
            mMeasureCacheValues[base] = hitVal;
            return hitVal;
        }
        float w = measureExactAdvance(mMeasurePaint, line, index, count);
        mMeasureCacheKeys[way1] = mMeasureCacheKeys[base];
        mMeasureCacheValues[way1] = mMeasureCacheValues[base];
        mMeasureCacheKeys[base] = codePoint;
        mMeasureCacheValues[base] = w;
        return w;
    }

    private int[] ensureSnapshotInts(ByteBuffer snap) {
        int totalInts = snap.remaining() >>> 2;
        if (totalInts < 16) return null;
        if (mCachedSnapByteBuf != snap || mCachedSnapIntBuf == null || mCachedSnapIntBuf.capacity() < totalInts) {
            int savedPos = snap.position();
            int savedLim = snap.limit();
            snap.position(0);
            snap.limit(snap.capacity());
            mCachedSnapByteBuf = snap;
            mCachedSnapIntBuf = snap.asIntBuffer();
            snap.limit(savedLim);
            snap.position(savedPos);
        }
        mCachedSnapIntBuf.position(0);
        mCachedSnapIntBuf.limit(totalInts);
        if (mSnapInts.length < totalInts) {
            mSnapInts = new int[Math.max(totalInts, Math.max(1024, mSnapInts.length * 2))];
        }
        mCachedSnapIntBuf.get(mSnapInts, 0, totalInts);
        if (mSnapInts[0] != TerminalEmulator.SNAPSHOT_MAGIC) return null;
        return mSnapInts;
    }

    private void ensureRowScratchCapacity(int cols, int minChars) {
        if (mColFlags.length < cols) {
            mColCharOffset = new int[cols];
            mColCharCount = new int[cols];
            mColFlags = new int[cols];
            mColFg = new int[cols];
            mColBg = new int[cols];
            mColWidth = new int[cols];
            mColIsUrl = new boolean[cols];
            mColUnderlineColor = new int[cols];
        }
        if (mRowChars.length < minChars) {
            int newCap = Math.max(minChars, mRowChars.length * 2);
            mRowChars = Arrays.copyOf(mRowChars, newCap);
            mCharToCol = Arrays.copyOf(mCharToCol, newCap);
        }
    }

    private void ensureCombiningCapacity(int entryCount, int totalCps) {
        if (mCombiningCellIdx.length < entryCount) {
            mCombiningCellIdx = Arrays.copyOf(mCombiningCellIdx, entryCount);
            mCombiningOffset = Arrays.copyOf(mCombiningOffset, entryCount);
            mCombiningLen = Arrays.copyOf(mCombiningLen, entryCount);
        }
        if (mCombiningCodePoints.length < totalCps) {
            mCombiningCodePoints = Arrays.copyOf(
                mCombiningCodePoints, Math.max(totalCps, mCombiningCodePoints.length * 2));
        }
    }

    private static boolean hasUrlHint(char[] chars, int len) {
        for (int i = 0; i + 2 < len; i++) {
            char c = chars[i];
            if (c == ':' && chars[i + 1] == '/' && chars[i + 2] == '/') {
                return true;
            }
            if ((c == 'w' || c == 'W') && i + 3 < len
                    && (chars[i + 1] == 'w' || chars[i + 1] == 'W')
                    && (chars[i + 2] == 'w' || chars[i + 2] == 'W')
                    && chars[i + 3] == '.') {
                return true;
            }
        }
        return false;
    }

    private int findCombiningEntryIndex(int combiningCount, int cellIdx) {
        int lo = 0;
        int hi = combiningCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int val = mCombiningCellIdx[mid];
            if (val < cellIdx) lo = mid + 1;
            else if (val > cellIdx) hi = mid - 1;
            else return mid;
        }
        return -1;
    }

    private int parseCombiningTable(int[] ints, int startIntIdx, int combiningCount, int totalInts) {
        mCombiningTableEndInt = Math.max(0, startIntIdx);
        if (combiningCount <= 0 || startIntIdx < 0 || startIntIdx >= totalInts) return 0;
        if (mCombiningCellIdx.length < combiningCount) {
            mCombiningCellIdx = new int[combiningCount];
            mCombiningOffset = new int[combiningCount];
            mCombiningLen = new int[combiningCount];
        }
        int cpCursor = 0;
        int pos = startIntIdx;
        int parsed = 0;
        for (int i = 0; i < combiningCount; i++) {
            if (pos + 2 > totalInts) break;
            int cellIdx = ints[pos++];
            int extraLen = ints[pos++];
            if (extraLen < 0 || extraLen > totalInts - pos) break;
            mCombiningCellIdx[i] = cellIdx;
            mCombiningOffset[i] = cpCursor;
            mCombiningLen[i] = extraLen;
            ensureCombiningCapacity(combiningCount, cpCursor + extraLen);
            for (int k = 0; k < extraLen; k++) {
                mCombiningCodePoints[cpCursor++] = ints[pos++];
            }
            parsed++;
        }
        mCombiningTableEndInt = pos;
        return parsed;
    }

    private int parseUnderlineColorTable(int[] ints, int startIntIdx, int totalInts) {
        if (startIntIdx < 0 || startIntIdx >= totalInts) return 0;
        int count = ints[startIntIdx];
        if (count <= 0) return 0;
        if (mUnderlineColorCellIdx.length < count) {
            mUnderlineColorCellIdx = new int[count];
            mUnderlineColorArgb = new int[count];
        }
        int pos = startIntIdx + 1;
        int parsed = 0;
        for (int i = 0; i < count; i++) {
            if (pos + 2 > totalInts) break;
            mUnderlineColorCellIdx[parsed] = ints[pos++];
            mUnderlineColorArgb[parsed] = ints[pos++];
            parsed++;
        }
        return parsed;
    }

    /**
     * Resolves the snapshot cell under {@code cursorCol}, shifting left onto the leading
     * {@code WIDE_CHAR} cell only when the cursor sits on a valid paired wide-char spacer.
     * Orphan spacers are kept in place and sanitized to a single-column space.
     * Writes {@code [drawCol, cellIdx, emitCp, flags, widthCols]} into {@code out5}.
     */
    static void resolveCursorCell(int[] ints, int relRow, int columns, int cursorCol, int[] out5) {
        int drawCol = cursorCol;
        int cellIdx = relRow * columns + drawCol;
        int cellOff = 16 + cellIdx * 4;
        int cp = ints[cellOff];
        int flags = ints[cellOff + 1];
        if ((flags & (1 << 17)) != 0 && drawCol > 0) {
            int prevCellIdx = relRow * columns + (drawCol - 1);
            int prevCellOff = 16 + prevCellIdx * 4;
            int prevFlags = ints[prevCellOff + 1];
            if ((prevFlags & ((1 << 16) | (1 << 17))) == (1 << 16)) {
                drawCol--;
                cellIdx = prevCellIdx;
                cp = ints[prevCellOff];
                flags = prevFlags;
            }
        }
        boolean isOrphanSpacer = (flags & (1 << 17)) != 0;
        int emitCp = (isOrphanSpacer || cp <= 0) ? ' ' : cp;
        int cursorWidthCols = (!isOrphanSpacer && (flags & (1 << 16)) != 0) ? 2 : 1;
        out5[0] = drawCol;
        out5[1] = cellIdx;
        out5[2] = emitCp;
        out5[3] = flags;
        out5[4] = cursorWidthCols;
    }

    private void cacheCursorCellFromInts(TerminalEmulator emulator, int[] ints, int totalInts,
                                         int columns, int rows, int snapTopRow, int requestedTopRow,
                                         int cursorCol, int cursorRow, int cursorStyle, int modeFlags,
                                         int defaultFg, int defaultBg, int cursorColor, int parsedCombining) {
        mCursorCacheValid = true;
        mCachedCursorEmulator = emulator;
        mCachedCursorTopRow = snapTopRow;
        mCachedCursorRequestedTopRow = requestedTopRow;
        mCachedCursorCol = cursorCol;
        mCachedCursorRow = cursorRow;
        mCachedCursorStyle = cursorStyle;
        mCachedCursorModeFlags = modeFlags;
        mCachedCursorDefaultFg = defaultFg;
        mCachedCursorDefaultBg = defaultBg;
        mCachedCursorColor = cursorColor;

        boolean inViewport = cursorRow >= snapTopRow && cursorRow < snapTopRow + rows
            && cursorCol >= 0 && cursorCol < columns;
        mCachedCursorInViewport = inViewport;

        if ((modeFlags & TerminalEmulator.MODE_FLAG_CURSOR_VISIBLE) == 0 || !inViewport) {
            mHasCachedCursor = false;
            return;
        }

        int relRow = cursorRow - snapTopRow;
        int cellIdx = relRow * columns + cursorCol;
        int cellOff = 16 + cellIdx * 4;
        if (cellOff + 1 >= totalInts) {
            mHasCachedCursor = false;
            return;
        }

        resolveCursorCell(ints, relRow, columns, cursorCol, mCursorResolveOut);
        int drawCol = mCursorResolveOut[0];
        cellIdx = mCursorResolveOut[1];
        int cp = mCursorResolveOut[2];
        int flags = mCursorResolveOut[3];
        int cursorWidthCols = mCursorResolveOut[4];

        int charCount = Character.toChars(cp, mCachedCursorChars, 0);
        if (parsedCombining > 0 && (flags & (1 << 18)) != 0) {
            int entryIdx = findCombiningEntryIndex(parsedCombining, cellIdx);
            if (entryIdx >= 0) {
                int cpOff = mCombiningOffset[entryIdx];
                int cpLen = mCombiningLen[entryIdx];
                for (int k = 0; k < cpLen && charCount + 2 <= mCachedCursorChars.length; k++) {
                    charCount += Character.toChars(mCombiningCodePoints[cpOff + k], mCachedCursorChars, charCount);
                }
            }
        }

        int baseCp = (charCount >= 1) ? Character.codePointAt(mCachedCursorChars, 0, charCount) : ' ';
        final float measuredWidth;
        if (isGeometricChar(baseCp)) {
            measuredWidth = mFontWidth * cursorWidthCols;
        } else if (charCount == 1 && baseCp >= 32 && baseCp <= 126) {
            measuredWidth = asciiMeasures[baseCp];
        } else {
            measuredWidth = measureCodePoint(mCachedCursorChars, 0, charCount, baseCp);
        }

        mCachedCursorFlags = flags;
        mCachedCursorWidthCols = cursorWidthCols;
        mCachedCursorDrawCol = drawCol;
        mCachedCursorCharCount = charCount;
        mCachedCursorMeasuredWidth = measuredWidth;
        mHasCachedCursor = true;
    }

    static int resolveCursorColor(int cursorColor, int defaultFg, int defaultBg, boolean reverseVideo) {
        int canvasClearColor = reverseVideo ? defaultFg : defaultBg;
        if (cursorColor == 0 || cursorColor == canvasClearColor) {
            return reverseVideo ? defaultBg : defaultFg;
        }
        return cursorColor;
    }

    /** Render the terminal to a canvas with a specified row scroll, and an optional selection. */
    public final void render(TerminalEmulator mEmulator, Canvas canvas, int topRow,
                             int selectionY1, int selectionY2, int selectionX1, int selectionX2) {
        render(mEmulator, canvas, topRow, selectionY1, selectionY2, selectionX1, selectionX2, true, false);
    }

    /** Render the terminal to a canvas, optionally omitting cursor drawing. */
    public final void render(TerminalEmulator mEmulator, Canvas canvas, int topRow,
                             int selectionY1, int selectionY2, int selectionX1, int selectionX2, boolean drawCursor) {
        render(mEmulator, canvas, topRow, selectionY1, selectionY2, selectionX1, selectionX2, drawCursor, false);
    }

    public void setBackgroundAlpha(int alpha) {
        mBackgroundAlpha = Math.max(0, Math.min(255, alpha));
    }

    public int getBackgroundAlpha() {
        return mBackgroundAlpha;
    }

    static int resolveCanvasClearColorWithAlpha(int canvasClearColor, int backgroundAlpha) {
        int clamped = Math.max(0, Math.min(255, backgroundAlpha));
        return (canvasClearColor & 0x00FFFFFF) | (clamped << 24);
    }

    public void setGraphicsInvalidator(Runnable invalidator) {
        mGraphicsRenderer.setGraphicsInvalidator(invalidator);
    }

    void transferGraphicsFrom(TerminalRenderer old) {
        if (old == null || old == this) return;
        this.mGraphicsRenderer = old.mGraphicsRenderer;
        old.mGraphicsRenderer = new TerminalGraphicsRenderer();
    }

    void invalidateRowCache() {
        if (mApi29RowCache != null) {
            mApi29RowCache.invalidateAll();
        }
        mCachedRowMetaValid = false;
    }

    public void clearGraphicsDecoderState() {
        mGraphicsRenderer.clearCache();
        invalidateRowCache();
    }

    public void trimMemoryOnBackground() {
        trimMemoryOnBackground(false);
    }

    public void trimMemoryOnBackground(boolean aggressive) {
        mGraphicsRenderer.trimMemoryOnBackground(aggressive);
        if (mApi29RowCache != null) {
            if (aggressive) {
                mApi29RowCache.invalidateAll();
            } else {
                mApi29RowCache.discardDisplayLists();
            }
        }
        mCachedRowMetaValid = false;
    }

    /** Render the terminal to a canvas supporting both stream and rectangular block selection. */
    public final void render(TerminalEmulator mEmulator, Canvas canvas, int topRow,
                             int selectionY1, int selectionY2, int selectionX1, int selectionX2,
                             boolean drawCursor, boolean blockSelection) {
        if (mEmulator == null || canvas == null) {
            return;
        }
        mGraphicsRenderer.incrementRenderFrame();
        if (mEmulator.getCachedTopRow() != topRow) {
            mEmulator.setTopRow(topRow);
        }

        final long knownVersion = (mLastSnapshotEmulator == mEmulator
            && mLastSnapshotTotalInts >= 16
            && mSnapInts.length >= mLastSnapshotTotalInts)
            ? mLastSnapshotVersion
            : 0L;
        final int snapRc = mEmulator.fillSnapshotIfChanged(knownVersion, mSnapshotVersionOut);
        final int totalInts;
        final int[] ints;
        final int parsedCombining;
        final boolean snapshotUpdated;

        if (snapRc == TerminalEmulator.SNAPSHOT_UNCHANGED) {
            totalInts = mLastSnapshotTotalInts;
            ints = mSnapInts;
            parsedCombining = mLastParsedCombining;
            snapshotUpdated = false;
        } else {
            ByteBuffer snap = (snapRc > 0) ? mEmulator.getSnapshotBuffer() : null;
            if (snap == null) {
                mCursorCacheValid = false;
                mHasCachedCursor = false;
                mCachedCursorEmulator = null;
                mLastSnapshotEmulator = null;
                mLastSnapshotVersion = 0L;
                mCachedRowMetaValid = false;
                return;
            }
            totalInts = snap.remaining() >>> 2;
            ints = ensureSnapshotInts(snap);
            if (ints == null) {
                mCursorCacheValid = false;
                mHasCachedCursor = false;
                mCachedCursorEmulator = null;
                mLastSnapshotEmulator = null;
                mLastSnapshotVersion = 0L;
                mCachedRowMetaValid = false;
                return;
            }
            final int colsHdr = ints[2];
            final int rowsHdr = ints[3];
            final int combStartHdr = 16 + colsHdr * rowsHdr * 4;
            parsedCombining = (colsHdr > 0 && rowsHdr > 0 && combStartHdr <= totalInts)
                ? parseCombiningTable(ints, combStartHdr, ints[13], totalInts)
                : 0;
            if (colsHdr > 0 && rowsHdr > 0 && (ints[15] & TerminalEmulator.EXTRA_FLAG_HAS_UNDERLINE_COLORS) != 0) {
                int uStart = (ints[13] > 0) ? mCombiningTableEndInt : combStartHdr;
                mLastParsedUnderlineColors = parseUnderlineColorTable(ints, uStart, totalInts);
            } else {
                mLastParsedUnderlineColors = 0;
            }
            mLastSnapshotEmulator = mEmulator;
            mLastSnapshotVersion = mSnapshotVersionOut[0];
            mLastSnapshotTotalInts = totalInts;
            mLastParsedCombining = parsedCombining;
            snapshotUpdated = true;
        }

        final int columns = ints[2];
        final int rows = ints[3];
        if (columns <= 0 || rows <= 0) {
            return;
        }
        final int snapTopRow = ints[4];
        final int activeTranscriptRows = ints[5];
        final int cursorCol = ints[6];
        final int cursorRow = ints[7];
        final int cursorShape = ints[8];
        final int modeFlags = ints[9];
        final int defaultFg = ints[10];
        final int defaultBg = ints[11];
        int cursorColor = ints[12];

        mEmulator.syncCursorFromSnapshot(columns, rows, cursorCol, cursorRow, cursorShape, activeTranscriptRows, snapTopRow);

        final boolean reverseVideo = (modeFlags & TerminalEmulator.MODE_FLAG_REVERSE_VIDEO) != 0;
        final boolean hasGraphics = (ints[15] & TerminalEmulator.EXTRA_FLAG_HAS_GRAPHICS) != 0;
        final boolean cursorVisible = drawCursor
            && ((modeFlags & TerminalEmulator.MODE_FLAG_CURSOR_VISIBLE) != 0)
            && mEmulator.shouldCursorBeVisible();
        cursorColor = resolveCursorColor(cursorColor, defaultFg, defaultBg, reverseVideo);
        final int canvasClearColor = reverseVideo ? defaultFg : defaultBg;
        mActivePalette = mEmulator.mColors.mCurrentColors;
        final int linkKey = (mActivePalette != null && mActivePalette.length >= 15)
            ? (mActivePalette[4] ^ (mActivePalette[12] * 31) ^ (mActivePalette[14] * 131))
            : 0;

        if (mBackgroundAlpha >= 255) {
            canvas.drawColor(canvasClearColor, PorterDuff.Mode.SRC);
        } else if (mBackgroundAlpha > 0) {
            canvas.drawColor(resolveCanvasClearColorWithAlpha(canvasClearColor, mBackgroundAlpha), PorterDuff.Mode.SRC_OVER);
        }

        final int cellsStartInt = 16;
        if (cellsStartInt + columns * rows * 4 > totalInts) {
            return;
        }

        int placementInts = 0;
        if (hasGraphics) {
            placementInts = mGraphicsRenderer.fetchVisiblePlacements(mEmulator, mLastSnapshotVersion);
            if (placementInts > 0) {
                mGraphicsRenderer.prepareGraphicsFrame(
                    mEmulator, placementInts, mGraphicsRenderer.getLastPlacementSnapVersion());
                canvas.save();
                canvas.clipRect(0f, 0f, columns * mFontWidth, rows * mFontLineSpacing);
                mGraphicsRenderer.drawGraphicsPlacements(
                    mEmulator, canvas, placementInts, rows, true, mFontWidth, mFontLineSpacing);
                canvas.restore();
            }
        }
        if (placementInts == 0) {
            mGraphicsRenderer.clearVisibleGraphicsStateIfNeeded(mEmulator);
        }

        final int normSelY1 = Math.min(selectionY1, selectionY2);
        final int normSelY2 = Math.max(selectionY1, selectionY2);
        final int blockSelX1 = Math.min(selectionX1, selectionX2);
        final int blockSelX2 = Math.max(selectionX1, selectionX2);

        float heightOffset = 0;
        mHasVisibleSlowBlinkCells = false;
        mHasVisibleRapidBlinkCells = false;
        final boolean hasClip = canvas.getClipBounds(mClipBounds);
        final int visualAttrMask = TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERCURL
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DOUBLE
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DOTTED
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DASHED
            | TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH
            | TextStyle.CHARACTER_ATTRIBUTE_INVERSE
            | TextStyle.CHARACTER_ATTRIBUTE_BLINK
            | TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID
            | TextStyle.CHARACTER_ATTRIBUTE_HYPERLINK
            | TerminalEmulator.CELL_FLAG_HAS_UNDERLINE_COLOR
            | (1 << 18);

        final int rowHeightPx = Math.max(1, mFontLineSpacing);
        final int rowWidthPx = Math.max(1, (int) Math.ceil(columns * mFontWidth + mFontWidth * 2f));
        final RowCache rowCache;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canvas.isHardwareAccelerated()) {
            if (mApi29RowCache == null) {
                mApi29RowCache = Api29RowCache.create();
            }
            if (!mHasRowCacheConfig
                    || columns != mRowCacheColumns
                    || defaultFg != mRowCacheDefaultFg
                    || defaultBg != mRowCacheDefaultBg
                    || reverseVideo != mRowCacheReverseVideo
                    || linkKey != mRowCacheLinkKey) {
                mHasRowCacheConfig = true;
                mRowCacheColumns = columns;
                mRowCacheDefaultFg = defaultFg;
                mRowCacheDefaultBg = defaultBg;
                mRowCacheReverseVideo = reverseVideo;
                mRowCacheLinkKey = linkKey;
                mRowCacheEpoch++;
                if (mRowCacheEpoch == 0) {
                    mRowCacheEpoch = 1;
                    mApi29RowCache.invalidateAll();
                }
            }
            rowCache = mApi29RowCache;
        } else {
            rowCache = null;
        }

        if (rowCache != null) {
            rowCache.beginFrame();
        }

        if (snapshotUpdated
                || !mCachedRowMetaValid
                || mCachedRowMetaRows != rows
                || mCachedRowMetaCols != columns
                || mCachedRowMetaClearColor != canvasClearColor
                || mCachedRowMetaReverseVideo != reverseVideo) {
            if (mCachedRowInspect.length < rows) {
                mCachedRowInspect = new int[rows];
                mCachedRowBaseHash = new long[rows];
            }
            Arrays.fill(mCachedRowInspect, 0, rows, -1);
            Arrays.fill(mCachedRowBaseHash, 0, rows, 0L);
            mCachedRowMetaRows = rows;
            mCachedRowMetaCols = columns;
            mCachedRowMetaClearColor = canvasClearColor;
            mCachedRowMetaReverseVideo = reverseVideo;
            mCachedRowMetaValid = true;
        }

        int combCursor = 0;
        int ucolorCursor = 0;
        for (int r = 0; r < rows; r++) {
            final int row = snapTopRow + r;
            final float cellTop = heightOffset;
            final float cellBottom = cellTop + mFontLineSpacing;
            heightOffset += mFontLineSpacing;

            final int rowCellBase = r * columns;
            final int rowIntBase = cellsStartInt + rowCellBase * 4;
            final int combStart = combCursor;
            final int rowCellEnd = rowCellBase + columns;
            while (combCursor < parsedCombining && mCombiningCellIdx[combCursor] < rowCellEnd) {
                combCursor++;
            }
            final int combEnd = combCursor;
            final int ucolorStart = ucolorCursor;
            while (ucolorCursor < mLastParsedUnderlineColors && mUnderlineColorCellIdx[ucolorCursor] < rowCellEnd) {
                ucolorCursor++;
            }
            final int ucolorEnd = ucolorCursor;

            if (hasClip && (cellTop >= mClipBounds.bottom || cellBottom <= mClipBounds.top)) {
                continue;
            }

            int rowInspect = mCachedRowInspect[r];
            long precomputedBaseHash = 0L;
            if (rowInspect < 0) {
                if (rowCache != null) {
                    precomputedBaseHash = inspectAndHashRow(ints, rowIntBase, columns, canvasClearColor, reverseVideo, visualAttrMask,
                        mCombiningCellIdx, mCombiningOffset, mCombiningLen, mCombiningCodePoints,
                        combStart, combEnd, mUnderlineColorCellIdx, mUnderlineColorArgb,
                        ucolorStart, ucolorEnd, rowCellBase, mRowInspectOut);
                    rowInspect = mRowInspectOut[0];
                    mCachedRowInspect[r] = rowInspect;
                    mCachedRowBaseHash[r] = precomputedBaseHash;
                } else {
                    rowInspect = inspectRowFast(ints, rowIntBase, columns, canvasClearColor, reverseVideo, visualAttrMask);
                    mCachedRowInspect[r] = rowInspect;
                }
            }
            if ((rowInspect & ROW_BLINK_SLOW) != 0) mHasVisibleSlowBlinkCells = true;
            if ((rowInspect & ROW_BLINK_RAPID) != 0) mHasVisibleRapidBlinkCells = true;

            final int cursorX = (row == cursorRow && cursorVisible) ? cursorCol : -1;
            long packedSel = packRowSelection(row, columns, selectionY1, selectionY2,
                normSelY1, normSelY2, blockSelX1, blockSelX2, selectionX1, selectionX2, blockSelection);
            int selx1 = (int) (packedSel >> 32);
            int selx2 = (int) packedSel;

            if ((rowInspect & ROW_HAS_CONTENT) == 0 && cursorX < 0 && selx2 < 0) {
                continue;
            }

            if (rowCache != null) {
                final int activeBlinkMask =
                    (((rowInspect & ROW_BLINK_SLOW) != 0 && !mSlowTextBlinkVisible) ? ROW_BLINK_SLOW : 0)
                    | (((rowInspect & ROW_BLINK_RAPID) != 0 && !mRapidTextBlinkVisible) ? ROW_BLINK_RAPID : 0);
                final boolean canReuseBaseHash = (selx1 < 0 && selx2 < 0 && activeBlinkMask == 0);
                long rowHash = canReuseBaseHash
                    ? (precomputedBaseHash != 0L ? precomputedBaseHash : mCachedRowBaseHash[r])
                    : 0L;
                if (rowHash == 0L) {
                    rowHash = computeRowHash(ints, rowIntBase, columns, selx1, selx2,
                        mCombiningCellIdx, mCombiningOffset, mCombiningLen, mCombiningCodePoints,
                        combStart, combEnd, mUnderlineColorCellIdx, mUnderlineColorArgb,
                        ucolorStart, ucolorEnd, rowCellBase, activeBlinkMask);
                    if (canReuseBaseHash) {
                        mCachedRowBaseHash[r] = rowHash;
                    }
                }
                final long rowKey = mixRowCacheKey(rowHash, cursorX, cursorColor, cursorShape);
                if (!rowCache.drawIfCached(canvas, rowKey, mRowCacheEpoch, cellTop)) {
                    Canvas rc = rowCache.beginRecord(rowKey, mRowCacheEpoch, rowWidthPx, rowHeightPx);
                    if (rc != null) {
                        boolean recorded = false;
                        try {
                            renderRowFromSnapshot(rc, ints, r, columns, cellsStartInt, combStart, combEnd,
                                ucolorStart, ucolorEnd,
                                defaultFg, defaultBg, canvasClearColor, reverseVideo,
                                cursorX, cursorCol, cursorColor, cursorShape, selx1, selx2, rowHeightPx, visualAttrMask);
                            recorded = true;
                        } finally {
                            rowCache.endRecord(recorded ? canvas : null, cellTop);
                        }
                    } else {
                        renderRowFromSnapshot(canvas, ints, r, columns, cellsStartInt, combStart, combEnd,
                            ucolorStart, ucolorEnd,
                            defaultFg, defaultBg, canvasClearColor, reverseVideo,
                            cursorX, cursorCol, cursorColor, cursorShape, selx1, selx2, cellBottom, visualAttrMask);
                    }
                }
            } else {
                renderRowFromSnapshot(canvas, ints, r, columns, cellsStartInt, combStart, combEnd,
                    ucolorStart, ucolorEnd,
                    defaultFg, defaultBg, canvasClearColor, reverseVideo,
                    cursorX, cursorCol, cursorColor, cursorShape, selx1, selx2, cellBottom, visualAttrMask);
            }
        }

        if (placementInts > 0) {
            canvas.save();
            canvas.clipRect(0f, 0f, columns * mFontWidth, rows * mFontLineSpacing);
            mGraphicsRenderer.drawGraphicsPlacements(
                mEmulator, canvas, placementInts, rows, false, mFontWidth, mFontLineSpacing);
            canvas.restore();
        }

        drawSearchMatchHighlights(canvas, snapTopRow, rows, columns);

        if (snapshotUpdated || !mCursorCacheValid || mCachedCursorEmulator != mEmulator
                || (mCachedCursorTopRow != snapTopRow && mCachedCursorRequestedTopRow != topRow)) {
            cacheCursorCellFromInts(mEmulator, ints, totalInts, columns, rows, snapTopRow, topRow,
                cursorCol, cursorRow, cursorShape, modeFlags, defaultFg, defaultBg, cursorColor, parsedCombining);
        }
    }

    public void setSearchMatches(@Nullable int[] packedTriples, int activeIndex) {
        mSearchMatches = packedTriples;
        mActiveSearchMatchIndex = activeIndex;
    }

    private void drawSearchMatchHighlights(Canvas canvas, int snapTopRow, int rows, int columns) {
        int[] matches = mSearchMatches;
        if (matches == null || matches.length < 3) return;
        int matchCount = matches.length / 3;
        int visibleEndRow = snapTopRow + rows;
        for (int i = 0; i < matchCount; i++) {
            int base = i * 3;
            int absRow = matches[base];
            if (absRow < snapTopRow || absRow >= visibleEndRow) continue;
            int startCol = Math.max(0, Math.min(columns - 1, matches[base + 1]));
            int endCol = Math.max(startCol, Math.min(columns - 1, matches[base + 2]));
            int relRow = absRow - snapTopRow;
            float left = startCol * mFontWidth;
            float right = (endCol + 1) * mFontWidth;
            float top = relRow * mFontLineSpacing;
            float bottom = top + mFontLineSpacing;
            boolean active = (i == mActiveSearchMatchIndex);
            mBoxFillPaint.setColor(active ? 0x99FF6D00 : 0x55FFB300);
            canvas.drawRect(left, top, right, bottom, mBoxFillPaint);
            if (active) {
                canvas.drawRect(left, top, right, bottom, mSearchStrokePaint);
            }
        }
    }

    private interface RowCache {
        void beginFrame();
        boolean drawIfCached(Canvas canvas, long key, int epoch, float cellTop);
        Canvas beginRecord(long key, int epoch, int widthPx, int heightPx);
        void endRecord(Canvas drawTarget, float cellTop);
        void invalidateAll();
        void discardDisplayLists();
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static final class Api29RowCache implements RowCache {
        private static final int CACHE_SETS = 64;
        private static final int CACHE_WAYS = 4;
        private static final int CACHE_WAYS_SHIFT = 2;
        private static final int CACHE_SLOTS = CACHE_SETS * CACHE_WAYS;
        private static final int CACHE_MASK = CACHE_SETS - 1;
        private final RenderNode[] mNodes = new RenderNode[CACHE_SLOTS];
        private final long[] mKeys = new long[CACHE_SLOTS];
        private final int[] mEpochs = new int[CACHE_SLOTS];
        private final int[] mLastUsedFrame = new int[CACHE_SLOTS];
        private final int[] mAccessStamp = new int[CACHE_SLOTS];
        private int mCurrentFrame = 1;
        private int mAccessClock = 0;
        private RenderNode mRecordingNode;
        private int mRecordingSlot = -1;
        private long mRecordingKey;
        private int mRecordingEpoch;

        static RowCache create() {
            return new Api29RowCache();
        }

        private Api29RowCache() {
        }

        @Override
        public void beginFrame() {
            mCurrentFrame++;
            if (mCurrentFrame == 0) {
                mCurrentFrame = 1;
                Arrays.fill(mLastUsedFrame, 0);
            }
        }

        private int nextAccessStamp() {
            if (mAccessClock == Integer.MAX_VALUE) {
                Arrays.fill(mAccessStamp, 0);
                mAccessClock = 1;
            } else {
                mAccessClock++;
            }
            return mAccessClock;
        }

        @Override
        public void invalidateAll() {
            for (int i = 0; i < CACHE_SLOTS; i++) {
                RenderNode n = mNodes[i];
                if (n != null) {
                    n.discardDisplayList();
                    mNodes[i] = null;
                }
            }
            Arrays.fill(mEpochs, 0);
            Arrays.fill(mKeys, 0L);
            Arrays.fill(mLastUsedFrame, 0);
            Arrays.fill(mAccessStamp, 0);
            mAccessClock = 0;
        }

        @Override
        public void discardDisplayLists() {
            for (int i = 0; i < CACHE_SLOTS; i++) {
                RenderNode n = mNodes[i];
                if (n != null) {
                    n.discardDisplayList();
                }
            }
            Arrays.fill(mEpochs, 0);
            Arrays.fill(mKeys, 0L);
            Arrays.fill(mLastUsedFrame, 0);
            Arrays.fill(mAccessStamp, 0);
            mAccessClock = 0;
        }

        @Override
        public boolean drawIfCached(Canvas canvas, long key, int epoch, float cellTop) {
            RenderNode node = getIfValid(key, epoch);
            if (node == null) {
                return false;
            }
            drawAt(canvas, node, cellTop);
            return true;
        }

        @Override
        public Canvas beginRecord(long key, int epoch, int widthPx, int heightPx) {
            int slot = acquireSlotIndex(key, epoch);
            if (slot < 0) {
                return null;
            }
            RenderNode node = mNodes[slot];
            if (node == null) {
                node = new RenderNode("TermRow");
                node.setClipToBounds(false);
                mNodes[slot] = node;
            }
            mEpochs[slot] = 0;
            mKeys[slot] = 0L;
            mLastUsedFrame[slot] = mCurrentFrame;
            node.setPosition(0, 0, widthPx, heightPx);
            RecordingCanvas rc = node.beginRecording(widthPx, heightPx);
            mRecordingNode = node;
            mRecordingSlot = slot;
            mRecordingKey = key;
            mRecordingEpoch = epoch;
            return rc;
        }

        @Override
        public void endRecord(Canvas drawTarget, float cellTop) {
            RenderNode node = mRecordingNode;
            int slot = mRecordingSlot;
            mRecordingNode = null;
            mRecordingSlot = -1;
            if (node != null) {
                node.endRecording();
                if (drawTarget != null) {
                    if (slot >= 0) {
                        mKeys[slot] = mRecordingKey;
                        mEpochs[slot] = mRecordingEpoch;
                        mLastUsedFrame[slot] = mCurrentFrame;
                        mAccessStamp[slot] = nextAccessStamp();
                    }
                    drawAt(drawTarget, node, cellTop);
                } else {
                    node.discardDisplayList();
                    if (slot >= 0) {
                        mKeys[slot] = 0L;
                        mEpochs[slot] = 0;
                        mLastUsedFrame[slot] = 0;
                        mAccessStamp[slot] = 0;
                    }
                }
            }
        }

        private RenderNode getIfValid(long key, int epoch) {
            int set = (int) ((key ^ (key >>> 32)) & CACHE_MASK);
            int base = set << CACHE_WAYS_SHIFT;
            for (int w = 0; w < CACHE_WAYS; w++) {
                int slot = base + w;
                if (mEpochs[slot] == epoch && mKeys[slot] == key) {
                    RenderNode n = mNodes[slot];
                    if (n != null && n.hasDisplayList()) {
                        mLastUsedFrame[slot] = mCurrentFrame;
                        mAccessStamp[slot] = nextAccessStamp();
                        return n;
                    }
                }
            }
            return null;
        }

        private int acquireSlotIndex(long key, int epoch) {
            int set = (int) ((key ^ (key >>> 32)) & CACHE_MASK);
            int base = set << CACHE_WAYS_SHIFT;
            int victim = -1;
            int minStamp = Integer.MAX_VALUE;
            for (int w = 0; w < CACHE_WAYS; w++) {
                int slot = base + w;
                if (mLastUsedFrame[slot] == mCurrentFrame) {
                    continue;
                }
                if (mEpochs[slot] != epoch) {
                    return slot;
                }
                if (victim < 0 || mAccessStamp[slot] < minStamp) {
                    victim = slot;
                    minStamp = mAccessStamp[slot];
                }
            }
            return victim;
        }

        private static void drawAt(Canvas canvas, RenderNode node, float cellTop) {
            if (cellTop != 0f) {
                canvas.translate(0f, cellTop);
                try {
                    canvas.drawRenderNode(node);
                } finally {
                    canvas.translate(0f, -cellTop);
                }
            } else {
                canvas.drawRenderNode(node);
            }
        }
    }

    private void ensureRunScratchCapacity(int minRuns) {
        if (mRunStartCol.length < minRuns) {
            int newCap = Math.max(minRuns, mRunStartCol.length * 2);
            mRunStartCol = new int[newCap];
            mRunCols = new int[newCap];
            mRunStartChar = new int[newCap];
            mRunChars = new int[newCap];
            mRunFlags = new int[newCap];
            mRunResolvedFg = new int[newCap];
            mRunResolvedBg = new int[newCap];
            mRunMes = new float[newCap];
            mRunMeta = new int[newCap];
            mRunUnderlineColor = new int[newCap];
        }
    }

    private static int resolveCellBg(int flags, int fg, int bg, boolean insideSelection, boolean reverseVideo) {
        boolean reverseVideoHere = (reverseVideo ^ insideSelection)
            ^ ((flags & TextStyle.CHARACTER_ATTRIBUTE_INVERSE) != 0);
        return reverseVideoHere ? fg : bg;
    }

    private boolean renderRowFromSnapshot(Canvas canvas, int[] ints, int r, int columns, int cellsStartInt,
                                          int combStart, int combEnd, int ucolorStart, int ucolorEnd,
                                          int defaultFg, int defaultBg, int canvasClearColor,
                                          boolean reverseVideo, int cursorX, int cursorCol, int cursorColor,
                                          int cursorShape, int selx1, int selx2, float cellBottom, int visualAttrMask) {
        ensureRowScratchCapacity(columns, columns * 4);
        ensureRunScratchCapacity(columns);
        int charCursor = 0;
        int lastNonBlankCol = -1;
        int rowCombCursor = combStart;
        int rowUcolorCursor = ucolorStart;
        final int rowCellBase = r * columns;
        final int rowIntBase = cellsStartInt + rowCellBase * 4;

        for (int c = 0; c < columns; c++) {
            int cellOff = rowIntBase + c * 4;
            int cp = ints[cellOff];
            int flags = ints[cellOff + 1];
            int fg = ints[cellOff + 2];
            int bg = ints[cellOff + 3];

            mColFlags[c] = flags;
            mColFg[c] = fg;
            mColBg[c] = bg;
            mColIsUrl[c] = (flags & TextStyle.CHARACTER_ATTRIBUTE_HYPERLINK) != 0;
            int ucolor = 0;
            if ((flags & TerminalEmulator.CELL_FLAG_HAS_UNDERLINE_COLOR) != 0 && rowUcolorCursor < ucolorEnd) {
                int targetCellIdx = rowCellBase + c;
                while (rowUcolorCursor < ucolorEnd && mUnderlineColorCellIdx[rowUcolorCursor] < targetCellIdx) {
                    rowUcolorCursor++;
                }
                if (rowUcolorCursor < ucolorEnd && mUnderlineColorCellIdx[rowUcolorCursor] == targetCellIdx) {
                    ucolor = mUnderlineColorArgb[rowUcolorCursor++];
                }
            }
            mColUnderlineColor[c] = ucolor;

            int effectiveBg = reverseVideo ? fg : bg;
            if ((cp != ' ' && cp != 0)
                    || effectiveBg != canvasClearColor
                    || (flags & (visualAttrMask | (1 << 16) | (1 << 17))) != 0) {
                lastNonBlankCol = c;
            }

            boolean isSpacer = (flags & (1 << 17)) != 0 && c > 0 && mColWidth[c - 1] == 2;
            if (isSpacer) {
                mColWidth[c] = 0;
                mColCharOffset[c] = charCursor;
                mColCharCount[c] = 0;
                continue;
            }

            boolean isOrphanSpacer = (flags & (1 << 17)) != 0;
            boolean isWide = !isOrphanSpacer && (flags & (1 << 16)) != 0;
            mColWidth[c] = isWide ? 2 : 1;
            mColCharOffset[c] = charCursor;

            int needed = charCursor + 8;
            if (mRowChars.length < needed) {
                ensureRowScratchCapacity(columns, Math.max(needed, mRowChars.length * 2));
            }
            int emitCp = (isOrphanSpacer || cp <= 0) ? ' ' : cp;
            int baseCount = Character.toChars(emitCp, mRowChars, charCursor);
            for (int k = 0; k < baseCount; k++) {
                mCharToCol[charCursor + k] = c;
            }
            charCursor += baseCount;

            if (rowCombCursor < combEnd && (flags & (1 << 18)) != 0) {
                int targetCellIdx = rowCellBase + c;
                while (rowCombCursor < combEnd && mCombiningCellIdx[rowCombCursor] < targetCellIdx) {
                    rowCombCursor++;
                }
                if (rowCombCursor < combEnd && mCombiningCellIdx[rowCombCursor] == targetCellIdx) {
                    int cpOff = mCombiningOffset[rowCombCursor];
                    int cpLen = mCombiningLen[rowCombCursor];
                    if (mRowChars.length < charCursor + cpLen * 2) {
                        ensureRowScratchCapacity(columns, charCursor + cpLen * 2 + 16);
                    }
                    for (int k = 0; k < cpLen; k++) {
                        int extraCp = mCombiningCodePoints[cpOff + k];
                        int added = Character.toChars(extraCp, mRowChars, charCursor);
                        for (int x = 0; x < added; x++) {
                            mCharToCol[charCursor + x] = c;
                        }
                        charCursor += added;
                    }
                    rowCombCursor++;
                }
            }
            mColCharCount[c] = charCursor - mColCharOffset[c];
        }

        final int urlScanLen = (lastNonBlankCol >= 0)
            ? (mColCharOffset[lastNonBlankCol] + mColCharCount[lastNonBlankCol])
            : 0;
        if (urlScanLen >= 4 && hasUrlHint(mRowChars, urlScanLen)) {
            markUrlMatchesWithCache(columns, urlScanLen);
        }

        final int effectiveEndCol = Math.min(columns,
            Math.max(lastNonBlankCol + 1,
                Math.max(cursorX >= 0 ? cursorX + 2 : 0, selx2 >= 0 ? selx2 + 1 : 0)));
        if (effectiveEndCol <= 0) {
            return false;
        }

        int runCount = 0;
        int lastRunFlags = 0;
        int lastRunFg = 0;
        int lastRunBg = 0;
        int lastRunUnderlineColor = 0;
        boolean lastRunInsideSelection = false;
        boolean lastRunIsUrl = false;
        boolean lastRunFontWidthMismatch = false;
        boolean lastRunIsGeometric = false;
        boolean lastRunIsIcon = false;
        boolean lastRunIsNonSpace = false;
        int lastRunStartColumn = 0;
        int lastRunStartCharIndex = 0;
        float measuredWidthForRun = 0.f;
        int cursorWidthCols = 1;
        int effectiveCursorX = cursorX;
        if (effectiveCursorX > 0 && effectiveCursorX < columns && mColWidth[effectiveCursorX] == 0) {
            effectiveCursorX--;
        }

        int column = 0;
        for (; column < effectiveEndCol; ) {
            int wCols = mColWidth[column];
            if (wCols == 0) {
                // Orphan spacer at start or misaligned wide char fallback
                int cnt = mColCharCount[column];
                if (cnt == 0) {
                    if (mRowChars.length <= charCursor) {
                        ensureRowScratchCapacity(columns, charCursor + 8);
                    }
                    mRowChars[charCursor] = ' ';
                    mCharToCol[charCursor] = column;
                    mColCharOffset[column] = charCursor;
                    mColCharCount[column] = 1;
                    charCursor++;
                }
                wCols = 1;
            }

            int cellStartChar = mColCharOffset[column];
            int cellCharCnt = mColCharCount[column];
            int flags = mColFlags[column];
            int fg = mColFg[column];
            int bg = mColBg[column];
            int ucolor = mColUnderlineColor[column];
            boolean isUrl = mColIsUrl[column];

            if (column == effectiveCursorX) {
                cursorWidthCols = wCols;
            }

            boolean insideSelection = (selx1 >= 0)
                && ((column >= selx1 && column <= selx2)
                || (wCols == 2 && (column + 1) >= selx1 && (column + 1) <= selx2));

            char ch0 = mRowChars[cellStartChar];
            boolean isSpaceCell = (cellCharCnt == 1 && ch0 == ' ');
            boolean isFastAscii = (cellCharCnt == 1 && ch0 >= 32 && ch0 <= 126);
            int cp = isFastAscii ? ch0 : Character.codePointAt(mRowChars, cellStartChar, cellStartChar + cellCharCnt);
            boolean isGeom = !isFastAscii && cellCharCnt == Character.charCount(cp) && isGeometricChar(cp);
            boolean isIcon = !isFastAscii && !isGeom && isIconOrSymbol(cp);

            final float measuredCodePointWidth;
            final boolean fontWidthMismatch;
            if (isGeom) {
                measuredCodePointWidth = mFontWidth * wCols;
                fontWidthMismatch = false;
            } else if (isFastAscii && wCols == 1) {
                measuredCodePointWidth = asciiMeasures[ch0];
                fontWidthMismatch = mAsciiWidthMismatch[ch0];
            } else {
                measuredCodePointWidth = measureCodePoint(mRowChars, cellStartChar, cellCharCnt, cp);
                fontWidthMismatch = Math.abs(measuredCodePointWidth * mInvFontWidth - wCols) > 0.01f;
            }

            // Only style bits affecting rendering + fg/bg colors + geometric/icon runs split runs
            int renderFlags = flags & (0x79ff | TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID);
            boolean propSplit = mIsProportionalFont && (!isSpaceCell || lastRunIsNonSpace);
            if (column == lastRunStartColumn) {
                lastRunFlags = renderFlags;
                lastRunFg = fg;
                lastRunBg = bg;
                lastRunUnderlineColor = ucolor;
                lastRunInsideSelection = insideSelection;
                lastRunIsUrl = isUrl;
                lastRunFontWidthMismatch = fontWidthMismatch;
                lastRunIsGeometric = isGeom;
                lastRunIsIcon = isIcon;
                lastRunIsNonSpace = !isSpaceCell;
            } else if (propSplit
                    || renderFlags != lastRunFlags
                    || fg != lastRunFg
                    || bg != lastRunBg
                    || ucolor != lastRunUnderlineColor
                    || isUrl != lastRunIsUrl
                    || insideSelection != lastRunInsideSelection
                    || isGeom != lastRunIsGeometric
                    || isIcon
                    || lastRunIsIcon
                    || fontWidthMismatch
                    || lastRunFontWidthMismatch) {
                int runCols = column - lastRunStartColumn;
                int runChars = Math.max(0, cellStartChar - lastRunStartCharIndex);
                boolean reverseHere = (reverseVideo ^ lastRunInsideSelection)
                    ^ ((lastRunFlags & TextStyle.CHARACTER_ATTRIBUTE_INVERSE) != 0);
                int resolvedFg = reverseHere ? lastRunBg : lastRunFg;
                int resolvedBg = reverseHere ? lastRunFg : lastRunBg;
                boolean nextBlank = isNextCellBlankForIcon(columns, lastRunStartColumn, runCols, resolvedBg,
                    reverseVideo, effectiveCursorX, selx1, selx2);

                mRunStartCol[runCount] = lastRunStartColumn;
                mRunCols[runCount] = runCols;
                mRunStartChar[runCount] = lastRunStartCharIndex;
                mRunChars[runCount] = runChars;
                mRunFlags[runCount] = lastRunFlags;
                mRunResolvedFg[runCount] = resolvedFg;
                mRunResolvedBg[runCount] = resolvedBg;
                mRunMes[runCount] = measuredWidthForRun;
                mRunMeta[runCount] = (nextBlank ? RUN_META_NEXT_BLANK : 0) | (lastRunIsUrl ? RUN_META_IS_URL : 0);
                mRunUnderlineColor[runCount] = lastRunUnderlineColor;
                runCount++;

                measuredWidthForRun = 0.f;
                lastRunFlags = renderFlags;
                lastRunFg = fg;
                lastRunBg = bg;
                lastRunUnderlineColor = ucolor;
                lastRunIsUrl = isUrl;
                lastRunInsideSelection = insideSelection;
                lastRunStartColumn = column;
                lastRunStartCharIndex = cellStartChar;
                lastRunFontWidthMismatch = fontWidthMismatch;
                lastRunIsGeometric = isGeom;
                lastRunIsIcon = isIcon;
                lastRunIsNonSpace = !isSpaceCell;
            }

            measuredWidthForRun += measuredCodePointWidth;
            column += wCols;
        }

        if (column > lastRunStartColumn) {
            int runCols = column - lastRunStartColumn;
            int nextCharEnd = (column < columns)
                ? mColCharOffset[column]
                : charCursor;
            int runChars = Math.max(0, nextCharEnd - lastRunStartCharIndex);
            boolean reverseHere = (reverseVideo ^ lastRunInsideSelection)
                ^ ((lastRunFlags & TextStyle.CHARACTER_ATTRIBUTE_INVERSE) != 0);
            int resolvedFg = reverseHere ? lastRunBg : lastRunFg;
            int resolvedBg = reverseHere ? lastRunFg : lastRunBg;
            boolean nextBlank = isNextCellBlankForIcon(columns, lastRunStartColumn, runCols, resolvedBg,
                reverseVideo, effectiveCursorX, selx1, selx2);

            mRunStartCol[runCount] = lastRunStartColumn;
            mRunCols[runCount] = runCols;
            mRunStartChar[runCount] = lastRunStartCharIndex;
            mRunChars[runCount] = runChars;
            mRunFlags[runCount] = lastRunFlags;
            mRunResolvedFg[runCount] = resolvedFg;
            mRunResolvedBg[runCount] = resolvedBg;
            mRunMes[runCount] = measuredWidthForRun;
            mRunMeta[runCount] = (nextBlank ? RUN_META_NEXT_BLANK : 0) | (lastRunIsUrl ? RUN_META_IS_URL : 0);
            mRunUnderlineColor[runCount] = lastRunUnderlineColor;
            runCount++;
        }

        // Pass 1: Coalesced background rects so adjacent backgrounds never clip overflowing icons.
        float cellTop = cellBottom - mFontLineSpacing;
        int ri = 0;
        while (ri < runCount) {
            int bg = mRunResolvedBg[ri];
            if (bg == canvasClearColor) {
                ri++;
                continue;
            }
            int spanStartCol = mRunStartCol[ri];
            int spanEndCol = spanStartCol + mRunCols[ri];
            int nextRi = ri + 1;
            while (nextRi < runCount
                    && mRunResolvedBg[nextRi] == bg
                    && mRunStartCol[nextRi] == spanEndCol) {
                spanEndCol += mRunCols[nextRi];
                nextRi++;
            }
            mBoxFillPaint.setColor(bg);
            canvas.drawRect(Math.round(spanStartCol * mFontWidth), cellTop,
                Math.round(spanEndCol * mFontWidth), cellBottom, mBoxFillPaint);
            ri = nextRi;
        }

        // Pass 2: Foregrounds, geometric shapes, cursors, and underlines.
        for (int i = 0; i < runCount; i++) {
            int meta = mRunMeta[i];
            drawTextRunForegroundSnapshot(canvas, defaultFg, defaultBg, cellBottom,
                mRunStartCol[i], mRunCols[i], mRunStartChar[i], mRunChars[i], mRunMes[i],
                effectiveCursorX, cursorWidthCols, cursorColor, cursorShape,
                mRunFlags[i], mRunResolvedFg[i], mRunResolvedBg[i], mRunUnderlineColor[i],
                (meta & RUN_META_IS_URL) != 0, (meta & RUN_META_NEXT_BLANK) != 0);
        }
        return true;
    }

    private void markUrlMatchesWithCache(int columns, int urlScanLen) {
        long hash = 0xcbf29ce484222325L;
        final char[] chars = mRowChars;
        for (int i = 0; i < urlScanLen; i++) {
            hash ^= chars[i];
            hash *= 0x100000001b3L;
        }
        if (hash == 0L) hash = 1L;
        int slot = (int) (hash ^ (hash >>> 32)) & (URL_CACHE_SIZE - 1);
        int[] ranges;
        if (mUrlCacheHash[slot] == hash && mUrlCacheLen[slot] == urlScanLen) {
            ranges = mUrlCacheRanges[slot];
        } else {
            if (mUrlMatcher == null) {
                mUrlMatcher = TerminalUrlUtils.getUrlMatchRegex().matcher("");
            }
            mUrlMatcher.reset(mUrlScanSeq.set(chars, urlScanLen));
            ranges = mUrlCacheRanges[slot];
            if (ranges == null) {
                ranges = new int[16];
            }
            int count = 0;
            while (mUrlMatcher.find()) {
                int s = mUrlMatcher.start();
                int e = TerminalUrlUtils.trimTrailingUrlEnd(mUrlScanSeq, s, mUrlMatcher.end());
                if (e <= s) continue;
                if (count + 3 > ranges.length) {
                    ranges = Arrays.copyOf(ranges, ranges.length * 2);
                }
                ranges[count++] = s;
                ranges[count++] = e;
            }
            ranges[count] = -1;
            mUrlCacheHash[slot] = hash;
            mUrlCacheLen[slot] = urlScanLen;
            mUrlCacheRanges[slot] = ranges;
        }
        if (ranges == null) return;
        for (int ri = 0; ri < ranges.length && ranges[ri] != -1; ri += 2) {
            int sIdx = ranges[ri];
            int eIdx = ranges[ri + 1];
            for (int ci = sIdx; ci < eIdx && ci < urlScanLen; ci++) {
                int urlCol = mCharToCol[ci];
                if (urlCol >= 0 && urlCol < columns) {
                    mColIsUrl[urlCol] = true;
                }
            }
        }
    }

    /** Render only the cursor overlay for the currently visible terminal cursor cell. */
    public final void renderCursor(TerminalEmulator mEmulator, Canvas canvas, int topRow,
                                   int selectionY1, int selectionY2, int selectionX1, int selectionX2) {
        if (!mEmulator.shouldCursorBeVisible()) return;
        boolean cacheHit = (mCursorCacheValid
            && mCachedCursorEmulator == mEmulator
            && (mCachedCursorTopRow == topRow || mCachedCursorRequestedTopRow == topRow)
            && mCachedCursorCol == mEmulator.getCursorCol()
            && mCachedCursorRow == mEmulator.getCursorRow()
            && mCachedCursorStyle == mEmulator.getCursorStyle()
            && (mHasCachedCursor || !mCachedCursorInViewport
                || (mCachedCursorModeFlags & TerminalEmulator.MODE_FLAG_CURSOR_VISIBLE) != 0));

        if (!cacheHit) {
            if (mEmulator.getCachedTopRow() != topRow) {
                mEmulator.setTopRow(topRow);
            }
            ByteBuffer snap = mEmulator.fillSnapshot();
            if (snap == null) return;
            int totalInts = snap.remaining() >>> 2;
            int[] ints = ensureSnapshotInts(snap);
            if (ints == null) return;
            mLastSnapshotEmulator = mEmulator;
            mLastSnapshotTotalInts = totalInts;
            mLastSnapshotVersion = 0L;
            mLastParsedCombining = 0;
            mCachedRowMetaValid = false;

            final int columns = ints[2];
            final int rows = ints[3];
            final int snapTopRow = ints[4];
            final int activeTranscriptRows = ints[5];
            final int cursorCol = ints[6];
            final int cursorRow = ints[7];
            final int cursorStyle = ints[8];
            final int modeFlags = ints[9];
            final int defaultFg = ints[10];
            final int defaultBg = ints[11];
            int cursorColor = ints[12];
            final int combiningCount = ints[13];
            mEmulator.syncCursorFromSnapshot(columns, rows, cursorCol, cursorRow, cursorStyle, activeTranscriptRows, snapTopRow);
            final boolean reverseVideo = (modeFlags & TerminalEmulator.MODE_FLAG_REVERSE_VIDEO) != 0;
            cursorColor = resolveCursorColor(cursorColor, defaultFg, defaultBg, reverseVideo);
            int parsedCombining = (combiningCount > 0)
                ? parseCombiningTable(ints, 16 + columns * rows * 4, combiningCount, totalInts)
                : 0;
            if ((ints[15] & TerminalEmulator.EXTRA_FLAG_HAS_UNDERLINE_COLORS) != 0) {
                int uStart = (combiningCount > 0) ? mCombiningTableEndInt : (16 + columns * rows * 4);
                mLastParsedUnderlineColors = parseUnderlineColorTable(ints, uStart, totalInts);
            } else {
                mLastParsedUnderlineColors = 0;
            }
            cacheCursorCellFromInts(mEmulator, ints, totalInts, columns, rows, snapTopRow, topRow,
                cursorCol, cursorRow, cursorStyle, modeFlags, defaultFg, defaultBg, cursorColor, parsedCombining);
        }

        if (!mHasCachedCursor || (mCachedCursorModeFlags & TerminalEmulator.MODE_FLAG_CURSOR_VISIBLE) == 0) {
            return;
        }

        final float cellTop = (mCachedCursorRow - mCachedCursorTopRow) * mFontLineSpacing;
        final float cellBottom = cellTop + mFontLineSpacing;
        final float textBaseline = cellTop + mFontVerticalPadding - mFontAscent;
        final float cursorLeft = mCachedCursorDrawCol * mFontWidth;
        final float cursorRight = cursorLeft + mCachedCursorWidthCols * mFontWidth;
        final float cursorTop = cellTop + mFontVerticalPadding;
        final float cursorBottom = cursorTop + mCursorHeight;

        if (mCachedCursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
            mBoxFillPaint.setColor(mCachedCursorColor);
            canvas.drawRect(cursorLeft, cursorTop, cursorRight, cursorBottom, mBoxFillPaint);

            final boolean blinkHidden = isBlinkEffectHidden(mCachedCursorFlags);
            if (!blinkHidden && (mCachedCursorFlags & TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE) == 0
                    && mCachedCursorCharCount > 0
                    && !isAllWhitespace(mCachedCursorChars, 0, mCachedCursorCharCount)) {
                final int cursorTextColor = (mCachedCursorColor == mCachedCursorDefaultBg) ? mCachedCursorDefaultFg : mCachedCursorDefaultBg;
                final boolean bold = (mCachedCursorFlags & TextStyle.CHARACTER_ATTRIBUTE_BOLD) != 0;
                final boolean italic = (mCachedCursorFlags & TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0;
                final boolean strikeThrough = (mCachedCursorFlags & TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0;
                final float cellLeft = mCachedCursorDrawCol * mFontWidth;
                final float cellRight = cellLeft + mCachedCursorWidthCols * mFontWidth;
                final float mes = mCachedCursorMeasuredWidth * mInvFontWidth;

                canvas.save();
                canvas.clipRect(cursorLeft, cellTop, cursorRight, cellBottom);
                drawTextRunGlyphs(canvas, mCachedCursorChars, cursorTextColor, false, bold, italic, strikeThrough,
                    cellLeft, cellRight, cellTop, cellBottom, textBaseline,
                    0, mCachedCursorCharCount, mCachedCursorWidthCols, mes, false);
                canvas.restore();
            }
        } else if (mCachedCursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE) {
            mBoxFillPaint.setColor(mCachedCursorColor);
            float underlineThickness = Math.max(2.5f, mFontLineSpacing * 0.10f);
            float underlineY = Math.min(textBaseline + Math.max(1.5f, mFontDescent * 0.40f), cellBottom - underlineThickness);
            canvas.drawRect(cursorLeft, underlineY, cursorRight, underlineY + underlineThickness, mBoxFillPaint);
        } else if (mCachedCursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR) {
            mBoxFillPaint.setColor(mCachedCursorColor);
            float barWidth = Math.max(3f, mFontWidth * 0.22f);
            canvas.drawRect(cursorLeft, cursorTop, cursorLeft + barWidth, cursorBottom, mBoxFillPaint);
        }
    }

    private boolean isBlinkEffectHidden(int effect) {
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_BLINK) == 0) {
            return false;
        }
        return ((effect & TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID) != 0)
            ? !mRapidTextBlinkVisible
            : !mSlowTextBlinkVisible;
    }

    private boolean isNextCellBlankForIcon(int columns, int startCol, int runCols, int resolvedRunBg,
                                           boolean reverseVideo, int cursorX, int selx1, int selx2) {
        if (runCols != 1) return false;
        int nextCol = startCol + 1;
        if (nextCol >= columns || nextCol == cursorX) return false;
        if (mColWidth[nextCol] != 1 || mColCharCount[nextCol] != 1) return false;
        if (mRowChars[mColCharOffset[nextCol]] != ' ') return false;
        boolean nextSelected = (selx1 >= 0) && (nextCol >= selx1 && nextCol <= selx2);
        int nextResolvedBg = resolveCellBg(mColFlags[nextCol], mColFg[nextCol], mColBg[nextCol],
            nextSelected, reverseVideo);
        return nextResolvedBg == resolvedRunBg;
    }

    private void drawTextRunForegroundSnapshot(Canvas canvas, int defaultFg, int defaultBg,
                                               float y, int startColumn, int runWidthColumns,
                                               int startCharIndex, int runWidthChars, float mes,
                                               int cursorX, int cursorWidthCols, int cursorColor, int cursorStyle,
                                               int effect, int foreColor, int resolvedBg, int explicitUnderlineColor,
                                               boolean isUrl, boolean nextCellBlankSpace) {
        final boolean bold = (effect & TextStyle.CHARACTER_ATTRIBUTE_BOLD) != 0;
        final boolean hiddenByBlink = isBlinkEffectHidden(effect);
        boolean underline = (effect & (TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERCURL
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DOUBLE
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DOTTED
            | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DASHED)) != 0;
        final boolean italic = (effect & TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0;
        final boolean strikeThrough = (effect & TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0;
        final boolean dim = (effect & TextStyle.CHARACTER_ATTRIBUTE_DIM) != 0;
        final boolean hasExplicitUnderlineStyle = underline;

        if (isUrl) {
            foreColor = resolveLinkColorCached(resolvedBg, mActivePalette);
            underline = true;
        }

        float left = startColumn * mFontWidth;
        float right = left + runWidthColumns * mFontWidth;
        mes = mes * mInvFontWidth;

        float cellTop = y - mFontLineSpacing;
        float cellBottom = y;
        float textBaseline = cellTop + mFontVerticalPadding - mFontAscent;

        boolean hasCursorInRun = (cursorX >= startColumn && cursorX < startColumn + runWidthColumns);
        float cursorLeft = 0, cursorRight = 0, cursorTop = 0, cursorBottom = 0;
        if (hasCursorInRun) {
            cursorLeft = cursorX * mFontWidth;
            cursorRight = cursorLeft + cursorWidthCols * mFontWidth;
            cursorTop = cellTop + mFontVerticalPadding;
            cursorBottom = cursorTop + mCursorHeight;
        }

        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE) == 0 && !hiddenByBlink) {
            if (hasCursorInRun && cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
                mBoxFillPaint.setColor(cursorColor);
                canvas.drawRect(cursorLeft, cursorTop, cursorRight, cursorBottom, mBoxFillPaint);

                int cursorTextColor = (cursorColor == defaultBg) ? defaultFg : defaultBg;
                boolean isSpace = isAllWhitespace(mRowChars, startCharIndex, runWidthChars);
                if (!isSpace) {
                    if (runWidthColumns <= cursorWidthCols) {
                        drawTextRunGlyphs(canvas, mRowChars, cursorTextColor, false, bold, italic, strikeThrough,
                            left, right, cellTop, cellBottom, textBaseline, startCharIndex, runWidthChars,
                            runWidthColumns, mes, nextCellBlankSpace);
                    } else {
                        canvas.save();
                        canvas.clipOutRect(cursorLeft, cellTop, cursorRight, cellBottom);
                        drawTextRunGlyphs(canvas, mRowChars, foreColor, dim, bold, italic, strikeThrough,
                            left, right, cellTop, cellBottom, textBaseline, startCharIndex, runWidthChars,
                            runWidthColumns, mes, nextCellBlankSpace);
                        canvas.restore();

                        canvas.save();
                        canvas.clipRect(cursorLeft, cellTop, cursorRight, cellBottom);
                        drawTextRunGlyphs(canvas, mRowChars, cursorTextColor, false, bold, italic, strikeThrough,
                            left, right, cellTop, cellBottom, textBaseline, startCharIndex, runWidthChars,
                            runWidthColumns, mes, false);
                        canvas.restore();
                    }
                }
            } else {
                drawTextRunGlyphs(canvas, mRowChars, foreColor, dim, bold, italic, strikeThrough,
                    left, right, cellTop, cellBottom, textBaseline, startCharIndex, runWidthChars,
                    runWidthColumns, mes, nextCellBlankSpace);

                if (hasCursorInRun) {
                    mBoxFillPaint.setColor(cursorColor);
                    if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE) {
                        float underlineThickness = Math.max(2.5f, mFontLineSpacing * 0.10f);
                        float underlineY = Math.min(textBaseline + Math.max(1.5f, mFontDescent * 0.40f), cellBottom - underlineThickness);
                        canvas.drawRect(cursorLeft, underlineY, cursorRight, underlineY + underlineThickness, mBoxFillPaint);
                    } else if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR) {
                        float barWidth = Math.max(3f, mFontWidth * 0.22f);
                        canvas.drawRect(cursorLeft, cursorTop, cursorLeft + barWidth, cursorBottom, mBoxFillPaint);
                    }
                }
            }

            if (underline) {
                float strokeW = mUnderlinePaint.getStrokeWidth();
                float underlineY = Math.min(textBaseline + Math.max(1.5f, mFontDescent * 0.40f), cellBottom - strokeW);
                int underlineColor = (explicitUnderlineColor != 0)
                    ? explicitUnderlineColor
                    : ((isUrl && !hasExplicitUnderlineStyle)
                        ? ((foreColor & 0x00FFFFFF) | 0xB8000000)
                        : foreColor);
                mUnderlinePaint.setColor(underlineColor);
                if (hasCursorInRun && cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK && runWidthColumns > cursorWidthCols) {
                    canvas.save();
                    canvas.clipOutRect(cursorLeft, cellTop, cursorRight, cellBottom);
                    drawUnderlineEffect(canvas, effect, left, right, underlineY, cellBottom);
                    canvas.restore();
                } else if (!hasCursorInRun || cursorStyle != TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
                    drawUnderlineEffect(canvas, effect, left, right, underlineY, cellBottom);
                }
            }
        } else if (hasCursorInRun) {
            mBoxFillPaint.setColor(cursorColor);
            if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
                canvas.drawRect(cursorLeft, cursorTop, cursorRight, cursorBottom, mBoxFillPaint);
            } else if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE) {
                float underlineThickness = Math.max(2.5f, mFontLineSpacing * 0.10f);
                float underlineY = Math.min(textBaseline + Math.max(1.5f, mFontDescent * 0.40f), cellBottom - underlineThickness);
                canvas.drawRect(cursorLeft, underlineY, cursorRight, underlineY + underlineThickness, mBoxFillPaint);
            } else if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR) {
                float barWidth = Math.max(3f, mFontWidth * 0.22f);
                canvas.drawRect(cursorLeft, cursorTop, cursorLeft + barWidth, cursorBottom, mBoxFillPaint);
            }
        }
    }

    private static double relativeLuminance(int argb) {
        double r = ((argb >> 16) & 0xff) / 255.0;
        double g = ((argb >> 8) & 0xff) / 255.0;
        double b = (argb & 0xff) / 255.0;
        r = (r <= 0.03928) ? (r / 12.92) : Math.pow((r + 0.055) / 1.055, 2.4);
        g = (g <= 0.03928) ? (g / 12.92) : Math.pow((g + 0.055) / 1.055, 2.4);
        b = (b <= 0.03928) ? (b / 12.92) : Math.pow((b + 0.055) / 1.055, 2.4);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double contrastRatio(double lum1, double lum2) {
        double hi = Math.max(lum1, lum2);
        double lo = Math.min(lum1, lum2);
        return (hi + 0.05) / (lo + 0.05);
    }

    private int resolveLinkColorCached(int resolvedBg, int[] palette) {
        int paletteId = (palette != null && palette.length >= 15)
            ? (palette[4] ^ (palette[12] * 31) ^ (palette[14] * 131))
            : 0;
        if (mHasCachedLinkColor && mCachedLinkColorBg == resolvedBg && mCachedLinkColorPaletteId == paletteId) {
            return mCachedLinkColorValue;
        }
        int color = resolveLinkColor(resolvedBg, palette);
        mCachedLinkColorBg = resolvedBg;
        mCachedLinkColorPaletteId = paletteId;
        mCachedLinkColorValue = color;
        mHasCachedLinkColor = true;
        return color;
    }

    static int resolveLinkColor(int resolvedBg, int[] palette) {
        double bgLum = relativeLuminance(resolvedBg);
        boolean lightBg = bgLum >= 0.35;
        if (palette != null && palette.length >= 15) {
            int primary = (lightBg ? palette[4] : palette[12]) | 0xFF000000;
            if (contrastRatio(bgLum, relativeLuminance(primary)) >= 4.5) {
                return primary;
            }
            if (!lightBg) {
                int secondary = palette[14] | 0xFF000000;
                if (contrastRatio(bgLum, relativeLuminance(secondary)) >= 4.5) {
                    return secondary;
                }
            }
        }
        return lightBg ? 0xFF0969DA : 0xFF58A6FF;
    }

    private void drawUnderlineEffect(Canvas canvas, int effect, float left, float right, float underlineY, float cellBottom) {
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERCURL) != 0) {
            drawUndercurl(canvas, left, right, underlineY, mFontWidth, cellBottom);
        } else if ((effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DOUBLE) != 0) {
            float offset = Math.max(1.5f, Math.min(mFontLineSpacing * 0.08f, Math.max(1.5f, (cellBottom - underlineY) * 0.65f)));
            canvas.drawLine(left, underlineY - offset, right, underlineY - offset, mUnderlinePaint);
            canvas.drawLine(left, underlineY + offset, right, underlineY + offset, mUnderlinePaint);
        } else if ((effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DOTTED) != 0) {
            mUnderlinePaint.setPathEffect(mDottedPathEffect);
            canvas.drawLine(left, underlineY, right, underlineY, mUnderlinePaint);
            mUnderlinePaint.setPathEffect(null);
        } else if ((effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE_DASHED) != 0) {
            mUnderlinePaint.setPathEffect(mDashedPathEffect);
            canvas.drawLine(left, underlineY, right, underlineY, mUnderlinePaint);
            mUnderlinePaint.setPathEffect(null);
        } else {
            canvas.drawLine(left, underlineY, right, underlineY, mUnderlinePaint);
        }
    }

    private void drawTextRunGlyphs(Canvas canvas, char[] text, int foreColor, boolean dim,
                                   boolean bold, boolean italic, boolean strikeThrough,
                                   float left, float right, float cellTop, float cellBottom, float textBaseline,
                                   int startCharIndex, int runWidthChars, int runWidthColumns, float mes,
                                   boolean nextCellBlankSpace) {
        if (isAllWhitespace(text, startCharIndex, runWidthChars)) {
            return;
        }
        if (dim) {
            int red = (0xFF & (foreColor >> 16));
            int green = (0xFF & (foreColor >> 8));
            int blue = (0xFF & foreColor);
            red = red * 2 / 3;
            green = green * 2 / 3;
            blue = blue * 2 / 3;
            foreColor = 0xFF000000 + (red << 16) + (green << 8) + blue;
        }

        Typeface targetTypeface;
        boolean fakeBold = false;
        boolean fakeItalic = false;

        if (bold && italic) {
            if (mHasRealBoldItalic) {
                targetTypeface = mTypefaceBoldItalic;
            } else if (mHasRealItalic) {
                targetTypeface = mTypefaceItalic;
                fakeBold = true;
            } else if (mHasRealBold) {
                targetTypeface = mTypefaceBold;
                fakeItalic = true;
            } else {
                targetTypeface = mTypefaceRegular;
                fakeBold = true;
                fakeItalic = true;
            }
        } else if (bold) {
            if (mHasRealBold) {
                targetTypeface = mTypefaceBold;
            } else {
                targetTypeface = mTypefaceRegular;
                fakeBold = true;
            }
        } else if (italic) {
            if (mHasRealItalic) {
                targetTypeface = mTypefaceItalic;
            } else {
                targetTypeface = mTypefaceRegular;
                fakeItalic = true;
            }
        } else if (dim && mHasRealThin) {
            targetTypeface = mTypefaceThin;
        } else {
            targetTypeface = mTypefaceRegular;
        }

        TrackedPaint trackedPaint = (mFontLigaturesEnabled && hasLigatureCandidate(text, startCharIndex, runWidthChars))
            ? mTrackedLigaturePaint
            : mTrackedTextPaint;
        trackedPaint.sync(targetTypeface, fakeBold, fakeItalic ? -0.25f : 0.f, strikeThrough, foreColor);
        Paint paint = trackedPaint.paint;

        int firstCp = (runWidthChars > 0)
            ? Character.codePointAt(text, startCharIndex, startCharIndex + runWidthChars)
            : 0;
        boolean drewGeometric = runWidthChars > 0
            && isGeometricChar(firstCp)
            && mGeometryRenderer.tryDrawGeometric(
                canvas, text, startCharIndex, runWidthChars, runWidthColumns,
                left, cellTop, right, cellBottom, foreColor, mBoxFillPaint, mFontLineSpacing);
        if (!drewGeometric && runWidthChars > 0) {
            int codePoint = firstCp;
            boolean singleCodePointRun = (Character.charCount(codePoint) == runWidthChars);
            boolean isSingleCharFastAscii = (runWidthColumns == 1 && runWidthChars == 1
                && text[startCharIndex] >= 32 && text[startCharIndex] <= 126);

            if (mIsProportionalFont && mFontProfile != null && isSingleCharFastAscii) {
                int asciiIdx = text[startCharIndex] - 32;
                float scale = mFontProfile.asciiScale[asciiIdx];
                float dxPx = mFontProfile.asciiDxCells[asciiIdx] * mFontWidth;
                drawConstrainedRun(canvas, text, startCharIndex, runWidthChars, left + dxPx, textBaseline, scale, paint);
            } else if (runWidthColumns <= 2 && (isIconOrSymbol(codePoint)
                    || (singleCodePointRun && (mIsProportionalFont || Math.abs(mes - runWidthColumns) > 0.01f)))) {
                float[] c = mTempConstraint;
                boolean hasConstraint = resolveGlyphConstraint(
                    text, startCharIndex, runWidthChars, codePoint, singleCodePointRun,
                    runWidthColumns, paint, mes * mFontWidth, c);
                if (hasConstraint) {
                    boolean useTwoCell = nextCellBlankSpace && c[7] > 0.5f;
                    float scale = useTwoCell ? c[4] : c[1];
                    float dxPx = (useTwoCell ? c[5] : c[2]) * mFontWidth;
                    float dyPx = (useTwoCell ? c[6] : c[3]) * mTextSize;
                    drawConstrainedRun(canvas, text, startCharIndex, runWidthChars,
                        left + dxPx, textBaseline + dyPx, scale, paint);
                } else {
                    canvas.drawTextRun(text, startCharIndex, runWidthChars, startCharIndex, runWidthChars,
                        left, textBaseline, false, paint);
                }
            } else {
                float effectiveMes = mes;
                boolean needsShapeCheck = fakeBold || mIsProportionalFont;
                if (!needsShapeCheck && targetTypeface != mTypefaceRegular) {
                    if (targetTypeface == mTypefaceBold) {
                        needsShapeCheck = !mBoldMatchesRegularAdvance;
                    } else if (targetTypeface == mTypefaceItalic) {
                        needsShapeCheck = !mItalicMatchesRegularAdvance;
                    } else if (targetTypeface == mTypefaceBoldItalic) {
                        needsShapeCheck = !mBoldItalicMatchesRegularAdvance;
                    } else if (targetTypeface == mTypefaceThin) {
                        needsShapeCheck = !mThinMatchesRegularAdvance;
                    } else {
                        needsShapeCheck = true;
                    }
                }
                if (needsShapeCheck && mFontWidth > 0f) {
                    float shapedW = measureExactAdvance(paint, text, startCharIndex, runWidthChars);
                    if (shapedW > 0f) {
                        effectiveMes = shapedW / mFontWidth;
                    }
                }
                if (effectiveMes > runWidthColumns * 1.02f && effectiveMes > 0f) {
                    canvas.save();
                    canvas.translate(left, textBaseline);
                    canvas.scale(runWidthColumns / effectiveMes, 1.f);
                    canvas.drawTextRun(text, startCharIndex, runWidthChars, startCharIndex, runWidthChars,
                        0f, 0f, false, paint);
                    canvas.restore();
                } else {
                    canvas.drawTextRun(text, startCharIndex, runWidthChars, startCharIndex, runWidthChars,
                        left, textBaseline, false, paint);
                }
            }
        }
    }

    private static void drawConstrainedRun(Canvas canvas, char[] text, int startCharIndex, int runWidthChars,
                                           float originX, float baselineY, float scale, Paint paint) {
        if (scale < 0.999f) {
            canvas.save();
            canvas.translate(originX, baselineY);
            canvas.scale(scale, scale);
            canvas.drawTextRun(text, startCharIndex, runWidthChars, startCharIndex, runWidthChars,
                0f, 0f, false, paint);
            canvas.restore();
        } else {
            canvas.drawTextRun(text, startCharIndex, runWidthChars, startCharIndex, runWidthChars,
                originX, baselineY, false, paint);
        }
    }

    private boolean resolveGlyphConstraint(char[] text, int startCharIndex, int runWidthChars,
                                           int codePoint, boolean singleCodePointRun, int wCols,
                                           Paint paint, float advancePx, float[] out8) {
        if (singleCodePointRun && mFontProfile != null) {
            if (mFontProfile.getGlyphConstraint(codePoint, wCols, out8)) {
                return true;
            }
        }

        int colsClamped = (wCols <= 1) ? 1 : 2;
        float exactAdvPx = (advancePx > 0f && paint == mTextPaint && !mTrackedTextPaint.fakeBold)
            ? advancePx
            : measureExactAdvance(paint, text, startCharIndex, runWidthChars);
        computeFallbackGlyphConstraint(codePoint, colsClamped, mFontWidth, mFontAscent, mTextSize, exactAdvPx, out8);
        return out8[0] > 0f;
    }

    /**
     * Compute constraint tuple for system-fallback glyphs (CJK, color Emoji, Android symbols)
     * strictly from measured canvas advance instead of {@link Paint#getTextBounds}, avoiding
     * CFF2/CBDT font-unit vs pixel mismatches that shrink CJK and Emoji to tiny dots.
     */
    static void computeFallbackGlyphConstraint(int codePoint, int wCols, float cellWidthPx,
                                               float ascentPx, float textSizePx, float advancePx,
                                               float[] out8) {
        int colsClamped = Math.max(1, wCols);
        float safeCellW = Math.max(1f, cellWidthPx);
        float safeTextSize = Math.max(1f, textSizePx);
        float baseW = safeCellW * colsClamped;

        if (advancePx <= 0f) {
            out8[0] = 2f;
            out8[1] = 1f;
            out8[2] = 0f;
            out8[3] = 0f;
            out8[4] = 1f;
            out8[5] = 0f;
            out8[6] = 0f;
            out8[7] = 0f;
            return;
        }

        float s1 = (advancePx <= baseW * 1.02f) ? 1f : (baseW / advancePx);
        float dx1Cells = (s1 >= 0.999f) ? (0.5f * (baseW - advancePx) / safeCellW) : 0f;
        float dy1Upem = (s1 >= 0.999f) ? 0f : ((1f - s1) * 0.35f * ascentPx / safeTextSize);

        boolean overflow = (colsClamped == 1) && isIconOrSymbol(codePoint) && (advancePx > safeCellW * 1.05f);
        float maxW2 = safeCellW * 1.92f;
        float s2 = !overflow ? s1 : ((advancePx <= maxW2) ? 1f : (maxW2 / advancePx));
        float dx2Cells = !overflow ? dx1Cells : 0f;
        float dy2Upem = !overflow ? dy1Upem : ((s2 >= 0.999f) ? 0f : ((1f - s2) * 0.35f * ascentPx / safeTextSize));

        out8[0] = 1f;
        out8[1] = s1;
        out8[2] = dx1Cells;
        out8[3] = dy1Upem;
        out8[4] = s2;
        out8[5] = dx2Cells;
        out8[6] = dy2Upem;
        out8[7] = overflow ? 1f : 0f;
    }

    private void drawUndercurl(Canvas canvas, float left, float right, float y, float cellWidth, float cellBottom) {
        mUnderlinePath.rewind();
        float waveHeight = Math.max(1.5f, Math.min(mFontLineSpacing * 0.12f, Math.max(1.5f, (cellBottom - y) * 0.75f)));
        float step = cellWidth > 0 ? cellWidth : 10f;
        mUnderlinePath.moveTo(left, y);
        for (float x = left; x < right; x += step) {
            float xNext = Math.min(x + step, right);
            float mid = (x + xNext) / 2f;
            mUnderlinePath.quadTo(x + (mid - x) * 0.5f, y - waveHeight, mid, y);
            mUnderlinePath.quadTo(mid + (xNext - mid) * 0.5f, y + waveHeight, xNext, y);
        }
        canvas.drawPath(mUnderlinePath, mUnderlinePaint);
    }

    private static final class TrackedPaint {
        final Paint paint;
        Typeface typeface;
        boolean fakeBold;
        float skewX;
        boolean strikeThru;
        int color;

        TrackedPaint(Paint paint) {
            this.paint = paint;
        }

        void initFromPaint(Typeface initialTf) {
            this.typeface = initialTf;
            this.fakeBold = false;
            this.skewX = 0f;
            this.strikeThru = false;
            this.color = paint.getColor();
        }

        void sync(Typeface targetTf, boolean targetFakeBold, float targetSkew, boolean targetStrike, int targetColor) {
            if (typeface != targetTf) {
                typeface = targetTf;
                paint.setTypeface(targetTf);
            }
            if (fakeBold != targetFakeBold) {
                fakeBold = targetFakeBold;
                paint.setFakeBoldText(targetFakeBold);
            }
            if (skewX != targetSkew) {
                skewX = targetSkew;
                paint.setTextSkewX(targetSkew);
            }
            if (strikeThru != targetStrike) {
                strikeThru = targetStrike;
                paint.setStrikeThruText(targetStrike);
            }
            if (color != targetColor) {
                color = targetColor;
                paint.setColor(targetColor);
            }
        }
    }

    static boolean hasLigatureCandidate(char[] text, int start, int count) {
        if (text == null || count < 2) return false;
        final boolean[] triggers = LIGATURE_TRIGGER_ASCII;
        int end = start + count;
        boolean prevTrigger = false;
        for (int i = start; i < end; i++) {
            char c = text[i];
            boolean curTrigger = c < 128 && triggers[c];
            if (curTrigger && prevTrigger) {
                return true;
            }
            prevTrigger = curTrigger;
        }
        return false;
    }

    static boolean isIconOrSymbol(int codePoint) {
        return (codePoint >= 0xE000 && codePoint <= 0xF8FF) ||     // BMP Private Use Area (Nerd Fonts, FontAwesome, Octicons, Powerline)
               (codePoint >= 0xF0000 && codePoint <= 0x10FFFF) ||  // Supplementary PUA A & B (Nerd Fonts v3 Material Symbols)
               (codePoint >= 0x2300 && codePoint <= 0x2BFF) ||     // Misc Technical, Arrows, Box Drawing, Misc Symbols
               (codePoint >= 0x1F300 && codePoint <= 0x1FAFF);     // Emoji & Pictographs
    }

    private static boolean isAllWhitespace(char[] text, int start, int count) {
        for (int i = 0; i < count; i++) {
            char c = text[start + i];
            if (c != ' ' && c != '\t' && c != 0) return false;
        }
        return true;
    }

    static boolean isGeometricChar(int cp) {
        return TerminalGeometryRenderer.isGeometricChar(cp);
    }

    public float getFontWidth() {
        return mFontWidth;
    }

    public int getFontLineSpacing() {
        return mFontLineSpacing;
    }
}
