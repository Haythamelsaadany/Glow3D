package com.technologic.glow3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Makes WhatsApp stickers (512x512 WebP, transparent, white outline)
 * and keeps them as one sticker pack for the WhatsApp provider.
 */
object StickerStore {

    const val PACK_ID = "glow3d_pack"
    const val PACK_NAME = "Glow 3D"
    const val PUBLISHER = "Techno Logic"
    const val TRAY_FILE = "tray.png"
    const val AUTHORITY = "com.technologic.glow3d.stickercontentprovider"
    const val MAX_STICKERS = 30
    const val MIN_STICKERS = 3

    fun dir(ctx: Context): File = File(ctx.filesDir, "stickers").apply { mkdirs() }

    fun stickerFiles(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".webp") }?.sortedBy { it.name } ?: emptyList()

    fun count(ctx: Context): Int = stickerFiles(ctx).size

    fun dataVersion(ctx: Context): String =
        ctx.getSharedPreferences("stickers", Context.MODE_PRIVATE).getInt("version", 1).toString()

    private fun bumpVersion(ctx: Context) {
        val p = ctx.getSharedPreferences("stickers", Context.MODE_PRIVATE)
        p.edit().putInt("version", p.getInt("version", 1) + 1).apply()
    }

    /** Build the 512x512 sticker picture (transparent background). */
    fun makeSticker(person: Bitmap, glowColor: Int?): Bitmap {
        val box = contentBounds(person) ?: Rect(0, 0, person.width, person.height)
        val size = 512
        val pad = 30f
        val avail = size - pad * 2
        val s = min(avail / box.width(), avail / box.height())
        val dw = box.width() * s
        val dh = box.height() * s
        val dst = RectF((size - dw) / 2f, (size - dh) / 2f, (size + dw) / 2f, (size + dh) / 2f)

        // person alone, placed and scaled
        val placed = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(placed).drawBitmap(person, box, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val tint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        // optional colored glow just outside the white outline
        if (glowColor != null) {
            tint.colorFilter = PorterDuffColorFilter(glowColor, PorterDuff.Mode.SRC_IN)
            tint.alpha = 140
            stamp(c, placed, tint, 14f)
        }
        // white outline (classic sticker look)
        tint.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        tint.alpha = 255
        stamp(c, placed, tint, 9f)
        // person on top
        c.drawBitmap(placed, 0f, 0f, null)
        placed.recycle()
        return out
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

    /** WebP under 100 KB (WhatsApp limit). */
    fun encodeWebp(bmp: Bitmap, maxBytes: Int = 100 * 1024): ByteArray {
        var q = 92
        var data: ByteArray
        do {
            val bos = ByteArrayOutputStream()
            @Suppress("DEPRECATION")
            val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            bmp.compress(fmt, q, bos)
            data = bos.toByteArray()
            q -= 8
        } while (data.size > maxBytes && q > 10)
        return data
    }

    /** Save into the pack. Returns false if the pack is full. */
    fun addToPack(ctx: Context, sticker: Bitmap): Boolean {
        if (count(ctx) >= MAX_STICKERS) return false
        val f = File(dir(ctx), "s_${System.currentTimeMillis()}.webp")
        f.writeBytes(encodeWebp(sticker))
        // tray icon 96x96 from the newest sticker
        val tray = Bitmap.createScaledBitmap(sticker, 96, 96, true)
        File(dir(ctx), TRAY_FILE).outputStream().use { tray.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bumpVersion(ctx)
        return true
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
