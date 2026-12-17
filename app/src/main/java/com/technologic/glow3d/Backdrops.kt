package com.technologic.glow3d

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Ready-made backgrounds, drawn in code (no image files needed). */
enum class Backdrop(val label: String) {
    ORIGINAL("🖼️ الأصلية"),
    SPACE("🌌 فضاء"),
    NEON_GRID("🌆 نيون"),
    PYRAMIDS("🔺 أهرامات"),
    LUXURY("✨ ذهبي فخم"),
    STUDIO("📸 استوديو"),
    ZAMALEK("🤍❤️ زمالك"),
    GALLERY("📁 من الجاليري");

    fun make(w: Int, h: Int): Bitmap? {
        if (this == ORIGINAL || this == GALLERY) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val fw = w.toFloat()
        val fh = h.toFloat()
        val u = max(fw, fh)
        val rnd = Random(42)
        when (this) {
            SPACE -> {
                p.shader = LinearGradient(0f, 0f, 0f, fh, Color.rgb(8, 6, 24), Color.rgb(28, 10, 48), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, fw, fh, p)
                nebula(c, p, fw * 0.25f, fh * 0.3f, u * 0.45f, Color.argb(110, 120, 40, 200))
                nebula(c, p, fw * 0.8f, fh * 0.65f, u * 0.4f, Color.argb(90, 20, 120, 220))
                nebula(c, p, fw * 0.55f, fh * 0.15f, u * 0.25f, Color.argb(70, 230, 60, 150))
                p.shader = null
                repeat(420) {
                    val r = u * (0.0008f + rnd.nextFloat() * 0.0022f)
                    p.color = Color.argb(120 + rnd.nextInt(135), 255, 255, 230 + rnd.nextInt(25))
                    c.drawCircle(rnd.nextFloat() * fw, rnd.nextFloat() * fh, r, p)
                }
            }
            NEON_GRID -> {
                val horizon = fh * 0.58f
                p.shader = LinearGradient(0f, 0f, 0f, horizon, Color.rgb(20, 5, 45), Color.rgb(255, 60, 150), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, fw, horizon, p)
                // sun
                val sr = min(fw, fh) * 0.22f
                p.shader = LinearGradient(0f, horizon - sr * 2, 0f, horizon, Color.rgb(255, 230, 90), Color.rgb(255, 70, 140), Shader.TileMode.CLAMP)
                c.drawCircle(fw / 2f, horizon - sr * 0.15f, sr, p)
                p.shader = null
                p.color = Color.rgb(255, 60, 150)
                for (i in 0 until 6) {
                    val y = horizon - sr * 0.9f + i * sr * 0.17f
                    c.drawRect(0f, y, fw, y + sr * 0.03f * (i + 1), p)
                }
                p.shader = LinearGradient(0f, horizon, 0f, fh, Color.rgb(30, 5, 50), Color.rgb(5, 0, 15), Shader.TileMode.CLAMP)
                c.drawRect(0f, horizon, fw, fh, p)
                p.shader = null
                p.color = Color.rgb(0, 230, 255)
                p.strokeWidth = u * 0.003f
                for (i in -12..12) {
                    c.drawLine(fw / 2f + i * fw * 0.03f, horizon, fw / 2f + i * fw * 0.22f, fh, p)
                }
                var y = horizon
                var gap = (fh - horizon) * 0.03f
                while (y < fh) {
                    c.drawLine(0f, y, fw, y, p)
                    y += gap
                    gap *= 1.35f
                }
            }
            PYRAMIDS -> {
                val horizon = fh * 0.68f
                p.shader = LinearGradient(
                    0f, 0f, 0f, horizon,
                    intArrayOf(Color.rgb(40, 30, 90), Color.rgb(220, 90, 70), Color.rgb(255, 190, 90)),
                    floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
                )
                c.drawRect(0f, 0f, fw, horizon, p)
                p.shader = RadialGradient(fw * 0.7f, horizon * 0.82f, u * 0.12f, Color.rgb(255, 245, 200), Color.argb(0, 255, 200, 120), Shader.TileMode.CLAMP)
                c.drawCircle(fw * 0.7f, horizon * 0.82f, u * 0.12f, p)
                p.shader = null
                pyramid(c, p, fw * 0.30f, horizon, fw * 0.30f, fh * 0.36f)
                pyramid(c, p, fw * 0.62f, horizon, fw * 0.22f, fh * 0.26f)
                pyramid(c, p, fw * 0.82f, horizon, fw * 0.12f, fh * 0.15f)
                p.shader = LinearGradient(0f, horizon, 0f, fh, Color.rgb(210, 150, 80), Color.rgb(120, 70, 35), Shader.TileMode.CLAMP)
                c.drawRect(0f, horizon, fw, fh, p)
                p.shader = null
            }
            LUXURY -> {
                p.shader = RadialGradient(fw / 2f, fh * 0.45f, u * 0.75f, Color.rgb(90, 60, 15), Color.rgb(8, 5, 2), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, fw, fh, p)
                repeat(60) {
                    val r = u * (0.01f + rnd.nextFloat() * 0.04f)
                    val x = rnd.nextFloat() * fw
                    val y = rnd.nextFloat() * fh
                    p.shader = RadialGradient(x, y, r, Color.argb(60 + rnd.nextInt(90), 255, 205, 110), Color.argb(0, 255, 190, 80), Shader.TileMode.CLAMP)
                    c.drawCircle(x, y, r, p)
                }
                p.shader = null
            }
            STUDIO -> {
                p.shader = RadialGradient(fw / 2f, fh * 0.4f, u * 0.7f, Color.rgb(120, 130, 150), Color.rgb(25, 28, 38), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, fw, fh, p)
                p.shader = null
            }
            ZAMALEK -> {
                // white jersey with two red stripes, light rays, red glow, sparkles
                p.shader = LinearGradient(0f, 0f, 0f, fh, Color.rgb(255, 255, 255), Color.rgb(228, 228, 230), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, fw, fh, p)
                p.shader = null
                p.color = Color.argb(90, 255, 255, 255)
                val rx = fw / 2f
                val ry = -fh * 0.1f
                for (i in 0 until 36 step 2) {
                    val a0 = Math.PI * i / 36
                    val a1 = Math.PI * (i + 1) / 36
                    val ray = Path()
                    ray.moveTo(rx, ry)
                    ray.lineTo(rx + (cos(a0) * u * 3).toFloat(), ry + (sin(a0) * u * 3).toFloat())
                    ray.lineTo(rx + (cos(a1) * u * 3).toFloat(), ry + (sin(a1) * u * 3).toFloat())
                    ray.close()
                    c.drawPath(ray, p)
                }
                p.color = Color.rgb(205, 18, 36)
                val tilt = fh * 0.04f
                for (top in floatArrayOf(fh * 0.36f, fh * 0.47f)) {
                    val bh = fh * 0.075f
                    val band = Path()
                    band.moveTo(0f, top + tilt)
                    band.lineTo(fw, top - tilt)
                    band.lineTo(fw, top - tilt + bh)
                    band.lineTo(0f, top + tilt + bh)
                    band.close()
                    c.drawPath(band, p)
                }
                p.shader = RadialGradient(fw / 2f, fh * 1.07f, fw * 0.95f, Color.argb(170, 200, 15, 30), Color.argb(0, 200, 15, 30), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, fw, fh, p)
                p.shader = null
                repeat(70) {
                    val r = u * (0.002f + rnd.nextFloat() * 0.005f)
                    p.color = if (rnd.nextFloat() < 0.6f) Color.argb(200, 255, 255, 255) else Color.argb(200, 230, 30, 50)
                    c.drawCircle(rnd.nextFloat() * fw, rnd.nextFloat() * fh, r, p)
                }
                p.shader = RadialGradient(
                    fw / 2f, fh / 2f, u * 0.75f,
                    intArrayOf(Color.argb(0, 60, 0, 8), Color.argb(0, 60, 0, 8), Color.argb(150, 60, 0, 8)),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
                )
                c.drawRect(0f, 0f, fw, fh, p)
                p.shader = null
            }
            else -> {}
        }
        return bmp
    }

    private fun nebula(c: Canvas, p: Paint, x: Float, y: Float, r: Float, color: Int) {
        p.shader = RadialGradient(x, y, r, color, Color.argb(0, Color.red(color), Color.green(color), Color.blue(color)), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
    }

    private fun pyramid(c: Canvas, p: Paint, cx: Float, base: Float, halfW: Float, height: Float) {
        val lit = Path().apply { moveTo(cx, base - height); lineTo(cx - halfW, base); lineTo(cx + halfW * 0.25f, base); close() }
        val dark = Path().apply { moveTo(cx, base - height); lineTo(cx + halfW * 0.25f, base); lineTo(cx + halfW, base); close() }
        p.shader = null
        p.color = Color.rgb(235, 170, 95)
        c.drawPath(lit, p)
        p.color = Color.rgb(150, 90, 50)
        c.drawPath(dark, p)
    }
}
