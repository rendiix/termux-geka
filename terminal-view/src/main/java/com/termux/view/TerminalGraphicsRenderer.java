package com.termux.view;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.LongSparseArray;
import android.util.SparseArray;
import android.util.SparseLongArray;

import com.termux.terminal.TerminalEmulator;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Manages terminal inline graphics (Kitty/Sixel/iTerm) placement drawing,
 * reusable bitmap pooling, and asynchronous image decoding.
 */
final class TerminalGraphicsRenderer {

    private static final int BITMAP_POOL_MAX_ENTRIES = 6;
    private static final int BITMAP_POOL_MAX_BYTES = 24 * 1024 * 1024;
    private static final int INLINE_ENCODED_SYNC_THRESHOLD_BYTES = 16 * 1024;
    private static final int MAX_PENDING_DECODES = 16;
    private static final int MAX_FAILED_TOMBSTONES = 64;

    private final Paint mBitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Rect mImgSrcRect = new Rect();
    private final RectF mImgDstRect = new RectF();

    private int[] mPlacementBuf = new int[64 * TerminalEmulator.PLACEMENT_STRIDE_INTS];
    private int[] mVisibleImageIds = new int[64];
    private long[] mCurrentRectKeys = new long[64];
    private int mVisibleImageIdCount = 0;
    private ByteBuffer mImagePixelBuf;
    private byte[] mEncodedImageTmp = new byte[0];
    private final int[] mImageMeta4 = new int[4];
    private final Object mGraphicsLock = new Object();
    private final BitmapCache mBitmapCache = new BitmapCache();
    private final SparseLongArray mFailedDecodeGen = new SparseLongArray(16);
    private final ArrayList<PooledBitmap> mBitmapPool = new ArrayList<>(BITMAP_POOL_MAX_ENTRIES);
    private int mBitmapPoolBytes = 0;
    private final AtomicLong mRenderFrameCounter = new AtomicLong(0L);
    private long mGraphicsSessionEpoch = 0L;
    private TerminalEmulator mLastGraphicsEmulator;
    private final LongSparseArray<Bitmap> mLastDrawnByRect = new LongSparseArray<>();
    private final LongSparseArray<EncodedDecodeTask> mPendingDecodes = new LongSparseArray<>(MAX_PENDING_DECODES);
    private final long[] mPendingKeys = new long[MAX_PENDING_DECODES];
    private int mPendingHead = 0;
    private int mPendingCount = 0;
    private EncodedDecodeTask mInFlightDecodeTask = null;
    private boolean mDecodeWorkerScheduled = false;
    private static final Object sDecodeExecutorLock = new Object();
    private static volatile ExecutorService sSharedDecodeExecutor;
    private volatile Runnable mGraphicsInvalidator;
    private volatile boolean mHasGraphicsState = false;
    private TerminalEmulator mLastPlacementEmulator;
    private long mLastPlacementSnapVersion = -1L;
    private int mLastPlacementTopRow = Integer.MIN_VALUE;
    private int mLastPlacementInts = 0;
    private long mLastPreparedSnapVersion = -1L;
    private int mLastPreparedTopRow = Integer.MIN_VALUE;
    private int mInlineSyncDecodesThisFrame = 0;

    void setGraphicsInvalidator(Runnable invalidator) {
        mGraphicsInvalidator = invalidator;
    }

    void clearCache() {
        synchronized (mGraphicsLock) {
            mGraphicsSessionEpoch++;
            clearPendingLocked();
            mLastDrawnByRect.clear();
            mBitmapCache.clear();
            mFailedDecodeGen.clear();
            mVisibleImageIdCount = 0;
            mLastGraphicsEmulator = null;
            mLastPlacementEmulator = null;
            mLastPlacementSnapVersion = -1L;
            mLastPlacementTopRow = Integer.MIN_VALUE;
            mLastPlacementInts = 0;
            mLastPreparedSnapVersion = -1L;
            mLastPreparedTopRow = Integer.MIN_VALUE;
            mHasGraphicsState = false;
            mBitmapPool.clear();
            mBitmapPoolBytes = 0;
        }
    }

    void trimBitmapPool() {
        trimMemoryOnBackground(false);
    }

    void trimMemoryOnBackground(boolean aggressive) {
        synchronized (mGraphicsLock) {
            mBitmapPool.clear();
            mBitmapPoolBytes = 0;
            if (aggressive) {
                mGraphicsSessionEpoch++;
                clearPendingLocked();
                mBitmapCache.clear();
                mFailedDecodeGen.clear();
                mLastDrawnByRect.clear();
                mVisibleImageIdCount = 0;
                mLastPlacementEmulator = null;
                mLastPlacementSnapVersion = -1L;
                mLastPlacementTopRow = Integer.MIN_VALUE;
                mLastPlacementInts = 0;
                mLastPreparedSnapVersion = -1L;
                mLastPreparedTopRow = Integer.MIN_VALUE;
                mHasGraphicsState = false;
            }
        }
        if (aggressive) {
            if (mImagePixelBuf != null && mImagePixelBuf.capacity() > 256 * 1024) {
                mImagePixelBuf = null;
            }
            if (mEncodedImageTmp.length > 64 * 1024) {
                mEncodedImageTmp = new byte[0];
            }
        }
    }

    void incrementRenderFrame() {
        mRenderFrameCounter.incrementAndGet();
        mInlineSyncDecodesThisFrame = 0;
    }

    int fetchVisiblePlacements(TerminalEmulator emulator) {
        long ver = emulator.getSnapshotVersion();
        int topRow = emulator.getCachedTopRow();
        if (ver != 0L && emulator == mLastPlacementEmulator
                && ver == mLastPlacementSnapVersion && topRow == mLastPlacementTopRow) {
            return mLastPlacementInts;
        }
        int rc = emulator.getVisiblePlacements(mPlacementBuf);
        if (rc < 0) {
            int needed = -rc;
            mPlacementBuf = new int[Math.max(needed, mPlacementBuf.length * 2)];
            rc = emulator.getVisiblePlacements(mPlacementBuf);
        }
        int count = Math.max(0, rc);
        mLastPlacementEmulator = emulator;
        mLastPlacementSnapVersion = ver;
        mLastPlacementTopRow = topRow;
        mLastPlacementInts = count;
        return count;
    }

    private static long computePlacementRectKey(int relRow, int col, int cols, int rows, int zIndex) {
        long r = (relRow + 4096L) & 0x3FFFL;
        long c = col & 0xFFFL;
        long w = cols & 0xFFFL;
        long h = rows & 0xFFFL;
        long z = (zIndex + 8192L) & 0x3FFFL;
        return (z << 50) | (r << 36) | (c << 24) | (w << 12) | h;
    }

    void prepareGraphicsFrame(TerminalEmulator emulator, int placementInts) {
        final int stride = TerminalEmulator.PLACEMENT_STRIDE_INTS;
        final int count = placementInts / stride;
        final long ver = emulator.getSnapshotVersion();
        final int topRow = emulator.getCachedTopRow();
        mHasGraphicsState = true;
        synchronized (mGraphicsLock) {
            if (ver != 0L && mLastGraphicsEmulator == emulator
                    && ver == mLastPreparedSnapVersion && topRow == mLastPreparedTopRow
                    && mVisibleImageIdCount == count) {
                return;
            }
            if (mVisibleImageIds.length < count) {
                mVisibleImageIds = new int[Math.max(count, mVisibleImageIds.length * 2)];
            }
            if (mCurrentRectKeys.length < count) {
                mCurrentRectKeys = new long[Math.max(count, mCurrentRectKeys.length * 2)];
            }
            if (mLastGraphicsEmulator != emulator) {
                mLastGraphicsEmulator = emulator;
                mLastDrawnByRect.clear();
                clearPendingLocked();
                mBitmapCache.clear();
                mFailedDecodeGen.clear();
                mBitmapPool.clear();
                mBitmapPoolBytes = 0;
                mGraphicsSessionEpoch++;
            }
            int idx = 0;
            for (int off = 0; off + stride <= placementInts; off += stride) {
                mVisibleImageIds[idx] = mPlacementBuf[off];
                mCurrentRectKeys[idx] = computePlacementRectKey(
                    mPlacementBuf[off + 3], mPlacementBuf[off + 4],
                    mPlacementBuf[off + 5], mPlacementBuf[off + 6],
                    mPlacementBuf[off + 13]);
                idx++;
            }
            mVisibleImageIdCount = idx;
            if (idx > 1) {
                Arrays.sort(mCurrentRectKeys, 0, idx);
            }
            for (int i = mLastDrawnByRect.size() - 1; i >= 0; i--) {
                long key = mLastDrawnByRect.keyAt(i);
                if (idx == 0 || Arrays.binarySearch(mCurrentRectKeys, 0, idx, key) < 0) {
                    mLastDrawnByRect.removeAt(i);
                }
            }
            mLastPreparedSnapVersion = ver;
            mLastPreparedTopRow = topRow;
        }
    }

    void clearVisibleGraphicsStateIfNeeded(TerminalEmulator emulator) {
        if (!mHasGraphicsState) {
            return;
        }
        synchronized (mGraphicsLock) {
            mLastPreparedSnapVersion = -1L;
            mLastPreparedTopRow = Integer.MIN_VALUE;
            if (mVisibleImageIdCount == 0 && mLastGraphicsEmulator == null) {
                mHasGraphicsState = false;
                return;
            }
            mVisibleImageIdCount = 0;
            if (mLastDrawnByRect.size() > 0) {
                mLastDrawnByRect.clear();
            }
            if (mPendingDecodes.size() > 0) {
                clearPendingLocked();
            }
            if (mLastGraphicsEmulator != null && mLastGraphicsEmulator != emulator) {
                mBitmapCache.clear();
                mBitmapPool.clear();
                mBitmapPoolBytes = 0;
                mGraphicsSessionEpoch++;
            }
            mLastGraphicsEmulator = (mBitmapCache.size() > 0) ? emulator : null;
            mHasGraphicsState = (mLastGraphicsEmulator != null);
        }
    }

    void drawGraphicsPlacements(TerminalEmulator emulator, Canvas canvas, int placementInts,
                                int screenRows, boolean backgroundPass,
                                float fontWidth, int fontLineSpacing) {
        final int stride = TerminalEmulator.PLACEMENT_STRIDE_INTS;
        for (int off = 0; off + stride <= placementInts; off += stride) {
            int zIndex = mPlacementBuf[off + 13];
            if (backgroundPass ? (zIndex >= 0) : (zIndex < 0)) {
                continue;
            }
            int imageId = mPlacementBuf[off];
            long generation = (mPlacementBuf[off + 1] & 0xFFFFFFFFL)
                | ((mPlacementBuf[off + 2] & 0xFFFFFFFFL) << 32);
            int relRow = mPlacementBuf[off + 3];
            int col = mPlacementBuf[off + 4];
            int cols = mPlacementBuf[off + 5];
            int rows = mPlacementBuf[off + 6];
            int xOffset = mPlacementBuf[off + 7];
            int yOffset = mPlacementBuf[off + 8];
            int srcX = mPlacementBuf[off + 9];
            int srcY = mPlacementBuf[off + 10];
            int srcW = mPlacementBuf[off + 11];
            int srcH = mPlacementBuf[off + 12];
            int pixelW = mPlacementBuf[off + 14];
            int pixelH = mPlacementBuf[off + 15];
            int flags = mPlacementBuf[off + 16];

            if (cols <= 0 || rows <= 0 || relRow + rows <= 0 || relRow >= screenRows) {
                continue;
            }

            long rectKey = computePlacementRectKey(relRow, col, cols, rows, zIndex);
            Bitmap bmp = resolveBitmapForPlacement(emulator, imageId, generation, pixelW, pixelH, flags, rectKey);
            if (bmp == null || bmp.isRecycled()) {
                continue;
            }

            int bw = bmp.getWidth();
            int bh = bmp.getHeight();
            if (bw <= 0 || bh <= 0) {
                continue;
            }

            if (srcW > 0 && srcH > 0) {
                if (srcX >= bw || srcY >= bh || srcX + srcW <= 0 || srcY + srcH <= 0) {
                    continue;
                }
                int sx1 = Math.max(0, srcX);
                int sy1 = Math.max(0, srcY);
                int sx2 = Math.min(bw, srcX + srcW);
                int sy2 = Math.min(bh, srcY + srcH);
                if (sx2 <= sx1 || sy2 <= sy1) {
                    continue;
                }
                mImgSrcRect.set(sx1, sy1, sx2, sy2);
            } else {
                mImgSrcRect.set(0, 0, bw, bh);
            }

            float boxLeft = col * fontWidth + xOffset;
            float boxTop = relRow * fontLineSpacing + yOffset;
            float boxW = cols * fontWidth;
            float boxH = rows * fontLineSpacing;

            if ((flags & TerminalEmulator.PLACEMENT_FLAG_PRESERVE_ASPECT) != 0) {
                float srcAspect = (float) mImgSrcRect.width() / Math.max(1f, (float) mImgSrcRect.height());
                float boxAspect = boxW / Math.max(1f, boxH);
                if (srcAspect > boxAspect) {
                    float fitH = boxW / srcAspect;
                    float dy = (boxH - fitH) * 0.5f;
                    mImgDstRect.set(boxLeft, boxTop + dy, boxLeft + boxW, boxTop + dy + fitH);
                } else {
                    float fitW = boxH * srcAspect;
                    float dx = (boxW - fitW) * 0.5f;
                    mImgDstRect.set(boxLeft + dx, boxTop, boxLeft + dx + fitW, boxTop + boxH);
                }
            } else {
                mImgDstRect.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH);
            }

            canvas.drawBitmap(bmp, mImgSrcRect, mImgDstRect, mBitmapPaint);
        }
    }

    private Bitmap resolveBitmapForPlacement(TerminalEmulator emulator, int imageId, long generation,
                                             int hintW, int hintH, int flags, long rectKey) {
        final long curFrame = mRenderFrameCounter.get();
        final long sessionEpoch;
        final Bitmap fallback;
        synchronized (mGraphicsLock) {
            sessionEpoch = mGraphicsSessionEpoch;
            BitmapEntry cached = mBitmapCache.get(imageId);
            if (cached != null && cached.generation == generation && cached.bitmap != null && !cached.bitmap.isRecycled()) {
                cached.lastDrawnFrame = curFrame;
                mLastDrawnByRect.put(rectKey, cached.bitmap);
                return cached.bitmap;
            }
            fallback = mLastDrawnByRect.get(rectKey);
            if (mFailedDecodeGen.indexOfKey(imageId) >= 0 && mFailedDecodeGen.get(imageId) == generation) {
                return fallback;
            }
            if ((flags & TerminalEmulator.PLACEMENT_FLAG_ENCODED) != 0
                    && mGraphicsInvalidator != null
                    && isDecodePendingOrInFlightLocked(rectKey, imageId, generation)) {
                return fallback;
            }
        }

        if (mImagePixelBuf == null) {
            mImagePixelBuf = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.nativeOrder());
        }
        mImagePixelBuf.clear();
        int rc = emulator.copyImagePixels(imageId, mImagePixelBuf, mImageMeta4);
        if (rc < 0) {
            int needed = -rc;
            int cap = Math.max(needed, mImagePixelBuf.capacity() * 2);
            mImagePixelBuf = ByteBuffer.allocateDirect(cap).order(ByteOrder.nativeOrder());
            rc = emulator.copyImagePixels(imageId, mImagePixelBuf, mImageMeta4);
        }
        if (rc <= 0) {
            return fallback;
        }

        int fmt = mImageMeta4[0];
        int w = mImageMeta4[1];
        int h = mImageMeta4[2];
        int byteLen = mImageMeta4[3];
        if (byteLen <= 0) {
            return fallback;
        }

        mImagePixelBuf.position(0);
        mImagePixelBuf.limit(byteLen);

        if (fmt == TerminalEmulator.IMAGE_FORMAT_ENCODED
                && mGraphicsInvalidator != null
                && (byteLen > INLINE_ENCODED_SYNC_THRESHOLD_BYTES || fallback != null || mInlineSyncDecodesThisFrame >= 1)) {
            byte[] copy = new byte[byteLen];
            mImagePixelBuf.get(copy, 0, byteLen);
            int targetW = w > 0 ? w : hintW;
            int targetH = h > 0 ? h : hintH;
            submitEncodedDecode(new EncodedDecodeTask(
                rectKey, imageId, generation, targetW, targetH, copy, byteLen, sessionEpoch));
            return fallback;
        }

        Bitmap bmp = null;
        if (fmt == TerminalEmulator.IMAGE_FORMAT_RGBA8888) {
            if (w <= 0 || h <= 0 || (long) byteLen < (long) w * (long) h * 4L) {
                return fallback;
            }
            synchronized (mGraphicsLock) {
                bmp = acquireReusableBitmapLocked(w, h, false, curFrame);
            }
            if (bmp != null && (bmp.getWidth() != w || bmp.getHeight() != h)) {
                try {
                    bmp.reconfigure(w, h, Bitmap.Config.ARGB_8888);
                } catch (Throwable ignored) {
                    bmp = null;
                }
            }
            if (bmp == null) {
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            }
            if (bmp != null) {
                bmp.copyPixelsFromBuffer(mImagePixelBuf);
            }
        } else if (fmt == TerminalEmulator.IMAGE_FORMAT_ENCODED) {
            mInlineSyncDecodesThisFrame++;
            if (mEncodedImageTmp.length < byteLen) {
                mEncodedImageTmp = new byte[Math.max(byteLen, mEncodedImageTmp.length * 2)];
            }
            mImagePixelBuf.get(mEncodedImageTmp, 0, byteLen);
            bmp = decodeEncodedBytesWithPool(mEncodedImageTmp, byteLen, w > 0 ? w : hintW, h > 0 ? h : hintH);
        }

        if (bmp == null) {
            synchronized (mGraphicsLock) {
                recordFailedDecodeLocked(imageId, generation);
            }
            return fallback;
        }
        synchronized (mGraphicsLock) {
            mHasGraphicsState = true;
            mBitmapCache.put(imageId, generation, bmp, curFrame, this);
            mLastDrawnByRect.put(rectKey, bmp);
        }
        return bmp;
    }

    private void recordFailedDecodeLocked(int imageId, long generation) {
        if (mFailedDecodeGen.size() >= MAX_FAILED_TOMBSTONES) {
            mFailedDecodeGen.clear();
        }
        mFailedDecodeGen.put(imageId, generation);
    }

    private boolean isDecodePendingOrInFlightLocked(long rectKey, int imageId, long generation) {
        EncodedDecodeTask queued = mPendingDecodes.get(rectKey);
        if (queued != null && queued.imageId == imageId && queued.generation == generation) {
            return true;
        }
        EncodedDecodeTask active = mInFlightDecodeTask;
        return active != null && active.rectKey == rectKey
            && active.imageId == imageId && active.generation == generation;
    }

    private void clearPendingLocked() {
        mPendingDecodes.clear();
        mPendingHead = 0;
        mPendingCount = 0;
    }

    private void enqueuePendingLocked(EncodedDecodeTask task) {
        int existingIdx = mPendingDecodes.indexOfKey(task.rectKey);
        if (existingIdx >= 0) {
            mPendingDecodes.setValueAt(existingIdx, task);
            return;
        }
        while (mPendingDecodes.size() >= MAX_PENDING_DECODES && mPendingCount > 0) {
            long oldest = mPendingKeys[mPendingHead];
            mPendingHead = (mPendingHead + 1) % MAX_PENDING_DECODES;
            mPendingCount--;
            mPendingDecodes.remove(oldest);
        }
        if (mPendingCount >= MAX_PENDING_DECODES) {
            clearPendingLocked();
        }
        int tail = (mPendingHead + mPendingCount) % MAX_PENDING_DECODES;
        mPendingKeys[tail] = task.rectKey;
        mPendingCount++;
        mPendingDecodes.put(task.rectKey, task);
    }

    private EncodedDecodeTask pollPendingLocked() {
        while (mPendingCount > 0) {
            long key = mPendingKeys[mPendingHead];
            mPendingHead = (mPendingHead + 1) % MAX_PENDING_DECODES;
            mPendingCount--;
            EncodedDecodeTask task = mPendingDecodes.get(key);
            if (task != null) {
                mPendingDecodes.remove(key);
                return task;
            }
        }
        return null;
    }

    private void submitEncodedDecode(EncodedDecodeTask task) {
        synchronized (mGraphicsLock) {
            enqueuePendingLocked(task);
            if (!mDecodeWorkerScheduled) {
                mDecodeWorkerScheduled = true;
                ensureDecodeExecutorLocked().execute(this::drainEncodedDecodeQueue);
            }
        }
    }

    private static ExecutorService ensureDecodeExecutorLocked() {
        ExecutorService exec = sSharedDecodeExecutor;
        if (exec != null) {
            return exec;
        }
        synchronized (sDecodeExecutorLock) {
            exec = sSharedDecodeExecutor;
            if (exec == null) {
                ThreadPoolExecutor pool = new ThreadPoolExecutor(
                    1,
                    1,
                    15L,
                    TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(),
                    r -> {
                        Thread t = new Thread(r, "TermuxImageDecoder");
                        t.setDaemon(true);
                        return t;
                    }
                );
                pool.allowCoreThreadTimeOut(true);
                sSharedDecodeExecutor = pool;
                exec = pool;
            }
            return exec;
        }
    }

    private void drainEncodedDecodeQueue() {
        try {
            while (true) {
                final EncodedDecodeTask task;
                final long curEpoch;
                synchronized (mGraphicsLock) {
                    task = pollPendingLocked();
                    if (task == null) {
                        mInFlightDecodeTask = null;
                        mDecodeWorkerScheduled = false;
                        return;
                    }
                    mInFlightDecodeTask = task;
                    curEpoch = mGraphicsSessionEpoch;
                }
                if (task.sessionEpoch != curEpoch) {
                    continue;
                }

                Bitmap decoded = null;
                try {
                    decoded = decodeEncodedBytesWithPool(task.data, task.len, task.w, task.h);
                } catch (Throwable ignored) {
                    decoded = null;
                }
                boolean shouldInvalidate = false;
                synchronized (mGraphicsLock) {
                    mInFlightDecodeTask = null;
                    if (decoded != null) {
                        if (task.sessionEpoch == mGraphicsSessionEpoch && mPendingDecodes.indexOfKey(task.rectKey) < 0) {
                            mBitmapCache.put(task.imageId, task.generation, decoded, mRenderFrameCounter.get(), this);
                            shouldInvalidate = true;
                        } else {
                            offerToPoolLocked(decoded, 0L);
                        }
                    } else if (task.sessionEpoch == mGraphicsSessionEpoch) {
                        recordFailedDecodeLocked(task.imageId, task.generation);
                    }
                }
                if (shouldInvalidate) {
                    Runnable inv = mGraphicsInvalidator;
                    if (inv != null) {
                        try {
                            inv.run();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } finally {
            synchronized (mGraphicsLock) {
                mInFlightDecodeTask = null;
                mDecodeWorkerScheduled = false;
                if (mPendingDecodes.size() > 0) {
                    mDecodeWorkerScheduled = true;
                    try {
                        ensureDecodeExecutorLocked().execute(this::drainEncodedDecodeQueue);
                    } catch (Throwable ignored) {
                        mDecodeWorkerScheduled = false;
                    }
                }
            }
        }
    }

    private Bitmap decodeEncodedBytesWithPool(byte[] data, int len, int w, int h) {
        BitmapFactory.Options boundsOpts = new BitmapFactory.Options();
        boundsOpts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, len, boundsOpts);
        int srcW = boundsOpts.outWidth > 0 ? boundsOpts.outWidth : w;
        int srcH = boundsOpts.outHeight > 0 ? boundsOpts.outHeight : h;

        int sampleSize = 1;
        if (srcW > 0 && srcH > 0) {
            final long maxSingleBitmapBytes = BitmapCache.MAX_BYTES / 2L;
            while (((long) Math.max(1, srcW / sampleSize) * (long) Math.max(1, srcH / sampleSize) * 4L) > maxSingleBitmapBytes) {
                sampleSize <<= 1;
            }
        }
        int targetW = srcW > 0 ? Math.max(1, srcW / sampleSize) : 0;
        int targetH = srcH > 0 ? Math.max(1, srcH / sampleSize) : 0;

        Bitmap reusable = null;
        long reusableFrame = 0L;
        if (sampleSize == 1 && targetW > 0 && targetH > 0) {
            final long curFrame = mRenderFrameCounter.get();
            synchronized (mGraphicsLock) {
                PooledBitmap pb = acquireReusablePooledBitmapLocked(targetW, targetH, true, curFrame);
                if (pb != null) {
                    reusable = pb.bitmap;
                    reusableFrame = pb.lastDrawnFrame;
                }
            }
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inMutable = true;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        opts.inSampleSize = sampleSize;
        if (reusable != null) {
            opts.inBitmap = reusable;
            try {
                Bitmap out = BitmapFactory.decodeByteArray(data, 0, len, opts);
                if (out != null) {
                    return out;
                }
            } catch (IllegalArgumentException ignored) {
                // Fall through and decode without inBitmap
            }
            synchronized (mGraphicsLock) {
                offerToPoolLocked(reusable, reusableFrame);
            }
            opts.inBitmap = null;
        }
        return BitmapFactory.decodeByteArray(data, 0, len, opts);
    }

    private boolean isVisibleImageIdLocked(int imageId) {
        for (int i = 0; i < mVisibleImageIdCount; i++) {
            if (mVisibleImageIds[i] == imageId) {
                return true;
            }
        }
        return false;
    }

    private boolean isBitmapInLastDrawnLocked(Bitmap bmp) {
        for (int i = 0; i < mLastDrawnByRect.size(); i++) {
            if (mLastDrawnByRect.valueAt(i) == bmp) {
                return true;
            }
        }
        return false;
    }

    private void offerToPoolLocked(Bitmap bmp, long lastDrawnFrame) {
        if (bmp == null || bmp.isRecycled() || !bmp.isMutable()
                || bmp.getConfig() != Bitmap.Config.ARGB_8888) {
            return;
        }
        int allocBytes = Math.max(0, bmp.getAllocationByteCount());
        if (allocBytes <= 0 || allocBytes > BITMAP_POOL_MAX_BYTES) {
            return;
        }
        while ((mBitmapPool.size() >= BITMAP_POOL_MAX_ENTRIES
                || mBitmapPoolBytes + allocBytes > BITMAP_POOL_MAX_BYTES)
                && !mBitmapPool.isEmpty()) {
            PooledBitmap evicted = mBitmapPool.remove(0);
            mBitmapPoolBytes = Math.max(0, mBitmapPoolBytes - evicted.bytes);
        }
        PooledBitmap pb = new PooledBitmap();
        pb.bitmap = bmp;
        pb.bytes = allocBytes;
        pb.lastDrawnFrame = lastDrawnFrame;
        mBitmapPool.add(pb);
        mBitmapPoolBytes += allocBytes;
    }

    private Bitmap acquireReusableBitmapLocked(int w, int h, boolean forBitmapFactory, long curFrame) {
        PooledBitmap pb = acquireReusablePooledBitmapLocked(w, h, forBitmapFactory, curFrame);
        return pb != null ? pb.bitmap : null;
    }

    private PooledBitmap acquireReusablePooledBitmapLocked(int w, int h, boolean forBitmapFactory, long curFrame) {
        if (w <= 0 || h <= 0) {
            return null;
        }
        final long safeMaxFrame = curFrame - 3;
        final long neededBytes = (long) w * (long) h * 4L;

        int exactIdx = -1;
        int bestIdx = -1;
        int bestBytes = Integer.MAX_VALUE;
        for (int i = 0; i < mBitmapPool.size(); i++) {
            PooledBitmap pb = mBitmapPool.get(i);
            Bitmap bmp = pb.bitmap;
            if (bmp == null || bmp.isRecycled() || !bmp.isMutable()
                    || bmp.getConfig() != Bitmap.Config.ARGB_8888) {
                continue;
            }
            if (pb.lastDrawnFrame > safeMaxFrame || isBitmapInLastDrawnLocked(bmp)) {
                continue;
            }
            if (bmp.getWidth() == w && bmp.getHeight() == h) {
                exactIdx = i;
                break;
            }
            int alloc = pb.bytes;
            if (alloc > 0 && (long) alloc >= neededBytes && alloc < bestBytes) {
                bestIdx = i;
                bestBytes = alloc;
            }
        }

        int pickIdx = (exactIdx >= 0) ? exactIdx : bestIdx;
        if (pickIdx >= 0) {
            PooledBitmap picked = mBitmapPool.remove(pickIdx);
            mBitmapPoolBytes = Math.max(0, mBitmapPoolBytes - picked.bytes);
            return picked;
        }

        if (mBitmapCache.size() >= 6 || mBitmapCache.totalBytes >= 16 * 1024 * 1024) {
            int cacheExactIdx = -1;
            int cacheBestIdx = -1;
            int bestCacheBytes = Integer.MAX_VALUE;
            for (int i = 0; i < mBitmapCache.size(); i++) {
                int imgId = mBitmapCache.map.keyAt(i);
                if (isVisibleImageIdLocked(imgId)) {
                    continue;
                }
                BitmapEntry val = mBitmapCache.map.valueAt(i);
                if (val == null || val.lastDrawnFrame > safeMaxFrame) {
                    continue;
                }
                Bitmap bmp = val.bitmap;
                if (bmp == null || bmp.isRecycled() || !bmp.isMutable()
                        || bmp.getConfig() != Bitmap.Config.ARGB_8888
                        || isBitmapInLastDrawnLocked(bmp)) {
                    continue;
                }
                if (bmp.getWidth() == w && bmp.getHeight() == h) {
                    cacheExactIdx = i;
                    break;
                }
                int alloc = bmp.getAllocationByteCount();
                if (alloc > 0 && (long) alloc >= neededBytes && alloc < bestCacheBytes) {
                    cacheBestIdx = i;
                    bestCacheBytes = alloc;
                }
            }
            int scavengeIdx = (cacheExactIdx >= 0) ? cacheExactIdx : cacheBestIdx;
            if (scavengeIdx >= 0) {
                BitmapEntry removed = mBitmapCache.map.valueAt(scavengeIdx);
                mBitmapCache.map.removeAt(scavengeIdx);
                if (removed != null) {
                    mBitmapCache.totalBytes = Math.max(0, mBitmapCache.totalBytes - removed.bytes);
                    Bitmap bmp = removed.bitmap;
                    PooledBitmap pb = new PooledBitmap();
                    pb.bitmap = bmp;
                    pb.bytes = Math.max(0, removed.bytes);
                    pb.lastDrawnFrame = removed.lastDrawnFrame;
                    return pb;
                }
            }
        }
        return null;
    }

    private static final class PooledBitmap {
        Bitmap bitmap;
        int bytes;
        long lastDrawnFrame;
    }

    private static final class EncodedDecodeTask {
        final long rectKey;
        final int imageId;
        final long generation;
        final int w;
        final int h;
        final byte[] data;
        final int len;
        final long sessionEpoch;

        EncodedDecodeTask(long rectKey, int imageId, long generation, int w, int h,
                          byte[] data, int len, long sessionEpoch) {
            this.rectKey = rectKey;
            this.imageId = imageId;
            this.generation = generation;
            this.w = w;
            this.h = h;
            this.data = data;
            this.len = len;
            this.sessionEpoch = sessionEpoch;
        }
    }

    private static final class BitmapEntry {
        long generation;
        Bitmap bitmap;
        int bytes;
        long lastDrawnFrame;
    }

    private static final class BitmapCache {
        private static final int MAX_ENTRIES = 32;
        private static final int MAX_BYTES = 48 * 1024 * 1024;
        private int totalBytes = 0;
        private final SparseArray<BitmapEntry> map = new SparseArray<>(32);

        int size() {
            return map.size();
        }

        void clear() {
            map.clear();
            totalBytes = 0;
        }

        BitmapEntry get(int imageId) {
            return map.get(imageId);
        }

        void put(int imageId, long generation, Bitmap bmp, long curFrame, TerminalGraphicsRenderer owner) {
            int newBytes = Math.max(0, bmp.getAllocationByteCount());
            BitmapEntry prev = map.get(imageId);
            if (prev != null) {
                if (prev.bitmap != null && prev.bitmap != bmp) {
                    owner.offerToPoolLocked(prev.bitmap, prev.lastDrawnFrame);
                }
                totalBytes = Math.max(0, totalBytes - prev.bytes);
                prev.generation = generation;
                prev.bitmap = bmp;
                prev.bytes = newBytes;
                prev.lastDrawnFrame = curFrame;
                totalBytes += newBytes;
            } else {
                BitmapEntry entry = new BitmapEntry();
                entry.generation = generation;
                entry.bitmap = bmp;
                entry.bytes = newBytes;
                entry.lastDrawnFrame = curFrame;
                totalBytes += newBytes;
                map.put(imageId, entry);
            }
            while ((map.size() > MAX_ENTRIES || totalBytes > MAX_BYTES) && map.size() > 1) {
                int oldestIdx = -1;
                long oldestFrame = Long.MAX_VALUE;
                for (int i = 0; i < map.size(); i++) {
                    if (map.keyAt(i) == imageId) {
                        continue;
                    }
                    BitmapEntry e = map.valueAt(i);
                    long f = (e != null) ? e.lastDrawnFrame : 0L;
                    if (f < oldestFrame) {
                        oldestFrame = f;
                        oldestIdx = i;
                    }
                }
                if (oldestIdx < 0) {
                    break;
                }
                BitmapEntry removed = map.valueAt(oldestIdx);
                map.removeAt(oldestIdx);
                if (removed != null) {
                    totalBytes = Math.max(0, totalBytes - removed.bytes);
                    owner.offerToPoolLocked(removed.bitmap, removed.lastDrawnFrame);
                }
            }
        }
    }
}
