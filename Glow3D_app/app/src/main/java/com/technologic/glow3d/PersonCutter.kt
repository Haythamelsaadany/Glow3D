package com.technologic.glow3d

import android.graphics.Bitmap
import android.graphics.Canvas
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions

/** All people together (full photo size, transparent background). */
class CutResult(val foreground: Bitmap, val subjects: List<Bitmap>, val note: String?)

/**
 * Cuts the people out of the photo, on the phone itself.
 * cut()        : everybody together — exactly the way version 1 did it (it worked well).
 * splitPeople(): each person alone — a separate request, only when "choose person" is used.
 */
object PersonCutter {

    fun cut(photo: Bitmap, onDone: (CutResult?, String?) -> Unit) {
        try {
            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundBitmap()
                .build()
            val segmenter = SubjectSegmentation.getClient(options)
            segmenter.process(InputImage.fromBitmap(photo, 0))
                .addOnSuccessListener { result ->
                    val fg = result.foregroundBitmap
                    if (fg != null && hasContent(fg)) {
                        // copy at once, inside the callback
                        val copy = fg.copy(Bitmap.Config.ARGB_8888, true)
                        onDone(CutResult(copy, emptyList(), null), null)
                    } else {
                        selfie(photo, "subject: empty", onDone)
                    }
                }
                .addOnFailureListener { e -> selfie(photo, "subject: " + (e.message ?: e.javaClass.simpleName), onDone) }
        } catch (e: Throwable) {
            selfie(photo, "subject: " + (e.message ?: e.javaClass.simpleName), onDone)
        }
    }

    /** Each person alone, full photo size. Empty list if it can't separate them. */
    fun splitPeople(photo: Bitmap, onDone: (List<Bitmap>) -> Unit) {
        try {
            val options = SubjectSegmenterOptions.Builder()
                .enableMultipleSubjects(
                    SubjectSegmenterOptions.SubjectResultOptions.Builder()
                        .enableSubjectBitmap()
                        .build()
                )
                .build()
            val segmenter = SubjectSegmentation.getClient(options)
            segmenter.process(InputImage.fromBitmap(photo, 0))
                .addOnSuccessListener { result ->
                    val list = ArrayList<Bitmap>()
                    try {
                        for (s in result.subjects) {
                            val b = s.bitmap ?: continue
                            val full = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ARGB_8888)
                            Canvas(full).drawBitmap(b, s.startX.toFloat(), s.startY.toFloat(), null)
                            list.add(full)
                        }
                    } catch (e: Throwable) {
                        list.clear()
                    }
                    onDone(list)
                }
                .addOnFailureListener { onDone(emptyList()) }
        } catch (e: Throwable) {
            onDone(emptyList())
        }
    }

    private fun selfie(photo: Bitmap, why: String, onDone: (CutResult?, String?) -> Unit) {
        try {
            val options = SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
            val segmenter = Segmentation.getClient(options)
            segmenter.process(InputImage.fromBitmap(photo, 0))
                .addOnSuccessListener { mask ->
                    val mw = mask.width
                    val mh = mask.height
                    val conf = FloatArray(mw * mh)
                    var ok = false
                    try {
                        val buffer = mask.buffer
                        buffer.rewind()
                        if (buffer.capacity() >= mw * mh * 4) {
                            buffer.asFloatBuffer().get(conf)
                            ok = true
                        }
                    } catch (e: Throwable) {
                        ok = false
                    }
                    if (!ok) {
                        onDone(null, "مش قادر أحدد الأشخاص في الصورة دي")
                        return@addOnSuccessListener
                    }
                    Thread {
                        val fg = applyMask(photo, conf, mw, mh)
                        if (fg == null) onDone(null, "مش لاقي أشخاص واضحين في الصورة")
                        else onDone(CutResult(fg, emptyList(), "المحرك البسيط ($why)"), null)
                    }.start()
                }
                .addOnFailureListener { e -> onDone(null, e.message ?: "حصل خطأ في تحديد الأشخاص") }
        } catch (e: Throwable) {
            onDone(null, e.message ?: "حصل خطأ في تحديد الأشخاص")
        }
    }

    private fun applyMask(photo: Bitmap, conf: FloatArray, mw: Int, mh: Int): Bitmap? {
        val w = photo.width
        val h = photo.height
        val pixels = IntArray(w * h)
        photo.getPixels(pixels, 0, w, 0, 0, w, h)
        var visible = 0
        for (y in 0 until h) {
            val my = (y.toLong() * mh / h).toInt().coerceIn(0, mh - 1)
            for (x in 0 until w) {
                val mx = (x.toLong() * mw / w).toInt().coerceIn(0, mw - 1)
                val c = conf[my * mw + mx]
                val a = (((c - 0.35f) / 0.3f).coerceIn(0f, 1f) * 255f).toInt()
                if (a > 128) visible++
                val i = y * w + x
                pixels[i] = (a shl 24) or (pixels[i] and 0x00FFFFFF)
            }
        }
        if (visible < w * h / 400) return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun hasContent(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        var count = 0
        val step = 8
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if ((bmp.getPixel(x, y) ushr 24) > 128) count++
                x += step
            }
            y += step
        }
        return count > (w / step) * (h / step) / 200
    }
}
