package com.sudip.lumaart

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

class HistogramView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val bins = 64
    private val rHist = IntArray(bins); private val gHist = IntArray(bins); private val bHist = IntArray(bins)
    private var maxCount = 1
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 12, 12, 18) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.argb(110, 183, 243, 77) }
    private val rPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 255, 77, 79) }
    private val gPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 183, 243, 77) }
    private val bPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 56, 189, 248) }

    fun updateFromBitmap(bitmap: Bitmap) {
        rHist.fill(0); gHist.fill(0); bHist.fill(0)
        val step = maxOf(1, (bitmap.width * bitmap.height) / 5000)
        val px = IntArray(bitmap.width * bitmap.height); bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var i = 0; while (i < px.size) { val c = px[i]; rHist[(((c ushr 16) and 0xFF) * (bins - 1)) / 255]++; gHist[(((c ushr 8) and 0xFF) * (bins - 1)) / 255]++; bHist[((c and 0xFF) * (bins - 1)) / 255]++; i += step }
        maxCount = 1; for (k in 0 until bins) maxCount = maxOf(maxCount, rHist[k], gHist[k], bHist[k]); invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, 12f, 12f, bgPaint); canvas.drawRoundRect(rect, 12f, 12f, borderPaint)
        drawCh(canvas, rHist, rPaint); drawCh(canvas, gHist, gPaint); drawCh(canvas, bHist, bPaint)
    }

    private fun drawCh(canvas: Canvas, hist: IntArray, p: Paint) {
        val path = Path(); val w = width.toFloat() - 8f; val h = height.toFloat() - 8f
        path.moveTo(4f, height - 4f)
        for (i in 0 until bins) path.lineTo(4f + (i.toFloat() / (bins - 1)) * w, height - 4f - (hist[i].toFloat() / maxCount) * h)
        path.lineTo(width - 4f, height - 4f); path.close(); canvas.drawPath(path, p)
    }
}
