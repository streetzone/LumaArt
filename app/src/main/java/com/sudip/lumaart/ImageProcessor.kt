package com.sudip.lumaart

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.*
import kotlin.random.Random

object ImageProcessor {

    fun loadCorrectedBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        val origW = boundsOpts.outWidth; val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return null

        var sampleSize = 1
        while (origW / sampleSize > maxDim * 2 || origH / sampleSize > maxDim * 2) sampleSize *= 2
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inSampleSize = sampleSize; inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: return null

        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        val rotated = if (!matrix.isIdentity) Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also { if (it != raw) raw.recycle() } else raw
        val maxSide = max(rotated.width, rotated.height)
        return if (maxSide > maxDim) {
            val scale = maxDim.toFloat() / maxSide
            Bitmap.createScaledBitmap(rotated, (rotated.width * scale).roundToInt().coerceAtLeast(1), (rotated.height * scale).roundToInt().coerceAtLeast(1), true)
                .also { if (it != rotated) rotated.recycle() }
        } else rotated
    }

    fun fastBlurPublic(src: Bitmap, radius: Int): Bitmap = applyFastBlur(src, radius)

    fun applyEdits(
        source: Bitmap,
        state: EditState,
        aiMask: FloatArray? = null,
        aiMaskW: Int = 0,
        aiMaskH: Int = 0,
        faceBoxes: List<Rect> = emptyList(),
        blendBitmap: Bitmap? = null
    ): Bitmap {
        var bmp = if (state.aiMode != AiMode.OFF) {
            AiStudio.applyAiEffect(source, state.aiMode, state.aiStrength / 100f, aiMask, aiMaskW, aiMaskH, faceBoxes)
        } else source

        val geom = applyGeometry(bmp, state)
        bmp = if (state.filterIntensity < 100 && state.presetId != "original") {
            val fullGraded = applyColorGrading(geom, state)
            blendBitmaps(geom, fullGraded, state.filterIntensity / 100f)
        } else {
            applyColorGrading(geom, state)
        }

        if (!ToneCurveView.isIdentity(state.masterCurve) || !ToneCurveView.isIdentity(state.redCurve) ||
            !ToneCurveView.isIdentity(state.greenCurve) || !ToneCurveView.isIdentity(state.blueCurve)) {
            bmp = applyCurves(bmp, state)
        }

        if (state.hslSat.any { it.value != 0 } || state.splashMode != SplashMode.OFF) {
            bmp = applyHslAndSplash(bmp, state.hslSat, state.splashMode)
        }
        if (blendBitmap != null && state.blendOpacity > 0) {
            bmp = applyDoubleExposure(bmp, blendBitmap, state.blendMode, state.blendOpacity / 100f)
        }
        if (state.skinSmooth > 0) bmp = applySkinSmooth(bmp, state.skinSmooth / 100f)
        if (state.warmGlow > 0) bmp = applyWarmGlow(bmp, state.warmGlow / 100f)

        val totalSharp = (state.sharpness + state.clarityPop * 0.8f).roundToInt().coerceAtMost(100)
        if (totalSharp > 0) bmp = applySharpen(bmp, totalSharp / 100f)

        if (state.fxType != FxType.NONE && state.fxIntensity > 0) {
            bmp = applyFx(bmp, state.fxType, state.fxIntensity / 100f)
        }
        if (state.vignette > 0) bmp = applyVignette(bmp, state.vignette / 100f)
        if (state.grain > 0) bmp = applyGrain(bmp, state.grain / 100f)
        if (state.dateStamp) bmp = applyDateStamp(bmp)
        if (state.bgMode != BgMode.NONE || state.bgPadding > 0 || state.cornerRadius > 0) {
            bmp = applyBackgroundAndCorners(bmp, state)
        }
        return bmp
    }

    fun makeThumbnail(source: Bitmap, state: EditState): Bitmap {
        val small = Bitmap.createScaledBitmap(source, 112, 132, true)
        return applyEdits(small, state)
    }

    private fun applyCurves(src: Bitmap, state: EditState): Bitmap {
        val mLut = ToneCurveView.buildLut(state.masterCurve)
        val rLut = ToneCurveView.buildLut(state.redCurve)
        val gLut = ToneCurveView.buildLut(state.greenCurve)
        val bLut = ToneCurveView.buildLut(state.blueCurve)
        val w = src.width; val h = src.height
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val r = rLut[mLut[(c ushr 16) and 0xFF]]
            val g = gLut[mLut[(c ushr 8) and 0xFF]]
            val b = bLut[mLut[c and 0xFF]]
            px[i] = (c and -0x1000000) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applyDoubleExposure(base: Bitmap, overlay: Bitmap, mode: BlendModeOption, opacity: Float): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val r = centerCropRect(overlay.width, overlay.height, out.width, out.height)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            alpha = (opacity * 255).roundToInt().coerceIn(0, 255)
            xfermode = when (mode) {
                BlendModeOption.SCREEN -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                BlendModeOption.OVERLAY -> PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
                BlendModeOption.MULTIPLY -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                BlendModeOption.NORMAL -> null
            }
        }
        c.drawBitmap(overlay, r, Rect(0, 0, out.width, out.height), p)
        return out
    }

    private fun blendBitmaps(base: Bitmap, top: Bitmap, alpha: Float): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(top, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.alpha = (alpha * 255).roundToInt().coerceIn(0, 255)
        })
        return out
    }

    private fun applyGeometry(src: Bitmap, state: EditState): Bitmap {
        val matrix = Matrix()
        if (state.flipHorizontal || state.flipVertical) {
            matrix.postScale(if (state.flipHorizontal) -1f else 1f, if (state.flipVertical) -1f else 1f)
        }
        if (state.rotationDegrees != 0) matrix.postRotate(state.rotationDegrees.toFloat())
        val transformed = if (!matrix.isIdentity) Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true) else src.copy(Bitmap.Config.ARGB_8888, true)
        val targetRatio = state.aspectRatio.ratio
        if (targetRatio <= 0f || state.bgMode != BgMode.NONE) return transformed
        val w = transformed.width; val h = transformed.height
        val cur = w.toFloat() / h
        val cw = if (cur > targetRatio) (h * targetRatio).roundToInt().coerceIn(1, w) else w
        val ch = if (cur > targetRatio) h else (w / targetRatio).roundToInt().coerceIn(1, h)
        return Bitmap.createBitmap(transformed, (w - cw) / 2, (h - ch) / 2, cw, ch)
    }

    private fun applyColorGrading(src: Bitmap, state: EditState): Bitmap {
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        val expFactor = 2.0.pow((state.exposure + state.brightenFace * 0.45f) / 65.0).toFloat()
        val contrastFactor = ((state.contrast + 100f) / 100f).let { it * it }
        val satFactor = ((state.saturation + 100f) / 100f).coerceAtLeast(0f)
        val vibVal = state.vibrance / 100f
        val tempShift = state.warmth * 0.55f; val tintShift = state.tint * 0.45f
        val hiShift = state.highlights * 0.55f; val shShift = state.shadows * 0.65f
        val whiteShift = state.whites * 0.45f; val blackShift = state.blacks * 0.45f
        val fadeLift = state.fade * 0.42f
        for (i in px.indices) {
            val c = px[i]; val a = (c ushr 24) and 0xFF
            var r = ((c ushr 16) and 0xFF).toFloat() * expFactor
            var g = ((c ushr 8) and 0xFF).toFloat() * expFactor
            var b = (c and 0xFF).toFloat() * expFactor
            val luma = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            val shM = (1f - luma).coerceIn(0f, 1f).let { it * it }
            val hiM = luma.coerceIn(0f, 1f).let { it * it }
            val wM = ((luma - 0.65f) / 0.35f).coerceIn(0f, 1f)
            val bM = ((0.35f - luma) / 0.35f).coerceIn(0f, 1f)
            val delta = shM * shShift + hiM * hiShift + wM * whiteShift + bM * blackShift
            r += delta; g += delta; b += delta
            r = (r - 128f) * contrastFactor + 128f; g = (g - 128f) * contrastFactor + 128f; b = (b - 128f) * contrastFactor + 128f
            r += tempShift + tintShift * 0.35f; g -= tintShift * 0.65f; b -= tempShift - tintShift * 0.35f
            val gray = 0.299f * r + 0.587f * g + 0.114f * b
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            val curSat = if (mx > 0f) (mx - mn) / mx else 0f
            val totalSat = (satFactor + vibVal * (1f - curSat.coerceIn(0f, 1f))).coerceAtLeast(0f)
            r = gray + (r - gray) * totalSat; g = gray + (g - gray) * totalSat; b = gray + (b - gray) * totalSat
            if (fadeLift > 0f) { r = r * (1f - fadeLift / 255f) + fadeLift; g = g * (1f - fadeLift / 255f) + fadeLift; b = b * (1f - fadeLift / 255f) + fadeLift }
            px[i] = (a shl 24) or (r.roundToInt().coerceIn(0, 255) shl 16) or (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
        }
        out.setPixels(px, 0, w, 0, 0, w, h); return out
    }

    private fun applyHslAndSplash(src: Bitmap, hslSat: Map<HslChannel, Int>, splash: SplashMode): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        val hsv = FloatArray(3)
        for (i in px.indices) {
            val c = px[i]; val a = c and -0x1000000; Color.colorToHSV(c, hsv)
            val hue = hsv[0]; var sat = hsv[1]
            if (splash != SplashMode.OFF) {
                var diff = abs(hue - splash.hueCenter); if (diff > 180f) diff = 360f - diff
                sat = if (diff > 34f || sat < 0.14f) sat * 0.05f else (sat * 1.25f).coerceAtMost(1f)
            }
            for ((ch, adj) in hslSat) {
                if (adj == 0) continue
                var diff = abs(hue - ch.hueCenter); if (diff > 180f) diff = 360f - diff
                if (diff < 32f) sat = (sat + (adj / 100f) * (1f - diff / 32f) * 0.85f).coerceIn(0f, 1f)
            }
            hsv[1] = sat; px[i] = (Color.HSVToColor(hsv) and 0x00FFFFFF) or a
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applySkinSmooth(src: Bitmap, s: Float): Bitmap {
        val soft = applyFastBlur(src, 3); val out = src.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(soft, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = (s * 145).roundToInt().coerceIn(0, 180) })
        soft.recycle(); return out
    }

    private fun applyWarmGlow(src: Bitmap, s: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(out.width * 0.5f, out.height * 0.35f, max(out.width, out.height) * 0.72f,
                intArrayOf(Color.argb((s * 95).roundToInt(), 255, 200, 140), Color.TRANSPARENT), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        }); return out
    }

    private fun applySharpen(src: Bitmap, s: Float): Bitmap {
        val w = src.width; val h = src.height; val sp = IntArray(w * h); val op = IntArray(w * h)
        src.getPixels(sp, 0, w, 0, 0, w, h); System.arraycopy(sp, 0, op, 0, sp.size); val a = s * 0.32f
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x; val c = sp[i]; val n = sp[i - w]; val sv = sp[i + w]; val l = sp[i - 1]; val r = sp[i + 1]
                val cr = (c ushr 16) and 0xFF; val cg = (c ushr 8) and 0xFF; val cb = c and 0xFF
                op[i] = (c and -0x1000000) or
                    ((cr + (cr * 4 - ((n ushr 16) and 0xFF) - ((sv ushr 16) and 0xFF) - ((l ushr 16) and 0xFF) - ((r ushr 16) and 0xFF)) * a).roundToInt().coerceIn(0, 255) shl 16) or
                    ((cg + (cg * 4 - ((n ushr 8) and 0xFF) - ((sv ushr 8) and 0xFF) - ((l ushr 8) and 0xFF) - ((r ushr 8) and 0xFF)) * a).roundToInt().coerceIn(0, 255) shl 8) or
                    (cb + (cb * 4 - (n and 0xFF) - (sv and 0xFF) - (l and 0xFF) - (r and 0xFF)) * a).roundToInt().coerceIn(0, 255)
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(op, 0, w, 0, 0, w, h) }
    }

    private fun applyFx(src: Bitmap, fx: FxType, intensity: Float): Bitmap = when (fx) {
        FxType.NONE -> src
        FxType.LIGHT_LEAK -> applyLightLeak(src, intensity)
        FxType.GOD_RAYS -> applyGodRays(src, intensity)
        FxType.GOLDEN_GLOW -> applyWarmGlow(src, intensity)
        FxType.WARM_SUNSET -> applyWarmSunset(src, intensity)
        FxType.SOFT_HAZE -> applySoftHaze(src, intensity)
        FxType.STARLIGHT -> applyStarlight(src, intensity)
        FxType.VHS -> applyCrtScanlines(applyGlitch(src, intensity * 0.7f), intensity * 0.7f)
        FxType.HALFTONE -> applyHalftone(src, intensity)
        FxType.CRT -> applyCrtScanlines(src, intensity)
        FxType.CROSS_PROCESS -> applyCrossProcess(src, intensity)
        FxType.GLITCH -> applyGlitch(src, intensity)
        FxType.SEPIA -> applySepia(src, intensity)
        FxType.PRISM -> applyPrism(src, intensity)
        FxType.THERMAL -> applyThermal(src, intensity)
        FxType.NEON -> applyNeonGlow(src, intensity)
        FxType.CARTOON -> applyPosterize(src, (3 + (1f - intensity) * 4).roundToInt())
        FxType.SKETCH -> applySketch(src, intensity)
        FxType.DUOTONE -> applyDuotone(src, intensity)
        FxType.EMBOSS -> applyEmboss(src, intensity)
        FxType.PIXELATE -> applyPixelate(src, (4 + intensity * 22).roundToInt())
        FxType.INVERT -> applyInvert(src, intensity)
        FxType.SOFT_BLUR -> applyFastBlur(src, (2 + intensity * 12).roundToInt())
        FxType.FOCUS_BLUR -> applyFocusBlur(src, intensity)
    }

    private fun applyWarmSunset(src: Bitmap, i: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, out.height.toFloat(),
                intArrayOf(Color.argb((i * 150).roundToInt(), 255, 100, 60), Color.argb((i * 90).roundToInt(), 160, 50, 180)),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP); xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }); return out
    }

    private fun applyStarlight(src: Bitmap, i: Float): Bitmap {
        val out = applySoftHaze(src, i * 0.65f); val c = Canvas(out); val rng = Random(123)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 2f }
        for (k in 0 until (12 + i * 28).roundToInt()) {
            val sx = rng.nextFloat() * out.width; val sy = rng.nextFloat() * out.height
            val rad = min(out.width, out.height) * (0.012f + rng.nextFloat() * 0.018f) * i
            p.alpha = 110 + rng.nextInt(130)
            c.drawLine(sx - rad, sy, sx + rad, sy, p); c.drawLine(sx, sy - rad, sx, sy + rad, p)
        }; return out
    }

    private fun applyCrossProcess(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        for (k in px.indices) {
            val c = px[k]; val r = ((c ushr 16) and 0xFF).toFloat(); val g = ((c ushr 8) and 0xFF).toFloat(); val b = (c and 0xFF).toFloat()
            px[k] = (c and -0x1000000) or ((r + (min(255f, r * 1.15f + 12f) - r) * i).roundToInt().coerceIn(0, 255) shl 16) or
                ((g + (min(255f, g * 1.08f) - g) * i).roundToInt().coerceIn(0, 255) shl 8) or
                (b + (max(0f, b * 0.78f + 35f) - b) * i).roundToInt().coerceIn(0, 255)
        }; return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applyPrism(src: Bitmap, i: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = (i * 100).roundToInt(); xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        c.drawBitmap(src, out.width * 0.03f * i, 0f, p); c.drawBitmap(src, -out.width * 0.03f * i, out.height * 0.015f * i, p); return out
    }

    private fun applyThermal(src: Bitmap, intensity: Float): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]; val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF
            val l = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            val tr: Float; val tg: Float; val tb: Float
            when {
                l < 0.33f -> { val t = l / 0.33f; tr = 20 + t * 140; tg = t * 20; tb = 120 + t * 120 }
                l < 0.66f -> { val t = (l - 0.33f) / 0.33f; tr = 160 + t * 95; tg = 20 + t * 140; tb = 240 - t * 200 }
                else -> { val t = (l - 0.66f) / 0.34f; tr = 255f; tg = 160 + t * 95; tb = 40 + t * 180 }
            }
            px[i] = (c and -0x1000000) or ((r + (tr - r) * intensity).roundToInt().coerceIn(0, 255) shl 16) or
                ((g + (tg - g) * intensity).roundToInt().coerceIn(0, 255) shl 8) or (b + (tb - b) * intensity).roundToInt().coerceIn(0, 255)
        }; return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applyLightLeak(src: Bitmap, i: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out); val w = out.width.toFloat(); val h = out.height.toFloat()
        c.drawRect(0f, 0f, w, h, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w * 0.65f, h * 0.7f, intArrayOf(Color.argb((i * 190).roundToInt(), 255, 85, 35), Color.argb((i * 110).roundToInt(), 255, 195, 65), Color.TRANSPARENT), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP); xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        })
        c.drawRect(0f, 0f, w, h, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w * 0.92f, h * 0.85f, max(w, h) * 0.55f, intArrayOf(Color.argb((i * 150).roundToInt(), 255, 70, 150), Color.TRANSPARENT), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP); xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }); return out
    }

    private fun applyGodRays(src: Bitmap, i: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out); val w = out.width.toFloat(); val h = out.height.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        for (k in 0 until 6) {
            val sx = w * (0.1f + k * 0.16f); val rw = w * 0.11f
            p.shader = LinearGradient(sx, 0f, sx + w * 0.25f, h, intArrayOf(Color.argb((i * (80 + (k % 2) * 35)).roundToInt(), 255, 245, 210), Color.TRANSPARENT), floatArrayOf(0f, 0.88f), Shader.TileMode.CLAMP)
            c.drawPath(Path().apply { moveTo(sx, 0f); lineTo(sx + rw * 0.6f, 0f); lineTo(sx + w * 0.35f + rw, h); lineTo(sx + w * 0.12f, h); close() }, p)
        }; return out
    }

    private fun applySoftHaze(src: Bitmap, i: Float): Bitmap {
        val b = applyFastBlur(src, 8); val out = src.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(b, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = (i * 135).roundToInt(); xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) })
        b.recycle(); return out
    }

    private fun applyHalftone(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(out); c.drawColor(Color.parseColor("#0B1020"))
        val step = max(5, (min(w, h) / 55f * (0.7f + i * 0.8f)).roundToInt()); val dp = Paint(Paint.ANTI_ALIAS_FLAG); var y = step / 2
        while (y < h) { var x = step / 2; while (x < w) { val px = src.getPixel(x, y); val l = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f; dp.color = Color.rgb((210 + l * 45).roundToInt().coerceAtMost(255), (220 + l * 35).roundToInt().coerceAtMost(255), 255); c.drawCircle(x.toFloat(), y.toFloat(), (l * step * 0.58f).coerceAtLeast(0.5f), dp); x += step }; y += step }
        return out
    }

    private fun applyCrtScanlines(src: Bitmap, i: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out); val lp = Paint().apply { color = Color.argb((i * 130).roundToInt(), 0, 0, 0); strokeWidth = 2f }
        var y = 0; while (y < out.height) { c.drawLine(0f, y.toFloat(), out.width.toFloat(), y.toFloat(), lp); y += 6 }; return out
    }

    private fun applyFocusBlur(src: Bitmap, i: Float): Bitmap {
        val blur = applyFastBlur(src, (6 + i * 12).roundToInt()); val out = blur.copy(Bitmap.Config.ARGB_8888, true); val w = out.width.toFloat(); val h = out.height.toFloat()
        val mask = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawRect(0f, 0f, w, h, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(w * 0.5f, h * 0.44f, min(w, h) * (0.55f - i * 0.16f).coerceAtLeast(0.25f), intArrayOf(Color.WHITE, Color.WHITE, Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP) })
        val sharp = src.copy(Bitmap.Config.ARGB_8888, true); Canvas(sharp).drawBitmap(mask, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        Canvas(out).drawBitmap(sharp, 0f, 0f, null); mask.recycle(); sharp.recycle(); blur.recycle(); return out
    }

    private fun applyFastBlur(src: Bitmap, radius: Int): Bitmap {
        val f = (radius.coerceAtLeast(1) / 1.4f).coerceAtLeast(1.5f)
        val s = Bitmap.createScaledBitmap(src, (src.width / f).roundToInt().coerceAtLeast(6), (src.height / f).roundToInt().coerceAtLeast(6), true)
        return Bitmap.createScaledBitmap(s, src.width, src.height, true).also { s.recycle() }
    }

    private fun applyPixelate(src: Bitmap, blockSize: Int): Bitmap {
        val bs = blockSize.coerceAtLeast(2)
        val s = Bitmap.createScaledBitmap(src, (src.width / bs).coerceAtLeast(4), (src.height / bs).coerceAtLeast(4), false)
        return Bitmap.createScaledBitmap(s, src.width, src.height, false).also { s.recycle() }
    }

    private fun applyGlitch(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val sp = IntArray(w * h); val op = IntArray(w * h); src.getPixels(sp, 0, w, 0, 0, w, h)
        val sh = (w * 0.022f * i).roundToInt().coerceAtLeast(2)
        for (y in 0 until h) { val row = y * w; val wv = if ((y / 14) % 5 == 0) (sin(y * 0.1f) * sh).roundToInt() else 0; for (x in 0 until w) { val r = (sp[row + (x - sh + wv).coerceIn(0, w - 1)] ushr 16) and 0xFF; val g = (sp[row + (x + wv).coerceIn(0, w - 1)] ushr 8) and 0xFF; val b = sp[row + (x + sh + wv).coerceIn(0, w - 1)] and 0xFF; op[row + x] = (sp[row + x] and -0x1000000) or (r shl 16) or (g shl 8) or b } }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(op, 0, w, 0, 0, w, h) }
    }

    private fun applyNeonGlow(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val sp = IntArray(w * h); val op = IntArray(w * h); src.getPixels(sp, 0, w, 0, 0, w, h); val g = 1.4f + i * 2.4f
        for (y in 1 until h - 1) { val row = y * w; for (x in 1 until w - 1) { val idx = row + x; val c = sp[idx]; val r1 = sp[idx + 1]; val d1 = sp[idx + w]; val e = ((abs(((c ushr 16) and 0xFF) - ((r1 ushr 16) and 0xFF)) + abs(((c ushr 16) and 0xFF) - ((d1 ushr 16) and 0xFF)) + abs(((c ushr 8) and 0xFF) - ((r1 ushr 8) and 0xFF)) + abs(((c ushr 8) and 0xFF) - ((d1 ushr 8) and 0xFF)) + abs((c and 0xFF) - (r1 and 0xFF)) + abs((c and 0xFF) - (d1 and 0xFF))) * g * 0.45f).coerceIn(0f, 255f); op[idx] = (c and -0x1000000) or ((e * 0.72f + ((c ushr 16) and 0xFF) * 0.35f).roundToInt().coerceIn(0, 255) shl 16) or ((e * 0.35f + ((c ushr 8) and 0xFF) * 0.25f).roundToInt().coerceIn(0, 255) shl 8) or (e * 1.15f + (c and 0xFF) * 0.45f).roundToInt().coerceIn(0, 255) } }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(op, 0, w, 0, 0, w, h) }
    }

    private fun applyPosterize(src: Bitmap, lvl: Int): Bitmap {
        val st = 255f / (lvl.coerceIn(2, 8) - 1); val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) { val c = px[i]; px[i] = (c and -0x1000000) or ((((((c ushr 16) and 0xFF) / st).roundToInt()) * st).roundToInt().coerceIn(0, 255) shl 16) or ((((((c ushr 8) and 0xFF) / st).roundToInt()) * st).roundToInt().coerceIn(0, 255) shl 8) or (((((c and 0xFF) / st).roundToInt()) * st).roundToInt().coerceIn(0, 255)) }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applySketch(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); val op = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h); val sn = 1.5f + i * 3.0f
        for (y in 1 until h - 1) { val row = y * w; for (x in 1 until w - 1) { val idx = row + x; val c = px[idx]; val r1 = px[idx + 1]; val d1 = px[idx + w]; val g0 = (((c ushr 16) and 0xFF) + ((c ushr 8) and 0xFF) + (c and 0xFF)) / 3; val g1 = (((r1 ushr 16) and 0xFF) + ((r1 ushr 8) and 0xFF) + (r1 and 0xFF)) / 3; val g2 = (((d1 ushr 16) and 0xFF) + ((d1 ushr 8) and 0xFF) + (d1 and 0xFF)) / 3; val ink = (255 - (abs(g0 - g1) + abs(g0 - g2)) * sn).roundToInt().coerceIn(0, 255); op[idx] = (c and -0x1000000) or (ink shl 16) or (ink shl 8) or ink } }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(op, 0, w, 0, 0, w, h) }
    }

    private fun applySepia(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        for (k in px.indices) { val c = px[k]; val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF; px[k] = (c and -0x1000000) or ((r + ((0.393f * r + 0.769f * g + 0.189f * b).coerceIn(0f, 255f) - r) * i).roundToInt().coerceIn(0, 255) shl 16) or ((g + ((0.349f * r + 0.686f * g + 0.168f * b).coerceIn(0f, 255f) - g) * i).roundToInt().coerceIn(0, 255) shl 8) or (b + ((0.272f * r + 0.534f * g + 0.131f * b).coerceIn(0f, 255f) - b) * i).roundToInt().coerceIn(0, 255) }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applyInvert(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        for (k in px.indices) { val c = px[k]; val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF; px[k] = (c and -0x1000000) or ((r + (255 - 2 * r) * i).roundToInt().coerceIn(0, 255) shl 16) or ((g + (255 - 2 * g) * i).roundToInt().coerceIn(0, 255) shl 8) or (b + (255 - 2 * b) * i).roundToInt().coerceIn(0, 255) }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applyDuotone(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        for (k in px.indices) { val c = px[k]; val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF; val l = (0.299f * r + 0.587f * g + 0.114f * b) / 255f; px[k] = (c and -0x1000000) or ((r + ((59f + l * 192f) - r) * i).roundToInt().coerceIn(0, 255) shl 16) or ((g + ((7f + l * 184f) - g) * i).roundToInt().coerceIn(0, 255) shl 8) or (b + ((100f - l * 64f) - b) * i).roundToInt().coerceIn(0, 255) }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applyEmboss(src: Bitmap, i: Float): Bitmap {
        val w = src.width; val h = src.height; val sp = IntArray(w * h); val op = IntArray(w * h); src.getPixels(sp, 0, w, 0, 0, w, h)
        for (y in 1 until h - 1) { val row = y * w; for (x in 1 until w - 1) { val idx = row + x; val tl = sp[idx - w - 1]; val br = sp[idx + w + 1]; op[idx] = (sp[idx] and -0x1000000) or (((((br ushr 16) and 0xFF) - ((tl ushr 16) and 0xFF)) * i + 128).roundToInt().coerceIn(0, 255) shl 16) or (((((br ushr 8) and 0xFF) - ((tl ushr 8) and 0xFF)) * i + 128).roundToInt().coerceIn(0, 255) shl 8) or (((br and 0xFF) - (tl and 0xFF)) * i + 128).roundToInt().coerceIn(0, 255) } }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(op, 0, w, 0, 0, w, h) }
    }

    private fun applyVignette(src: Bitmap, s: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(out.width / 2f, out.height / 2f, max(out.width, out.height) * 0.72f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((s * 210).roundToInt(), 0, 0, 0)), floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP)
        }); return out
    }

    private fun applyGrain(src: Bitmap, s: Float): Bitmap {
        val w = src.width; val h = src.height; val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h); val rng = Random(42); val amp = (s * 40f).roundToInt()
        for (i in px.indices) { val c = px[i]; val n = rng.nextInt(-amp, amp + 1); px[i] = (c and -0x1000000) or ((((c ushr 16) and 0xFF) + n).coerceIn(0, 255) shl 16) or ((((c ushr 8) and 0xFF) + n).coerceIn(0, 255) shl 8) or ((c and 0xFF) + n).coerceIn(0, 255) }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun applyDateStamp(src: Bitmap): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out)
        val stamp = SimpleDateFormat("''yy  MM  dd", Locale.US).format(Date()); val sz = min(out.width, out.height) * 0.048f
        c.drawText(stamp, out.width - sz * 0.9f, out.height - sz * 0.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sz; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); color = Color.parseColor("#FF8A2B")
            setShadowLayer(sz * 0.35f, 0f, 0f, Color.parseColor("#FF3B00")); textAlign = Paint.Align.RIGHT
        }); return out
    }

    private fun applyBackgroundAndCorners(src: Bitmap, state: EditState): Bitmap {
        val ratio = if (state.aspectRatio.ratio > 0f) state.aspectRatio.ratio else src.width.toFloat() / src.height
        val cw = if (src.width.toFloat() / src.height > ratio) src.width else (src.height * ratio).roundToInt().coerceAtLeast(1)
        val ch = if (src.width.toFloat() / src.height > ratio) (src.width / ratio).roundToInt().coerceAtLeast(1) else src.height
        val pad = (min(cw, ch) * (state.bgPadding / 100f) * 0.45f).roundToInt()
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888); val canvas = Canvas(out)
        when (state.bgMode) {
            BgMode.BLUR_PHOTO -> { val b = applyFastBlur(src, 14); canvas.drawBitmap(b, centerCropRect(b.width, b.height, cw, ch), Rect(0, 0, cw, ch), Paint(Paint.ANTI_ALIAS_FLAG)); b.recycle() }
            BgMode.WHITE -> canvas.drawColor(Color.WHITE); BgMode.BLACK -> canvas.drawColor(Color.BLACK)
            BgMode.CREAM -> canvas.drawColor(Color.parseColor("#F5EFE6")); BgMode.LAVENDER -> canvas.drawColor(Color.parseColor("#DDD6FE"))
            BgMode.GRADIENT -> canvas.drawRect(0f, 0f, cw.toFloat(), ch.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, cw.toFloat(), ch.toFloat(), Color.parseColor("#FF6B6B"), Color.parseColor("#7C3AED"), Shader.TileMode.CLAMP) })
            BgMode.NONE -> {}
        }
        val sc = min((cw - pad * 2).coerceAtLeast(10).toFloat() / src.width, (ch - pad * 2).coerceAtLeast(10).toFloat() / src.height)
        val dw = src.width * sc; val dh = src.height * sc
        val dst = RectF((cw - dw) / 2f, (ch - dh) / 2f, (cw + dw) / 2f, (ch + dh) / 2f)
        canvas.save(); canvas.clipPath(Path().apply { addRoundRect(dst, min(dw, dh) * (state.cornerRadius / 100f) * 0.28f, min(dw, dh) * (state.cornerRadius / 100f) * 0.28f, Path.Direction.CW) })
        canvas.drawBitmap(src, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)); canvas.restore(); return out
    }

    private fun centerCropRect(sw: Int, sh: Int, dw: Int, dh: Int): Rect {
        val sr = sw.toFloat() / sh; val dr = dw.toFloat() / dh
        return if (sr > dr) { val nw = (sh * dr).roundToInt(); Rect((sw - nw) / 2, 0, (sw + nw) / 2, sh) }
        else { val nh = (sw / dr).roundToInt(); Rect(0, (sh - nh) / 2, sw, (sh + nh) / 2) }
    }

    fun renderOverlaysToBitmap(base: Bitmap, strokes: List<DrawStroke>, layers: List<OverlayLayer>): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true); val canvas = Canvas(out); val minDim = min(out.width, out.height).toFloat()
        for (s in strokes) {
            if (s.points.size < 2) continue
            val p = Path().apply { moveTo(s.points[0].first * out.width, s.points[0].second * out.height); for (i in 1 until s.points.size) lineTo(s.points[i].first * out.width, s.points[i].second * out.height) }
            canvas.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = s.color; alpha = s.alpha; strokeWidth = (s.strokeWidthNorm * minDim).coerceAtLeast(2f); if (s.isNeon) setShadowLayer(strokeWidth * 1.4f, 0f, 0f, s.color) })
        }
        val baseSize = minDim * 0.11f
        for (l in layers) {
            canvas.save(); canvas.translate(l.xNorm * out.width, l.yNorm * out.height); canvas.rotate(l.rotation); canvas.scale(l.scale, l.scale)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = if (l.isText) baseSize else baseSize * 1.35f; color = l.color; typeface = when (l.fontStyle) { 1 -> Typeface.create(Typeface.SERIF, Typeface.BOLD); 2 -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); else -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }; if (l.isText && l.bgColor == Color.TRANSPARENT) setShadowLayer(6f, 0f, 3f, Color.argb(170, 0, 0, 0)) }
            val fm = paint.fontMetrics; val tw = paint.measureText(l.text); val th = fm.descent - fm.ascent
            if (l.isText && l.bgColor != Color.TRANSPARENT) canvas.drawRoundRect(RectF(-tw / 2 - baseSize * 0.35f, -th / 2 - baseSize * 0.18f, tw / 2 + baseSize * 0.35f, th / 2 + baseSize * 0.18f), 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = l.bgColor })
            canvas.drawText(l.text, 0f, -(fm.ascent + fm.descent) / 2f, paint); canvas.restore()
        }
        return out
    }
}
