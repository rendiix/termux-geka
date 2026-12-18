package com.termux.app.terminal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import androidx.core.view.isVisible
import kotlin.math.max

/**
 * Full-viewport background picture layer placed behind [com.termux.app.terminal.split.TerminalSplitContainerView]
 * so the portrait/landscape wallpaper renders once across the entire terminal canvas instead of repeating per pane.
 */
class TerminalBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    fun interface OnAspectOrientationChangedListener {
        fun onAspectOrientationChanged(isLandscape: Boolean)
    }

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val marginScrimPaint = Paint().apply { style = Paint.Style.FILL }
    private val drawMatrix = Matrix()
    private val terminalContentRect = Rect()
    private var scrimAreaBottom: Int = 0

    private var bitmap: Bitmap? = null
    private var matrixDirty: Boolean = true
    private var hasMarginScrim: Boolean = false
    private var lastIsLandscapeAspect: Boolean? = null
    private var aspectListener: OnAspectOrientationChangedListener? = null

    fun setOnAspectOrientationChangedListener(listener: OnAspectOrientationChangedListener?) {
        aspectListener = listener
    }

    fun setBackgroundBitmap(newBitmap: Bitmap?) {
        val validBitmap = if (newBitmap != null && !newBitmap.isRecycled) newBitmap else null
        if (bitmap === validBitmap) {
            isVisible = validBitmap != null
            return
        }
        bitmap = validBitmap
        matrixDirty = true
        isVisible = validBitmap != null
        invalidate()
    }

    fun getBackgroundBitmap(): Bitmap? = bitmap

    fun clearBitmap() {
        bitmap = null
        matrixDirty = true
        isVisible = false
        invalidate()
    }

    /**
     * Tints only the outer margin strips around [contentRect] (e.g., the 3dp horizontal margin
     * outside `TerminalSplitContainerView`) with the same semi-transparent terminal background
     * color so there is neither an untinted edge strip nor double-blending behind terminal views.
     */
    fun setOuterMarginScrim(
        color: Int,
        contentLeft: Int,
        contentTop: Int,
        contentRight: Int,
        contentBottom: Int,
        areaBottom: Int = contentBottom
    ) {
        val alpha = Color.alpha(color)
        val newHasScrim = alpha > 0 && contentRight > contentLeft && contentBottom > contentTop
        val changed = hasMarginScrim != newHasScrim
            || marginScrimPaint.color != color
            || terminalContentRect.left != contentLeft
            || terminalContentRect.top != contentTop
            || terminalContentRect.right != contentRight
            || terminalContentRect.bottom != contentBottom
            || scrimAreaBottom != areaBottom
        hasMarginScrim = newHasScrim
        marginScrimPaint.color = color
        terminalContentRect.set(contentLeft, contentTop, contentRight, contentBottom)
        scrimAreaBottom = areaBottom
        if (changed && isVisible) {
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        matrixDirty = true
        if (w > 0 && h > 0) {
            val isLandscape = w > h
            val prev = lastIsLandscapeAspect
            lastIsLandscapeAspect = isLandscape
            if (prev != null && prev != isLandscape) {
                aspectListener?.onAspectOrientationChanged(isLandscape)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (bmp.isRecycled) return
        val vw = width
        val vh = height
        if (vw <= 0 || vh <= 0) return

        if (matrixDirty) {
            computeCenterCropMatrix(bmp.width, bmp.height, vw, vh, drawMatrix)
            matrixDirty = false
        }

        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)

        if (hasMarginScrim) {
            val left = terminalContentRect.left.coerceIn(0, vw)
            val top = terminalContentRect.top.coerceIn(0, vh)
            val right = terminalContentRect.right.coerceIn(left, vw)
            val bottom = terminalContentRect.bottom.coerceIn(top, vh)
            val maxBottom = scrimAreaBottom.coerceIn(bottom, vh)
            if (left > 0) {
                canvas.drawRect(0f, top.toFloat(), left.toFloat(), bottom.toFloat(), marginScrimPaint)
            }
            if (right < vw) {
                canvas.drawRect(right.toFloat(), top.toFloat(), vw.toFloat(), bottom.toFloat(), marginScrimPaint)
            }
            if (top > 0) {
                canvas.drawRect(0f, 0f, vw.toFloat(), top.toFloat(), marginScrimPaint)
            }
            if (bottom < maxBottom) {
                canvas.drawRect(0f, bottom.toFloat(), vw.toFloat(), maxBottom.toFloat(), marginScrimPaint)
            }
        }
    }

    companion object {
        @JvmStatic
        fun computeCenterCropMatrix(
            bitmapWidth: Int,
            bitmapHeight: Int,
            viewWidth: Int,
            viewHeight: Int,
            outMatrix: Matrix
        ) {
            outMatrix.reset()
            if (bitmapWidth <= 0 || bitmapHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return
            val scaleX = viewWidth.toFloat() / bitmapWidth.toFloat()
            val scaleY = viewHeight.toFloat() / bitmapHeight.toFloat()
            val scale = max(scaleX, scaleY)
            val dx = (viewWidth - bitmapWidth * scale) * 0.5f
            val dy = (viewHeight - bitmapHeight * scale) * 0.5f
            outMatrix.setScale(scale, scale)
            outMatrix.postTranslate(dx, dy)
        }
    }
}
