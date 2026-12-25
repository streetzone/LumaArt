package com.sudip.lumaart

import android.graphics.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlin.math.max
import kotlin.math.roundToInt

data class AiAnalysisResult(
    val maskAlpha: FloatArray?,   // length = maskW * maskH (0..1 person confidence)
    val maskW: Int,
    val maskH: Int,
    val faceBoxes: List<Rect>
)

object AiStudio {

    fun runSegmentation(bitmap: Bitmap, onDone: (FloatArray?, Int, Int) -> Unit) {
        try {
            val opts = SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
            val segmenter = Segmentation.getClient(opts)
            segmenter.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { mask ->
                    val buf = mask.buffer
                    buf.rewind()
                    val mw = mask.width
                    val mh = mask.height
                    val arr = FloatArray(mw * mh)
                    for (i in arr.indices) {
                        arr[i] = if (buf.hasRemaining()) buf.float else 0f
                    }
                    segmenter.close()
                    onDone(arr, mw, mh)
                }
                .addOnFailureListener {
                    segmenter.close()
                    onDone(null, 0, 0)
                }
        } catch (_: Exception) {
            onDone(null, 0, 0)
        }
    }

    fun detectFaces(bitmap: Bitmap, onDone: (List<Rect>) -> Unit) {
        try {
            val opts = FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .build()
            val detector = FaceDetection.getClient(opts)
            detector.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { faces ->
                    val boxes = faces.map { Rect(it.boundingBox) }
                    detector.close()
                    onDone(boxes)
                }
                .addOnFailureListener {
                    detector.close()
                    onDone(emptyList())
                }
        } catch (_: Exception) {
            onDone(emptyList())
        }
    }

    fun applyAiEffect(
        src: Bitmap,
        mode: AiMode,
        strength: Float,
        maskAlpha: FloatArray?,
        maskW: Int,
        maskH: Int,
        faceBoxes: List<Rect>
    ): Bitmap {
        if (mode == AiMode.OFF) return src

        if (mode == AiMode.FACE_RETOUCH) {
            if (faceBoxes.isEmpty()) return src
            val out = src.copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(out)
            val soft = ImageProcessor.fastBlurPublic(src, 4)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                alpha = (strength * 155).roundToInt().coerceIn(0, 190)
            }
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            for (box in faceBoxes) {
                val clip = Path().apply {
                    addOval(RectF(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat()), Path.Direction.CW)
                }
                canvas.save()
                canvas.clipPath(clip)
                canvas.drawBitmap(soft, 0f, 0f, paint)
                glowPaint.shader = RadialGradient(
                    box.exactCenterX(), box.exactCenterY(), max(box.width(), box.height()) * 0.65f,
                    intArrayOf(Color.argb((strength * 75).roundToInt(), 255, 232, 210), Color.TRANSPARENT),
                    floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
                )
                canvas.drawRect(RectF(box), glowPaint)
                canvas.restore()
            }
            soft.recycle()
            return out
        }

        if (maskAlpha == null || maskW <= 0 || maskH <= 0) return src
        val w = src.width; val h = src.height
        val srcPx = IntArray(w * h); src.getPixels(srcPx, 0, w, 0, 0, w, h)

        val bgBitmap: Bitmap = when (mode) {
            AiMode.BOKEH -> ImageProcessor.fastBlurPublic(src, (4 + strength * 16).roundToInt())
            AiMode.BG_WHITE -> Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            AiMode.BG_DARK -> Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.parseColor("#0C0C14")) }
            AiMode.BG_GRADIENT -> Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                Canvas(bmp).drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                    shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                        Color.parseColor("#FF6B6B"), Color.parseColor("#6D28D9"), Shader.TileMode.CLAMP)
                })
            }
            else -> src.copy(Bitmap.Config.ARGB_8888, true)
        }
        val bgPx = IntArray(w * h); bgBitmap.getPixels(bgPx, 0, w, 0, 0, w, h)
        if (bgBitmap != src) bgBitmap.recycle()

        val outlineColor = when (mode) {
            AiMode.WHITE_OUTLINE -> Color.WHITE
            AiMode.LIME_OUTLINE -> Color.parseColor("#B7F34D")
            else -> Color.TRANSPARENT
        }
        val drawOutline = outlineColor != Color.TRANSPARENT
        val thick = (max(4, (max(w, h) * 0.008f * (0.5f + strength)).roundToInt()))

        val outPx = IntArray(w * h)
        for (y in 0 until h) {
            val my = ((y.toFloat() / h) * maskH).toInt().coerceIn(0, maskH - 1)
            for (x in 0 until w) {
                val mx = ((x.toFloat() / w) * maskW).toInt().coerceIn(0, maskW - 1)
                val conf = maskAlpha[my * maskW + mx]
                val idx = y * w + x
                if (conf > 0.55f) {
                    val blend = ((conf - 0.55f) / 0.35f).coerceIn(0f, 1f)
                    val fc = srcPx[idx]; val bc = bgPx[idx]
                    val r = (Color.red(bc) + (Color.red(fc) - Color.red(bc)) * blend).roundToInt()
                    val g = (Color.green(bc) + (Color.green(fc) - Color.green(bc)) * blend).roundToInt()
                    val b = (Color.blue(bc) + (Color.blue(fc) - Color.blue(bc)) * blend).roundToInt()
                    outPx[idx] = Color.rgb(r, g, b)
                } else if (drawOutline && isNearSubject(maskAlpha, maskW, maskH, x, y, w, h, thick)) {
                    outPx[idx] = outlineColor
                } else {
                    outPx[idx] = bgPx[idx]
                }
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(outPx, 0, w, 0, 0, w, h) }
    }

    private fun isNearSubject(
        mask: FloatArray, mw: Int, mh: Int,
        x: Int, y: Int, w: Int, h: Int, r: Int
    ): Boolean {
        val offsets = arrayOf(intArrayOf(r, 0), intArrayOf(-r, 0), intArrayOf(0, r), intArrayOf(0, -r), intArrayOf(r, r), intArrayOf(-r, -r), intArrayOf(r, -r), intArrayOf(-r, r))
        for (o in offsets) {
            val sx = (x + o[0]).coerceIn(0, w - 1)
            val sy = (y + o[1]).coerceIn(0, h - 1)
            val mx = ((sx.toFloat() / w) * mw).toInt().coerceIn(0, mw - 1)
            val my = ((sy.toFloat() / h) * mh).toInt().coerceIn(0, mh - 1)
            if (mask[my * mw + mx] > 0.6f) return true
        }
        return false
    }
}
