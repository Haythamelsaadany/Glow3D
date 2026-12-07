package com.technologic.glow3d

import android.graphics.Bitmap
import android.graphics.Canvas
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions

/** All people together + each person alone (full photo size, transparent background). */
class CutResult(val foreground: Bitmap, val subjects: List<Bitmap>)

/**
 * Step 1: everybody together, exactly like version 1 (foreground only).
 * Step 2: a SEPARATE request for each person alone (for "choose person").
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
                        val copy = fg.copy(Bitmap.Config.ARGB_8888, true)
                        splitPeople(photo) { list -> onDone(CutResult(copy, list), null) }
                    } else {
                        selfie(photo, onDone)
                    }
                }
                .addOnFailureListener { selfie(photo, onDone) }
        } catch (e: Throwable) {
            selfie(photo, onDone)
        }
    }

    private fun splitPeople(photo: Bitmap, onDone: (List<Bitmap>) -> Unit) {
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

    private fun selfie(photo: Bitmap, onDone: (CutResult?, String?) -> Unit) {
        try {
            val options = SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
            val segmenter = Segmentation.getClient(options)
            segmenter.process(InputImage.fromBitmap(photo, 0))
                .addOnSuccessListener { mask ->
                    val mw = mask.width
                    val mh = mask.height
                    val buffer = mask.buffer
                    buffer.rewind()
                    val conf = FloatArray(mw * mh)
                    buffer.asFloatBuffer().get(conf)
                    Thread {
                        val fg = applyMask(photo, conf, mw, mh)
                        if (fg == null) onDone(null, "مش لاقي أشخاص واضحين في الصورة")
                        else onDone(CutResult(fg, emptyList()), null)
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
            val my = (y * mh / h).coerceIn(0, mh - 1)
            for (x in 0 until w) {
                val mx = (x * mw / w).coerceIn(0, mw - 1)
                val c = conf[my * mw + mx]
                val a = (((c - 0.35f) / 0.3f).coerceIn(0f, 1f) * 255f).toInt()
                if (a > 128) visible++
                val i = y * w + x
                pixels[i] = (a shl 24) or (pixels[i] and 0x00FFFFFF)
            }
        }
        if (visible < w * h / 200) return null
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
