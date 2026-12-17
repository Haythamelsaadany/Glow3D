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
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Glow color styles. colorsAt() fills [glow, rim] for an animation phase 0..1. */
enum class GlowStyle(val label: String) {
    NEON("💎 نيون"),
    GOLD("👑 ذهبي"),
    SOFT("☁️ ناعم"),
    ZAMALEK("🤍❤️ زملكاوي"),
    PHARAOH("🏺 فرعوني"),
    RAINBOW("🌈 قوس قزح"),
    FIRE("🔥 نار"),
    ICE("❄️ ثلج"),
    CUSTOM("🎨 لونك");

    fun colorsAt(phase: Float, customHue: Float, out: IntArray) {
        when (this) {
            NEON -> { out[0] = Color.rgb(0, 229, 255); out[1] = Color.rgb(255, 80, 240) }
            GOLD -> { out[0] = Color.rgb(255, 201, 74); out[1] = Color.rgb(255, 244, 200) }
            SOFT -> { out[0] = Color.rgb(255, 255, 255); out[1] = Color.rgb(255, 246, 225) }
            ZAMALEK -> { out[0] = Color.rgb(255, 255, 255); out[1] = Color.rgb(230, 20, 40) }
            PHARAOH -> { out[0] = Color.rgb(40, 90, 255); out[1] = Color.rgb(255, 200, 60) }
            RAINBOW -> {
                out[0] = Color.HSVToColor(floatArrayOf((phase * 360f) % 360f, 0.9f, 1f))
                out[1] = Color.HSVToColor(floatArrayOf((phase * 360f + 150f) % 360f, 0.7f, 1f))
            }
            FIRE -> {
                val f = 0.5f + 0.5f * sin((phase * 2.0 * PI * 5.0).toFloat())
                out[0] = Color.rgb(255, (70 + 60 * f).toInt(), 0)
                out[1] = Color.rgb(255, 225, (60 + 80 * f).toInt())
            }
            ICE -> { out[0] = Color.rgb(120, 215, 255); out[1] = Color.rgb(235, 250, 255) }
            CUSTOM -> {
                out[0] = Color.HSVToColor(floatArrayOf(customHue, 0.85f, 1f))
                out[1] = Color.HSVToColor(floatArrayOf(customHue, 0.3f, 1f))
            }
        }
    }

    /** Glow strength multiplier (soft styles are lighter, fire flickers). */
    fun strengthAt(phase: Float): Float = when (this) {
        SOFT -> 0.7f
        FIRE -> 0.85f + 0.15f * sin((phase * 2.0 * PI * 7.0).toFloat())
        else -> 1f
    }
}

enum class ParticleType(val label: String) {
    NONE("بدون"),
    SPARKLES("✨ نجوم"),
    DUST("💫 غبار ضوء"),
    HEARTS("❤️ قلوب")
}

/** All the user's choices. */
class EffectSettings {
    var style = GlowStyle.NEON
    var customHue = 190f
    var intensity = 0.8f   // 0 .. 1.5
    var halo = 0.35f       // 0 .. 1
    var depth = 1f         // 0 .. 2
    var bgBright = 0.88f   // 0.15 .. 1
    var popOut = false
    var particles = ParticleType.NONE
    var backdrop: Bitmap? = null   // replaces the photo background when set

    // photo adjustments (tab "تعديل")
    var brightness = 0f    // -0.4 .. 0.4
    var contrast = 1f      // 0.6 .. 1.6
    var saturation = 1f    // 0 .. 2
    var warmth = 0f        // -1 .. 1 (blue .. orange)
    var bgBlur = 0f        // 0 .. 1 (portrait-mode background blur)
    var vignette = 0f      // 0 .. 1 (dark corners)

    fun resetAdjustments() {
        brightness = 0f; contrast = 1f; saturation = 1f; warmth = 0f; bgBlur = 0f; vignette = 0f
        bgBright = 0.88f
    }
}

/**
 * Builds all layers once (background, glow, rim, enhanced person) and then
 * draws the 3D frame for any tilt (tx, ty in -1..1) and animation phase (0..1).
 * Everything that depends on phase loops perfectly at phase 0 = 1.
 */
class GlowRenderer(original: Bitmap, val foreground: Bitmap, val settings: EffectSettings) {

    val width = original.width
    val height = original.height

    private val background: Bitmap
    val personEnhanced: Bitmap
    private val glowAlpha: Bitmap
    private val glowOffset = IntArray(2)
    private val rimAlpha: Bitmap
    private val rimOffset = IntArray(2)

    /** Person bounds in image pixels. */
    val personBox = RectF()
    private val edgePoints: FloatArray   // x0,y0,x1,y1...

    private val matrix = Matrix()
    private val clipPath = Path()
    private val colors = IntArray(2)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var bgPaintBright = -1f
    private val filterKey = FloatArray(6) { Float.NaN }
    private val bgSoftPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var backgroundSoft: Bitmap? = null
    private var backdropSoft: Bitmap? = null
    private var backdropSoftFor: Bitmap? = null
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }
    private val sparklePath = Path().apply {
        moveTo(0f, -1f); quadTo(0.12f, -0.12f, 1f, 0f); quadTo(0.12f, 0.12f, 0f, 1f)
        quadTo(-0.12f, 0.12f, -1f, 0f); quadTo(-0.12f, -0.12f, 0f, -1f); close()
    }
    private val heartPath = Path().apply {
        moveTo(0f, 0.9f)
        cubicTo(-1.2f, 0.1f, -0.9f, -1.0f, 0f, -0.35f)
        cubicTo(0.9f, -1.0f, 1.2f, 0.1f, 0f, 0.9f)
        close()
    }

    init {
        val size = max(width, height).toFloat()

        // --- background: full sharpness, and the person's old place filled with a heavy blur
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
        background = original.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(background).drawBitmap(holeLayer, 0f, 0f, null)
        heavy.recycle(); holeLayer.recycle(); holeMask.recycle()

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
        sharpen(personEnhanced, 0.7f)

        // --- glow (wide) and rim light (tight)
        glowAlpha = foreground.extractAlpha(
            Paint().apply { maskFilter = BlurMaskFilter(size * 0.028f, BlurMaskFilter.Blur.NORMAL) },
            glowOffset
        )
        rimAlpha = foreground.extractAlpha(
            Paint().apply { maskFilter = BlurMaskFilter(max(2f, size * 0.006f), BlurMaskFilter.Blur.NORMAL) },
            rimOffset
        )

        edgePoints = findEdges(foreground, personBox)
    }

    /** Where and how big the person is drawn: [scale, x, y]. */
    fun personTransform(vw: Float, vh: Float, tx: Float, ty: Float, exportMode: Boolean): FloatArray {
        val fit = fitScale(vw, vh, exportMode)
        val dw = width * fit
        val dh = height * fit
        val shift = dw * 0.035f * settings.depth
        val fgScale = fit * (if (settings.popOut) 1.13f else 1.035f)
        val fx = vw / 2f - width * fgScale / 2f + tx * shift
        val fy = vh / 2f - height * fgScale / 2f + ty * shift - (if (settings.popOut) dh * 0.05f else 0f)
        return floatArrayOf(fgScale, fx, fy)
    }

    /** true = fill the whole screen (crop the photo), used by the wallpaper. */
    var cover = false

    private fun fitScale(vw: Float, vh: Float, exportMode: Boolean): Float {
        val baseFit = if (cover) max(vw / width, vh / height) else min(vw / width, vh / height)
        return baseFit * when {
            settings.popOut -> 0.80f
            exportMode -> 1.0f
            else -> 0.97f
        }
    }

    /**
     * Draw one frame.
     * @param exportMode true = fill the whole canvas (no margin) for saved pictures/GIF/video.
     * @param underPerson optional extra drawing between the background and the person (e.g. a clock).
     */
    fun draw(
        canvas: Canvas, vw: Float, vh: Float, tx: Float, ty: Float, phase: Float,
        exportMode: Boolean = false,
        underPerson: ((Canvas, RectF) -> Unit)? = null
    ): Unit = synchronized(this) {
        val s = settings
        val fit = fitScale(vw, vh, exportMode)
        val dw = width * fit
        val dh = height * fit
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        val frame = RectF(left, top, left + dw, top + dh)
        val shift = dw * 0.035f * s.depth
        val cx = vw / 2f
        val cy = vh / 2f

        updateFilters(s)

        // 1) background (moves the opposite way, slightly zoomed so edges never show)
        canvas.save()
        val radius = if (s.popOut) dw * 0.045f else if (exportMode) 0f else dw * 0.025f
        clipPath.reset()
        clipPath.addRoundRect(frame, radius, radius, Path.Direction.CW)
        canvas.clipPath(clipPath)
        val bgShiftX = -tx * shift * 0.7f
        val bgShiftY = -ty * shift * 0.7f
        val backdrop = s.backdrop
        matrix.reset()
        if (backdrop != null && !backdrop.isRecycled) {
            // cover the frame (center crop) + 9% margin for the movement
            val sc = max(dw / backdrop.width, dh / backdrop.height) * 1.09f
            matrix.postScale(sc, sc)
            matrix.postTranslate(cx - backdrop.width * sc / 2f + bgShiftX, cy - backdrop.height * sc / 2f + bgShiftY)
            canvas.drawBitmap(backdrop, matrix, bgPaint)
            if (s.bgBlur > 0.01f) {
                val soft = softBackdrop(backdrop)
                bgSoftPaint.alpha = (255 * s.bgBlur).toInt().coerceIn(0, 255)
                canvas.drawBitmap(soft, matrix, bgSoftPaint)
            }
        } else {
            val bgScale = fit * 1.09f
            matrix.postScale(bgScale, bgScale)
            matrix.postTranslate(cx - width * bgScale / 2f + bgShiftX, cy - height * bgScale / 2f + bgShiftY)
            canvas.drawBitmap(background, matrix, bgPaint)
            if (s.bgBlur > 0.01f) {
                val soft = backgroundSoft ?: blurApprox(background, 12).also { backgroundSoft = it }
                bgSoftPaint.alpha = (255 * s.bgBlur).toInt().coerceIn(0, 255)
                canvas.drawBitmap(soft, matrix, bgSoftPaint)
            }
        }
        underPerson?.invoke(canvas, frame)
        canvas.restore()

        if (s.popOut) {
            framePaint.color = Color.argb(230, 255, 255, 255)
            framePaint.strokeWidth = dw * 0.014f
            canvas.drawRoundRect(frame, radius, radius, framePaint)
        }

        // 2) person position (moves with the tilt, a bit bigger = closer)
        val tr = personTransform(vw, vh, tx, ty, exportMode)
        val fgScale = tr[0]
        val fx = tr[1]
        val fy = tr[2]

        s.style.colorsAt(phase, s.customHue, colors)
        val strength = s.intensity * s.style.strengthAt(phase)
        val haloK = 1f + s.halo * 0.10f

        // shadow
        glowPaint.color = Color.argb(110, 0, 0, 0)
        drawAlpha(canvas, glowAlpha, glowOffset, fgScale, fx + dw * 0.012f - tx * shift * 0.3f, fy + dw * 0.02f, haloK)

        // glow (pulsing)
        val pulse = 0.78f + 0.22f * sin((phase * 2.0 * PI).toFloat())
        val glowA = 235f * pulse * strength
        if (glowA > 2f) {
            glowPaint.color = withAlpha(colors[0], min(255f, glowA).toInt())
            drawAlpha(canvas, glowAlpha, glowOffset, fgScale, fx, fy, haloK)
            if (glowA > 150f) {
                glowPaint.color = withAlpha(colors[0], min(255f, glowA - 120f).toInt())
                drawAlpha(canvas, glowAlpha, glowOffset, fgScale, fx, fy, 1f + s.halo * 0.04f)
            }
            if (s.halo > 0.5f) {
                glowPaint.color = withAlpha(colors[0], (glowA * 0.45f).toInt().coerceIn(0, 255))
                drawAlpha(canvas, glowAlpha, glowOffset, fgScale, fx, fy, 1f + s.halo * 0.18f)
            }
        }

        // rim light
        glowPaint.color = withAlpha(colors[1], (255 * min(1f, 0.35f + strength)).toInt())
        drawAlpha(canvas, rimAlpha, rimOffset, fgScale, fx, fy, 1f)

        // 3) the person + moving shine
        matrix.reset()
        matrix.postScale(fgScale, fgScale)
        matrix.postTranslate(fx, fy)
        val sweep = phase / 0.55f
        if (sweep in 0f..1f && s.intensity > 0.05f) {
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

        // 4) particles around the person
        if (s.particles != ParticleType.NONE) drawParticles(canvas, phase, fgScale, fx, fy)

        // 5) dark corners
        if (s.vignette > 0.01f) {
            vignettePaint.shader = RadialGradient(
                frame.centerX(), frame.centerY(), max(dw, dh) * 0.72f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((235 * s.vignette).toInt().coerceIn(0, 255), 0, 0, 0)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(frame, vignettePaint)
        }
    }

    /** Rebuild the color filters only when a setting changed. */
    private fun updateFilters(s: EffectSettings) {
        if (filterKey[0] == s.bgBright && filterKey[1] == s.brightness && filterKey[2] == s.contrast &&
            filterKey[3] == s.saturation && filterKey[4] == s.warmth
        ) return
        filterKey[0] = s.bgBright; filterKey[1] = s.brightness; filterKey[2] = s.contrast
        filterKey[3] = s.saturation; filterKey[4] = s.warmth

        // user adjustments (whole photo)
        val adj = ColorMatrix().apply { setSaturation(s.saturation) }
        val k = s.contrast
        val off = (1f - k) * 128f + s.brightness * 255f
        adj.postConcat(ColorMatrix(floatArrayOf(
            k, 0f, 0f, 0f, off,
            0f, k, 0f, 0f, off,
            0f, 0f, k, 0f, off,
            0f, 0f, 0f, 1f, 0f
        )))
        val wr = 1f + 0.12f * s.warmth
        val wb = 1f - 0.12f * s.warmth
        adj.postConcat(ColorMatrix().apply { setScale(wr, 1f, wb, 1f) })

        // background: a little extra color/contrast, then the user adjustments, then its brightness
        val bg = ColorMatrix().apply { setSaturation(1.15f) }
        val bk = 1.06f
        val boff = (1f - bk) * 128f
        bg.postConcat(ColorMatrix(floatArrayOf(
            bk, 0f, 0f, 0f, boff,
            0f, bk, 0f, 0f, boff,
            0f, 0f, bk, 0f, boff,
            0f, 0f, 0f, 1f, 0f
        )))
        bg.postConcat(adj)
        val b = s.bgBright
        bg.postConcat(ColorMatrix().apply { setScale(b, b, b, 1f) })
        bgPaint.colorFilter = ColorMatrixColorFilter(bg)
        bgSoftPaint.colorFilter = ColorMatrixColorFilter(bg)

        val identity = s.brightness == 0f && s.contrast == 1f && s.saturation == 1f && s.warmth == 0f
        bitmapPaint.colorFilter = if (identity) null else ColorMatrixColorFilter(adj)
    }

    private fun softBackdrop(b: Bitmap): Bitmap {
        val cached = backdropSoft
        if (cached != null && backdropSoftFor === b) return cached
        val soft = blurApprox(b, 12)
        backdropSoft = soft
        backdropSoftFor = b
        return soft
    }

    /** Render a picture (for saving / GIF / video). Keeps the photo ratio, longest side = maxSide. */
    fun renderBitmap(maxSide: Int, tx: Float, ty: Float, phase: Float): Bitmap {
        val sc = maxSide.toFloat() / max(width, height)
        val ow = max(2, (width * sc).toInt() and 1.inv())
        val oh = max(2, (height * sc).toInt() and 1.inv())
        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(10, 10, 18))
        draw(c, ow.toFloat(), oh.toFloat(), tx, ty, phase, exportMode = true)
        return out
    }

    /** Render at an exact size (e.g. the phone screen for a wallpaper). */
    fun renderSized(w: Int, h: Int, fillScreen: Boolean, phase: Float): Bitmap = synchronized(this) {
        val old = cover
        cover = fillScreen
        try {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(Color.rgb(10, 10, 18))
            if (!fillScreen) {
                // whole photo: fill the empty space with a soft, darker copy of the background
                val src = settings.backdrop?.takeIf { !it.isRecycled } ?: background
                val soft = blurApprox(src, 24)
                val sc = max(w.toFloat() / soft.width, h.toFloat() / soft.height)
                val m = Matrix()
                m.postScale(sc, sc)
                m.postTranslate((w - soft.width * sc) / 2f, (h - soft.height * sc) / 2f)
                c.drawBitmap(soft, m, Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.55f, 0.55f, 0.55f, 1f) })
                })
                soft.recycle()
            }
            draw(c, w.toFloat(), h.toFloat(), 0f, 0f, phase, exportMode = true)
            out
        } finally {
            cover = old
        }
    }

    // ---------------- particles ----------------

    private fun drawParticles(canvas: Canvas, phase: Float, fgScale: Float, fx: Float, fy: Float) {
        val n = edgePoints.size / 2
        if (n == 0) return
        val count = 46
        val rise = personBox.height() * 0.30f
        val unit = max(personBox.width(), personBox.height()) * fgScale
        for (i in 0 until count) {
            val seed = frac(i * 0.61803398f)
            val seed2 = frac(i * 0.4142135f + 0.3f)
            val e = (i * 7919) % n
            val px = edgePoints[e * 2]
            val py = edgePoints[e * 2 + 1]
            val speed = if (i % 3 == 0) 2 else 1
            val t = frac(phase * speed + seed)
            val life = sin((t * PI).toFloat())               // 0 → 1 → 0
            val drift = sin(((t + seed2) * 2.0 * PI).toFloat()) * personBox.width() * 0.04f
            val x = fx + (px + drift) * fgScale
            val y = fy + (py - t * rise) * fgScale
            val twinkle = 0.6f + 0.4f * sin(((phase * 4f + seed) * 2.0 * PI).toFloat())
            when (settings.particles) {
                ParticleType.SPARKLES -> {
                    val size = unit * (0.012f + 0.016f * seed2) * life * twinkle
                    particlePaint.shader = null
                    particlePaint.color = if (i % 2 == 0) Color.WHITE else colors[1]
                    particlePaint.alpha = (255 * life).toInt().coerceIn(0, 255)
                    canvas.save()
                    canvas.translate(x, y)
                    canvas.scale(size, size)
                    canvas.drawPath(sparklePath, particlePaint)
                    canvas.restore()
                }
                ParticleType.DUST -> {
                    val r = unit * (0.004f + 0.006f * seed2)
                    particlePaint.shader = null
                    particlePaint.color = colors[0]
                    particlePaint.alpha = (90 * life * twinkle).toInt().coerceIn(0, 255)
                    canvas.drawCircle(x, y, r * 2.4f, particlePaint)
                    particlePaint.color = Color.WHITE
                    particlePaint.alpha = (230 * life * twinkle).toInt().coerceIn(0, 255)
                    canvas.drawCircle(x, y, r, particlePaint)
                }
                ParticleType.HEARTS -> {
                    val size = unit * (0.014f + 0.014f * seed2) * (0.5f + 0.5f * life)
                    particlePaint.shader = null
                    particlePaint.color = if (settings.style == GlowStyle.NEON || settings.style == GlowStyle.CUSTOM ||
                        settings.style == GlowStyle.RAINBOW
                    ) colors[i % 2] else Color.rgb(255, 60 + (i * 37) % 80, 110)
                    particlePaint.alpha = (240 * life).toInt().coerceIn(0, 255)
                    canvas.save()
                    canvas.translate(x, y)
                    canvas.rotate(sin(((t + seed) * 2.0 * PI).toFloat()) * 18f)
                    canvas.scale(size, size)
                    canvas.drawPath(heartPath, particlePaint)
                    canvas.restore()
                }
                ParticleType.NONE -> {}
            }
        }
    }

    private fun frac(v: Float): Float = v - kotlin.math.floor(v)

    // ---------------- helpers ----------------

    private fun drawAlpha(canvas: Canvas, alpha: Bitmap, off: IntArray, scale: Float, x: Float, y: Float, k: Float) {
        matrix.reset()
        matrix.postTranslate(off[0].toFloat(), off[1].toFloat())
        if (abs(k - 1f) > 0.001f) matrix.postScale(k, k, personBox.centerX(), personBox.centerY())
        matrix.postScale(scale, scale)
        matrix.postTranslate(x, y)
        canvas.drawBitmap(alpha, matrix, glowPaint)
    }

    private fun withAlpha(color: Int, a: Int): Int =
        Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        /** Unsharp mask (crisper details). Only fully visible pixels are changed. */
        fun sharpen(bmp: Bitmap, amount: Float) {
            val w = bmp.width
            val h = bmp.height
            val soft = blurApprox(bmp, 2)
            val a = IntArray(w * h)
            val b = IntArray(w * h)
            bmp.getPixels(a, 0, w, 0, 0, w, h)
            soft.getPixels(b, 0, w, 0, 0, w, h)
            soft.recycle()
            for (i in a.indices) {
                val p = a[i]
                if ((p ushr 24) != 255) continue
                val q = b[i]
                val r = (((p shr 16) and 255) + amount * (((p shr 16) and 255) - ((q shr 16) and 255))).toInt().coerceIn(0, 255)
                val g = (((p shr 8) and 255) + amount * (((p shr 8) and 255) - ((q shr 8) and 255))).toInt().coerceIn(0, 255)
                val bl = ((p and 255) + amount * ((p and 255) - (q and 255))).toInt().coerceIn(0, 255)
                a[i] = (255 shl 24) or (r shl 16) or (g shl 8) or bl
            }
            bmp.setPixels(a, 0, w, 0, 0, w, h)
        }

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

        /** Edge points of the person (for particles) and its bounding box. */
        fun findEdges(fg: Bitmap, box: RectF): FloatArray {
            val step = max(1, max(fg.width, fg.height) / 200)
            val w = fg.width / step
            val h = fg.height / step
            val small = Bitmap.createScaledBitmap(fg, max(1, w), max(1, h), false)
            val sw = small.width
            val sh = small.height
            val px = IntArray(sw * sh)
            small.getPixels(px, 0, sw, 0, 0, sw, sh)
            if (small !== fg) small.recycle()
            val pts = ArrayList<Float>()
            var minX = sw; var minY = sh; var maxX = -1; var maxY = -1
            for (y in 1 until sh - 1) {
                for (x in 1 until sw - 1) {
                    val a = px[y * sw + x] ushr 24
                    if (a > 128) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                        if ((px[y * sw + x - 1] ushr 24) <= 128 || (px[y * sw + x + 1] ushr 24) <= 128 ||
                            (px[(y - 1) * sw + x] ushr 24) <= 128 || (px[(y + 1) * sw + x] ushr 24) <= 128
                        ) {
                            pts.add(x.toFloat()); pts.add(y.toFloat())
                        }
                    }
                }
            }
            val sx = fg.width.toFloat() / sw
            val sy = fg.height.toFloat() / sh
            if (maxX < 0) {
                box.set(0f, 0f, fg.width.toFloat(), fg.height.toFloat())
            } else {
                box.set(minX * sx, minY * sy, (maxX + 1) * sx, (maxY + 1) * sy)
            }
            // keep ~120 evenly spread points
            val total = pts.size / 2
            val keep = min(total, 120)
            val out = FloatArray(keep * 2)
            for (i in 0 until keep) {
                val idx = (i.toLong() * total / max(1, keep)).toInt()
                out[i * 2] = pts[idx * 2] * sx
                out[i * 2 + 1] = pts[idx * 2 + 1] * sy
            }
            return out
        }
    }
}
