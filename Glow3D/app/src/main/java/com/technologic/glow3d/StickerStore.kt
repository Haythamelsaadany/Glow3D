package com.technologic.glow3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One WhatsApp sticker pack kept in the app's private folder. */
enum class StickerPack(val id: String, val title: String, val folder: String, val animated: Boolean) {
    STATIC("glow3d_pack", "Glow 3D", "stickers", false),
    ANIMATED("glow3d_anim", "Glow 3D متحرك", "stickers_anim", true);

    fun dir(ctx: Context): File = File(ctx.filesDir, folder).apply { mkdirs() }

    fun files(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".webp") }?.sortedBy { it.name } ?: emptyList()

    fun count(ctx: Context): Int = files(ctx).size

    companion object {
        fun byId(id: String?): StickerPack? = values().firstOrNull { it.id == id }
    }
}

/**
 * Makes WhatsApp stickers (512x512 WebP, transparent, white outline),
 * static and animated, and keeps them as sticker packs for the WhatsApp provider.
 */
object StickerStore {

    const val PUBLISHER = "Techno Logic - Haytham Elsaadany"
    const val TRAY_FILE = "tray.png"
    const val AUTHORITY = "com.technologic.glow3d.stickercontentprovider"
    const val MAX_STICKERS = 30
    const val MIN_STICKERS = 3

    private const val SIZE = 512
    private const val ANIM_FRAMES = 20
    private const val ANIM_FRAME_MS = 100

    fun dataVersion(ctx: Context, pack: StickerPack): String =
        ctx.getSharedPreferences("stickers", Context.MODE_PRIVATE).getInt("version_" + pack.id, 1).toString()

    private fun bumpVersion(ctx: Context, pack: StickerPack) {
        val p = ctx.getSharedPreferences("stickers", Context.MODE_PRIVATE)
        val k = "version_" + pack.id
        p.edit().putInt(k, p.getInt(k, 1) + 1).apply()
    }

    // ---------------- static ----------------

    /** Person placed in the 512 square, white outline, optional colored glow. */
    fun makeSticker(person: Bitmap, glowColor: Int?): Bitmap {
        val placed = place(person)
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val tint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (glowColor != null) {
            tint.colorFilter = PorterDuffColorFilter(glowColor, PorterDuff.Mode.SRC_IN)
            tint.alpha = 140
            stamp(c, placed, tint, 14f)
        }
        tint.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        tint.alpha = 255
        stamp(c, placed, tint, 9f)
        c.drawBitmap(placed, 0f, 0f, null)
        placed.recycle()
        return out
    }

    // ---------------- animated ----------------

    /** Animated sticker: pulsing colored glow, light sweep, small bounce, sparkles. Returns WebP bytes. */
    fun makeAnimatedSticker(person: Bitmap, settings: EffectSettings): ByteArray {
        val placed = place(person)
        // base = white outline + person
        val base = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val bc = Canvas(base)
        val tint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        tint.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        stamp(bc, placed, tint, 9f)
        bc.drawBitmap(placed, 0f, 0f, null)
        // halo mask (white, recolored every frame)
        val halo = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val hc = Canvas(halo)
        tint.alpha = 120
        stamp(hc, placed, tint, 16f)
        tint.alpha = 255
        stamp(hc, placed, tint, 12f)
        placed.recycle()

        val colors = IntArray(2)
        val frame = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val fc = Canvas(frame)
        val haloPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val basePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
        val spark = Paint(Paint.ANTI_ALIAS_FLAG)
        val star = Path().apply {
            moveTo(0f, -1f); quadTo(0.12f, -0.12f, 1f, 0f); quadTo(0.12f, 0.12f, 0f, 1f)
            quadTo(-0.12f, 0.12f, -1f, 0f); quadTo(-0.12f, -0.12f, 0f, -1f); close()
        }

        var quality = 70
        var result: ByteArray
        while (true) {
            val webps = ArrayList<ByteArray>()
            for (i in 0 until ANIM_FRAMES) {
                val phase = i.toFloat() / ANIM_FRAMES
                val wave = sin((phase * 2.0 * PI).toFloat())
                settings.style.colorsAt(phase, settings.customHue, colors)
                frame.eraseColor(Color.TRANSPARENT)
                val k = 0.94f + 0.03f * wave
                fc.save()
                fc.rotate(2.5f * wave, SIZE / 2f, SIZE / 2f)
                fc.scale(k, k, SIZE / 2f, SIZE / 2f)
                haloPaint.colorFilter = PorterDuffColorFilter(colors[0], PorterDuff.Mode.SRC_IN)
                haloPaint.alpha = (150 + 90 * (0.5f + 0.5f * wave)).toInt().coerceIn(0, 255)
                fc.drawBitmap(halo, 0f, 0f, haloPaint)
                val layer = fc.saveLayer(null, null)
                fc.drawBitmap(base, 0f, 0f, basePaint)
                val x0 = -SIZE * 0.5f + SIZE * 2f * phase
                shine.shader = LinearGradient(
                    x0 - 90f, 0f, x0 + 90f, 160f,
                    intArrayOf(Color.TRANSPARENT, Color.argb(130, 255, 255, 255), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
                )
                fc.drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), shine)
                fc.restoreToCount(layer)
                fc.restore()
                // sparkles around the edges
                for (s in 0 until 6) {
                    val sp = (phase + s / 6f) % 1f
                    val life = sin((sp * PI).toFloat())
                    val ang = s * 1.047f + 0.6f
                    val r = 200f + 30f * sp
                    val x = SIZE / 2f + cos(ang) * r
                    val y = SIZE / 2f + sin(ang) * r - sp * 40f
                    spark.color = if (s % 2 == 0) Color.WHITE else colors[1]
                    spark.alpha = (255 * life).toInt().coerceIn(0, 255)
                    fc.save()
                    fc.translate(x, y)
                    val sz = 6f + 12f * life
                    fc.scale(sz, sz)
                    fc.drawPath(star, spark)
                    fc.restore()
                }
                webps.add(encodeWebp(frame, quality))
            }
            result = AnimatedWebp.build(webps, SIZE, SIZE, ANIM_FRAME_MS)
            if (result.size <= 490 * 1024 || quality <= 20) break
            quality -= 15
        }
        base.recycle(); halo.recycle(); frame.recycle()
        return result
    }

    // ---------------- packs ----------------

    /** Save a sticker into a pack. Returns false if the pack is full. */
    fun addToPack(ctx: Context, pack: StickerPack, webp: ByteArray, trayFrom: Bitmap): Boolean {
        if (pack.count(ctx) >= MAX_STICKERS) return false
        File(pack.dir(ctx), "s_${System.currentTimeMillis()}.webp").writeBytes(webp)
        val tray = Bitmap.createScaledBitmap(trayFrom, 96, 96, true)
        File(pack.dir(ctx), TRAY_FILE).outputStream().use { tray.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bumpVersion(ctx, pack)
        return true
    }

    /** WebP of one picture. */
    fun encodeWebp(bmp: Bitmap, quality: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        bmp.compress(fmt, quality, bos)
        return bos.toByteArray()
    }

    /** Static WebP under 100 KB (WhatsApp limit). */
    fun encodeStaticSticker(bmp: Bitmap): ByteArray {
        var q = 92
        var data: ByteArray
        do {
            data = encodeWebp(bmp, q)
            q -= 8
        } while (data.size > 100 * 1024 && q > 10)
        return data
    }

    // ---------------- helpers ----------------

    private fun place(person: Bitmap): Bitmap {
        val box = contentBounds(person) ?: Rect(0, 0, person.width, person.height)
        val pad = 34f
        val avail = SIZE - pad * 2
        val s = min(avail / box.width(), avail / box.height())
        val dw = box.width() * s
        val dh = box.height() * s
        val dst = RectF((SIZE - dw) / 2f, (SIZE - dh) / 2f, (SIZE + dw) / 2f, (SIZE + dh) / 2f)
        val placed = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(placed).drawBitmap(person, box, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return placed
    }

    private fun stamp(c: Canvas, bmp: Bitmap, paint: Paint, radius: Float) {
        val steps = 24
        for (r in listOf(radius * 0.5f, radius)) {
            for (i in 0 until steps) {
                val a = 2.0 * PI * i / steps
                c.drawBitmap(bmp, (cos(a) * r).toFloat(), (sin(a) * r).toFloat(), paint)
            }
        }
    }

    /** Bounding box of the visible (non-transparent) part. */
    private fun contentBounds(bmp: Bitmap): Rect? {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((px[row + x] ushr 24) > 24) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0) return null
        return Rect(minX, minY, max(minX + 1, maxX + 1), max(minY + 1, maxY + 1))
    }
}
