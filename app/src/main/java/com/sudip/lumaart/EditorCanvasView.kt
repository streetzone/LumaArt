package com.sudip.lumaart

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.*

class EditorCanvasView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var originalBitmap: Bitmap? = null
    var displayBitmap: Bitmap? = null
        set(value) { field = value; computeImageRect(); invalidate() }

    var isSplitCompare: Boolean = false
        set(value) { field = value; invalidate() }
    var splitPosNorm: Float = 0.5f

    var isDrawMode: Boolean = false
    var isWarpMode: Boolean = false
    var brushColor: Int = Color.WHITE
    var brushSizePx: Float = 14f
    var brushAlpha: Int = 255
    var isNeonBrush: Boolean = false

    val strokes = mutableListOf<DrawStroke>()
    val layers = mutableListOf<OverlayLayer>()
    var selectedLayer: OverlayLayer? = null
        set(value) { field = value; onSelectionChanged?.invoke(value); invalidate() }

    var onSelectionChanged: ((OverlayLayer?) -> Unit)? = null
    var onStrokeFinished: (() -> Unit)? = null

    // Liquify mesh (8x8)
    private val meshW = 8; private val meshH = 8
    private val verts = FloatArray((meshW + 1) * (meshH + 1) * 2)
    private var meshInitialized = false
    private var hasWarp = false

    private val imageRect = RectF()
    private var currentStroke: DrawStroke? = null
    private var lastTouchX = 0f; private var lastTouchY = 0f
    private var isDraggingLayer = false
    private var lastAngle = 0f; private var isRotating = false

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val splitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B7F34D"); strokeWidth = 4f }
    private val handleIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B7F34D"); style = Paint.Style.STROKE; strokeWidth = 3f; pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f) }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val l = selectedLayer ?: return false
            if (isDrawMode || isSplitCompare || isWarpMode) return false
            l.scale = (l.scale * d.scaleFactor).coerceIn(0.35f, 4.5f); invalidate(); return true
        }
    })

    fun resetWarp() { hasWarp = false; meshInitialized = false; initMesh(); invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); computeImageRect() }

    private fun computeImageRect() {
        val bmp = displayBitmap ?: return
        if (width <= 0 || height <= 0) return
        val pad = 16f
        val aw = (width - pad * 2).coerceAtLeast(1f); val ah = (height - pad * 2).coerceAtLeast(1f)
        val br = bmp.width.toFloat() / bmp.height; val vr = aw / ah
        val dw = if (br > vr) aw else ah * br
        val dh = if (br > vr) aw / br else ah
        imageRect.set((width - dw) / 2f, (height - dh) / 2f, (width + dw) / 2f, (height + dh) / 2f)
        initMesh()
    }

    private fun initMesh() {
        if (imageRect.isEmpty) return
        var idx = 0
        for (y in 0..meshH) {
            for (x in 0..meshW) {
                verts[idx++] = imageRect.left + (x.toFloat() / meshW) * imageRect.width()
                verts[idx++] = imageRect.top + (y.toFloat() / meshH) * imageRect.height()
            }
        }
        meshInitialized = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = displayBitmap ?: return
        if (hasWarp && meshInitialized) {
            canvas.drawBitmapMesh(bmp, meshW, meshH, verts, 0, null, 0, bitmapPaint)
        } else {
            canvas.drawBitmap(bmp, null, imageRect, bitmapPaint)
        }

        if (isSplitCompare && originalBitmap != null) {
            val sx = imageRect.left + imageRect.width() * splitPosNorm
            canvas.save(); canvas.clipRect(imageRect.left, imageRect.top, sx, imageRect.bottom)
            canvas.drawBitmap(originalBitmap!!, null, imageRect, bitmapPaint); canvas.restore()
            canvas.drawLine(sx, imageRect.top, sx, imageRect.bottom, splitPaint)
            val cy = imageRect.centerY()
            canvas.drawCircle(sx, cy, 24f, splitPaint)
            canvas.drawLine(sx - 9f, cy, sx - 3f, cy - 6f, handleIconPaint)
            canvas.drawLine(sx - 9f, cy, sx - 3f, cy + 6f, handleIconPaint)
            canvas.drawLine(sx + 9f, cy, sx + 3f, cy - 6f, handleIconPaint)
            canvas.drawLine(sx + 9f, cy, sx + 3f, cy + 6f, handleIconPaint)
        }

        val minDim = min(imageRect.width(), imageRect.height())
        for (s in strokes) {
            if (s.points.size < 2) continue
            val path = Path().apply {
                moveTo(imageRect.left + s.points[0].first * imageRect.width(), imageRect.top + s.points[0].second * imageRect.height())
                for (i in 1 until s.points.size) lineTo(imageRect.left + s.points[i].first * imageRect.width(), imageRect.top + s.points[i].second * imageRect.height())
            }
            canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                color = s.color; alpha = s.alpha; strokeWidth = (s.strokeWidthNorm * minDim).coerceAtLeast(2f)
                if (s.isNeon) setShadowLayer(strokeWidth * 1.4f, 0f, 0f, s.color)
            })
        }

        val baseSize = minDim * 0.11f
        for (l in layers) {
            canvas.save()
            canvas.translate(imageRect.left + l.xNorm * imageRect.width(), imageRect.top + l.yNorm * imageRect.height())
            canvas.rotate(l.rotation); canvas.scale(l.scale, l.scale)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER; textSize = if (l.isText) baseSize else baseSize * 1.35f; color = l.color
                typeface = when (l.fontStyle) { 1 -> Typeface.create(Typeface.SERIF, Typeface.BOLD); 2 -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); else -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
                if (l.isText && l.bgColor == Color.TRANSPARENT) setShadowLayer(5f, 0f, 2f, Color.argb(170, 0, 0, 0))
            }
            val fm = paint.fontMetrics; val tw = paint.measureText(l.text); val th = fm.descent - fm.ascent
            if (l.isText && l.bgColor != Color.TRANSPARENT) canvas.drawRoundRect(RectF(-tw / 2 - baseSize * 0.35f, -th / 2 - baseSize * 0.18f, tw / 2 + baseSize * 0.35f, th / 2 + baseSize * 0.18f), 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = l.bgColor })
            canvas.drawText(l.text, 0f, -(fm.ascent + fm.descent) / 2f, paint)
            if (l == selectedLayer && !isDrawMode && !isSplitCompare && !isWarpMode) {
                val p = baseSize * 0.4f
                canvas.drawRoundRect(RectF(-tw / 2 - p, -th / 2 - p * 0.55f, tw / 2 + p, th / 2 + p * 0.55f), 12f, 12f, selPaint)
            }
            canvas.restore()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (displayBitmap == null || imageRect.isEmpty) return false

        if (isSplitCompare) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
                splitPosNorm = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0.05f, 0.95f)
                invalidate()
            }
            return true
        }

        if (isWarpMode) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastTouchX = event.x; lastTouchY = event.y }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastTouchX; val dy = event.y - lastTouchY
                    val radius = min(imageRect.width(), imageRect.height()) * 0.28f
                    var i = 0
                    while (i < verts.size) {
                        val vx = verts[i]; val vy = verts[i + 1]
                        val dist = hypot((vx - event.x).toDouble(), (vy - event.y).toDouble()).toFloat()
                        if (dist < radius) {
                            val pull = (1f - dist / radius) * 0.55f
                            verts[i] = vx + dx * pull
                            verts[i + 1] = vy + dy * pull
                            hasWarp = true
                        }
                        i += 2
                    }
                    lastTouchX = event.x; lastTouchY = event.y; invalidate()
                }
            }
            return true
        }

        if (isDrawMode) {
            val nx = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
            val ny = ((event.y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val s = DrawStroke(Path().apply { moveTo(event.x, event.y) }, brushColor, brushSizePx / min(imageRect.width(), imageRect.height()).coerceAtLeast(1f), brushAlpha, isNeonBrush)
                    s.points.add(nx to ny); currentStroke = s; strokes.add(s); invalidate()
                }
                MotionEvent.ACTION_MOVE -> currentStroke?.let { it.path.lineTo(event.x, event.y); it.points.add(nx to ny); invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { currentStroke = null; onStrokeFinished?.invoke() }
            }
            return true
        }

        scaleDetector.onTouchEvent(event)
        if (event.pointerCount == 2 && selectedLayer != null) {
            val angle = Math.toDegrees(atan2((event.getY(1) - event.getY(0)).toDouble(), (event.getX(1) - event.getX(0)).toDouble())).toFloat()
            when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> { lastAngle = angle; isRotating = true }
                MotionEvent.ACTION_MOVE -> if (isRotating) { selectedLayer?.let { it.rotation += angle - lastAngle }; lastAngle = angle; invalidate() }
                MotionEvent.ACTION_POINTER_UP -> isRotating = false
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastTouchX = event.x; lastTouchY = event.y; selectedLayer = findLayerAt(event.x, event.y); isDraggingLayer = selectedLayer != null }
            MotionEvent.ACTION_MOVE -> if (isDraggingLayer && !scaleDetector.isInProgress) {
                selectedLayer?.let {
                    it.xNorm = (it.xNorm + (event.x - lastTouchX) / imageRect.width()).coerceIn(0.05f, 0.95f)
                    it.yNorm = (it.yNorm + (event.y - lastTouchY) / imageRect.height()).coerceIn(0.05f, 0.95f)
                }
                lastTouchX = event.x; lastTouchY = event.y; invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { isDraggingLayer = false; isRotating = false }
        }
        return true
    }

    private fun findLayerAt(x: Float, y: Float): OverlayLayer? {
        val hitR = min(imageRect.width(), imageRect.height()) * 0.14f
        for (i in layers.indices.reversed()) {
            val l = layers[i]
            val lx = imageRect.left + l.xNorm * imageRect.width()
            val ly = imageRect.top + l.yNorm * imageRect.height()
            if (hypot((x - lx).toDouble(), (y - ly).toDouble()) <= hitR * max(0.8f, l.scale)) return l
        }
        return null
    }
}
