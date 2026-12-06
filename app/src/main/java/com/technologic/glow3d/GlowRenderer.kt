package com.technologic.glow3d

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class GlowStyle(val glowColor: Int, val rimColor: Int, val glowStrength: Float) {
    NEON(Color.rgb(0, 229, 255), Color.rgb(255, 80, 240), 1.0f),
    GOLD(Color.rgb(255, 201, 74), Color.rgb(255, 244, 200), 1.0f),
    SOFT(Color.rgb(255, 255, 255), Color.rgb(255, 246, 225), 0.7f)
}

/**
 * Builds all layers once (background, glow, rim, enhanced person) and then
 * draws the 3D frame for any tilt (tx, ty in -1..1) and animation phase (0..1).
 */
class GlowRenderer(original: Bitmap, val foreground: Bitmap) {

    val width = original.width
    val height = original.height

    private val background: Bitmap
    val personEnhanced: Bitmap
    private val glowAlpha: Bitmap
    private val glowOffset = IntArray(2)
    private val rimAlpha: Bitmap
    private val rimOffset = IntArray(2)

    var style = GlowStyle.NEON
    var popOut = false

    private val matrix = Matrix()
    private val clipPath = Path()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }

    init {
        val size = max(width, height).toFloat()

        // --- background: soft blur, and the person's old place filled with a heavy blur
        val mild = blurApprox(original, 3)
        val heavy = blurApprox(original, 16)
        val holeOff = IntArray(2)
        val holeMask = foreground.extractAlpha(
            Paint().apply { maskFilter = BlurMaskFilter(size * 0.03f, BlurMaskFilter.Blur.NORMAL) },
            holeOff
        )
        val holeLayer = heavy.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(holeLayer).drawBitmap(
            holeMask, holeOff[0].toFloat(), holeOff[1].toFloat(),
            Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        )
        background = mild.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(background).drawBitmap(holeLayer, 0f, 0f, null)
        mild.recycle(); heavy.recycle(); holeLayer.recycle(); holeMask.recycle()

        // --- the person: brighter, more contrast, more color
        personEnhanced = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val cm = ColorMatrix().apply { setSaturation(1.18f) }
        val contrast = 1.12f
        val t = (1f - contrast) * 128f + 16f
        cm.postConcat(
            ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, t,
                    0f, contrast, 0f, 0f, t,
                    0f, 0f, contrast, 0f, t,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        Canvas(personEnhanced).drawBitmap(
            foreground, 0f, 0f,
            Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
        )

        // --- glow (wide) and rim light (tight)
        glowAlpha = foreground.extractAlpha(
            Paint().apply { maskFilter = BlurMaskFilter(size * 0.028f, BlurMaskFilter.Blur.NORMAL) },
            glowOffset
        )
        rimAlpha = foreground.extractAlpha(
            Paint().apply { maskFilter = BlurMaskFilter(max(2f, size * 0.006f), BlurMaskFilter.Blur.NORMAL) },
            rimOffset
        )

        val dim = ColorMatrix().apply { setScale(0.62f, 0.62f, 0.66f, 1f) }
        bgPaint.colorFilter = ColorMatrixColorFilter(dim)
    }

    /**
     * Draw one frame.
     * @param exportMode true = fill the whole canvas (no margin) for saved pictures/GIF.
     */
    fun draw(canvas: Canvas, vw: Float, vh: Float, tx: Float, ty: Float, phase: Float, exportMode: Boolean = false) {
        val baseFit = min(vw / width, vh / height)
        val fit = baseFit * when {
            popOut -> 0.80f
            exportMode -> 1.0f
            else -> 0.97f
        }
        val dw = width * fit
        val dh = height * fit
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        val frame = RectF(left, top, left + dw, top + dh)
        val shift = dw * 0.035f
        val cx = vw / 2f
        val cy = vh / 2f

        // 1) background (moves the opposite way, slightly zoomed so edges never show)
        canvas.save()
        val radius = if (popOut) dw * 0.045f else if (exportMode) 0f else dw * 0.025f
        clipPath.reset()
        clipPath.addRoundRect(frame, radius, radius, Path.Direction.CW)
        canvas.clipPath(clipPath)
        val bgScale = fit * 1.09f
        matrix.reset()
        matrix.postScale(bgScale, bgScale)
        matrix.postTranslate(cx - width * bgScale / 2f - tx * shift * 0.7f, cy - height * bgScale / 2f - ty * shift * 0.7f)
        canvas.drawBitmap(background, matrix, bgPaint)
        canvas.restore()

        if (popOut) {
            framePaint.color = Color.argb(230, 255, 255, 255)
            framePaint.strokeWidth = dw * 0.014f
            canvas.drawRoundRect(frame, radius, radius, framePaint)
        }

        // 2) person position (moves with the tilt, a bit bigger = closer)
        val fgScale = fit * (if (popOut) 1.13f else 1.035f)
        val fx = cx - width * fgScale / 2f + tx * shift
        val fy = cy - height * fgScale / 2f + ty * shift - (if (popOut) dh * 0.05f else 0f)

        // shadow
        glowPaint.color = Color.argb(120, 0, 0, 0)
        drawAlpha(canvas, glowAlpha, glowOffset, fgScale, fx + dw * 0.012f - tx * shift * 0.3f, fy + dw * 0.02f)

        // glow (pulsing)
        val pulse = 0.78f + 0.22f * sin((phase * 2.0 * PI).toFloat())
        glowPaint.color = withAlpha(style.glowColor, (235 * pulse * style.glowStrength).toInt())
        drawAlpha(canvas, glowAlpha, glowOffset, fgScale, fx, fy)
        drawAlpha(canvas, glowAlpha, glowOffset, fgScale, fx, fy)

        // rim light
        glowPaint.color = withAlpha(style.rimColor, 255)
        drawAlpha(canvas, rimAlpha, rimOffset, fgScale, fx, fy)

        // 3) the person + moving shine
        matrix.reset()
        matrix.postScale(fgScale, fgScale)
        matrix.postTranslate(fx, fy)
        val sweep = phase / 0.55f
        if (sweep in 0f..1f) {
            val layer = canvas.saveLayer(null, null)
            canvas.drawBitmap(personEnhanced, matrix, bitmapPaint)
            val pw = width * fgScale
            val ph = height * fgScale
            val band = pw * 0.35f
            val x0 = fx - band + (pw + band * 2f) * sweep
            shinePaint.shader = LinearGradient(
                x0 - band, fy, x0 + band, fy + ph * 0.25f,
                intArrayOf(Color.TRANSPARENT, Color.argb(120, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(fx, fy, fx + pw, fy + ph, shinePaint)
            canvas.restoreToCount(layer)
        } else {
            canvas.drawBitmap(personEnhanced, matrix, bitmapPaint)
        }
    }

    /** Render a picture (for saving / GIF). Size keeps the photo ratio, longest side = maxSide. */
    fun renderBitmap(maxSide: Int, tx: Float, ty: Float, phase: Float): Bitmap {
        val s = maxSide.toFloat() / max(width, height)
        val ow = max(1, (width * s).toInt())
        val oh = max(1, (height * s).toInt())
        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(10, 10, 18))
        draw(c, ow.toFloat(), oh.toFloat(), tx, ty, phase, exportMode = true)
        return out
    }

    private fun drawAlpha(canvas: Canvas, alpha: Bitmap, off: IntArray, scale: Float, x: Float, y: Float) {
        matrix.reset()
        matrix.postTranslate(off[0].toFloat(), off[1].toFloat())
        matrix.postScale(scale, scale)
        matrix.postTranslate(x, y)
        canvas.drawBitmap(alpha, matrix, glowPaint)
    }

    private fun withAlpha(color: Int, a: Int): Int =
        Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        /** Cheap blur: shrink in steps then grow back with filtering. */
        fun blurApprox(src: Bitmap, factor: Int): Bitmap {
            var cur = src
            var w = src.width
            var h = src.height
            val targetW = max(1, src.width / factor)
            val targetH = max(1, src.height / factor)
            while (w / 2 >= targetW && h / 2 >= targetH) {
                w /= 2; h /= 2
                val next = Bitmap.createScaledBitmap(cur, max(1, w), max(1, h), true)
                if (cur !== src) cur.recycle()
                cur = next
            }
            val up = Bitmap.createScaledBitmap(cur, src.width, src.height, true)
            if (cur !== src && cur !== up) cur.recycle()
            return if (up === src || !up.isMutable) up.copy(Bitmap.Config.ARGB_8888, true) else up
        }
    }
}
