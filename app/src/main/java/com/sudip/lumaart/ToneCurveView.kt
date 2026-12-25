package com.sudip.lumaart

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

class ToneCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var points = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        set(value) { field = value.copyOf(); invalidate() }
    var lineColor: Int = Color.WHITE
        set(value) { field = value; linePaint.color = value; invalidate() }
    var onCurveChanged: ((FloatArray) -> Unit)? = null

    private var activeIdx = -1
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#14141D") }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A2A3B"); strokeWidth = 1.5f }
    private val diagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#40FFFFFF"); strokeWidth = 1.5f
        pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4.5f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B7F34D") }
    private val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 3f }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val pad = 18f
        val innerW = w - pad * 2; val innerH = h - pad * 2
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 18f, 18f, bgPaint)

        for (i in 1..3) {
            val gx = pad + innerW * (i / 4f)
            val gy = pad + innerH * (i / 4f)
            canvas.drawLine(gx, pad, gx, h - pad, gridPaint)
            canvas.drawLine(pad, gy, w - pad, gy, gridPaint)
        }
        canvas.drawLine(pad, h - pad, w - pad, pad, diagPaint)

        val path = Path()
        for (i in 0..4) {
            val px = pad + innerW * (i / 4f)
            val py = pad + innerH * (1f - points[i])
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        canvas.drawPath(path, linePaint)

        for (i in 0..4) {
            val px = pad + innerW * (i / 4f)
            val py = pad + innerH * (1f - points[i])
            canvas.drawCircle(px, py, 12f, dotPaint)
            canvas.drawCircle(px, py, 12f, dotStroke)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pad = 18f
        val innerW = (width - pad * 2).coerceAtLeast(1f)
        val innerH = (height - pad * 2).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var best = -1; var bestD = 75f
                for (i in 0..4) {
                    val px = pad + innerW * (i / 4f)
                    val py = pad + innerH * (1f - points[i])
                    val d = hypot((event.x - px).toDouble(), (event.y - py).toDouble()).toFloat()
                    if (d < bestD) { bestD = d; best = i }
                }
                activeIdx = best
                if (activeIdx >= 0) parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (activeIdx >= 0) {
                points[activeIdx] = (1f - (event.y - pad) / innerH).coerceIn(0f, 1f)
                invalidate()
                onCurveChanged?.invoke(points.copyOf())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeIdx = -1
                parent.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    companion object {
        fun buildLut(ctrl: FloatArray): IntArray {
            val lut = IntArray(256)
            for (x in 0..255) {
                val t = x / 255f
                val seg = (t * 4f).toInt().coerceIn(0, 3)
                val localT = (t * 4f) - seg
                val y = ctrl[seg] * (1f - localT) + ctrl[seg + 1] * localT
                lut[x] = (y * 255f).toInt().coerceIn(0, 255)
            }
            return lut
        }
        fun isIdentity(ctrl: FloatArray): Boolean {
            val def = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
            return ctrl.indices.all { kotlin.math.abs(ctrl[it] - def[it]) < 0.01f }
        }
    }
}
