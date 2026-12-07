package com.technologic.glow3d

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.nio.ByteOrder

/** All people together + each person alone (full photo size, transparent background). */
class CutResult(val foreground: Bitmap, val subjects: List<Bitmap>, val note: String?)

/**
 * Cuts the people out of the photo, on the phone itself.
 * We only take the confidence numbers from ML Kit (copied at once) and build
 * the cut-out pictures ourselves from the original photo.
 * 1st try: ML Kit Subject Segmentation (best quality, separates each person).
 * Fallback: ML Kit Selfie Segmentation (built into the app, works offline always).
 */
object PersonCutter {

    private class SubjectMask(val conf: FloatArray, val x: Int, val y: Int, val w: Int, val h: Int)

    fun cut(photo: Bitmap, onDone: (CutResult?, String?) -> Unit) {
        val w = photo.width
        val h = photo.height
        try {
            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .enableMultipleSubjects(
                    SubjectSegmenterOptions.SubjectResultOptions.Builder()
                        .enableConfidenceMask()
                        .build()
                )
                .build()
            val segmenter = SubjectSegmentation.getClient(options)
            segmenter.process(InputImage.fromBitmap(photo, 0))
                .addOnSuccessListener { result ->
                    // copy the numbers NOW (ML Kit may reuse its memory afterwards)
                    var all: FloatArray? = null
                    val parts = ArrayList<SubjectMask>()
                    try {
                        val fb = result.foregroundConfidenceMask
                        if (fb != null && fb.capacity() >= w * h) {
                            fb.rewind()
                            val a = FloatArray(w * h)
                            fb.get(a)
                            all = a
                        }
                        for (s in result.subjects) {
                            val m = s.confidenceMask ?: continue
                            val sw = s.width
                            val sh = s.height
                            if (sw <= 0 || sh <= 0 || m.capacity() < sw * sh) continue
                            m.rewind()
                            val a = FloatArray(sw * sh)
                            m.get(a)
                            parts.add(SubjectMask(a, s.startX, s.startY, sw, sh))
                        }
                    } catch (e: Throwable) {
                        all = null
                    }
                    val fgConf = all
                    if (fgConf == null) {
                        selfie(photo, "subject: no mask", onDone)
                        return@addOnSuccessListener
                    }
                    Thread {
                        val fg = buildCutout(photo, fgConf, w, h, 0, 0)
                        if (fg == null) {
                            selfie(photo, "subject: empty", onDone)
                        } else {
                            val list = ArrayList<Bitmap>()
                            if (parts.size >= 2) {
                                for (p in parts) buildCutout(photo, p.conf, p.w, p.h, p.x, p.y)?.let { list.add(it) }
                            }
                            onDone(CutResult(fg, list, null), null)
                        }
                    }.start()
                }
                .addOnFailureListener { e -> selfie(photo, "subject: " + (e.message ?: e.javaClass.simpleName), onDone) }
        } catch (e: Throwable) {
            selfie(photo, "subject: " + (e.message ?: e.javaClass.simpleName), onDone)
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
                    // read the mask NOW, before ML Kit reuses its memory
                    val mw = mask.width
                    val mh = mask.height
                    val buffer = mask.buffer
                    val conf = FloatArray(mw * mh)
                    var ok = false
                    try {
                        buffer.rewind()
                        if (buffer.capacity() >= mw * mh * 4) {
                            buffer.order(ByteOrder.nativeOrder()).asFloatBuffer().get(conf)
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
                        val fg = buildScaledCutout(photo, conf, mw, mh)
                        if (fg == null) onDone(null, "مش لاقي أشخاص واضحين في الصورة")
                        else onDone(CutResult(fg, emptyList(), "المحرك البسيط ($why)"), null)
                    }.start()
                }
                .addOnFailureListener { e -> onDone(null, e.message ?: "حصل خطأ في تحديد الأشخاص") }
        } catch (e: Throwable) {
            onDone(null, e.message ?: "حصل خطأ في تحديد الأشخاص")
        }
    }

    /** Alpha from confidence: soft edge between 0.35 and 0.65. */
    private fun alphaOf(c: Float): Int = (((c - 0.35f) / 0.3f).coerceIn(0f, 1f) * 255f).toInt()

    /** Cut-out from a mask placed at (ox, oy) with size mw x mh in photo pixels. */
    private fun buildCutout(photo: Bitmap, conf: FloatArray, mw: Int, mh: Int, ox: Int, oy: Int): Bitmap? {
        val w = photo.width
        val h = photo.height
        val src = IntArray(w * h)
        photo.getPixels(src, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        var visible = 0
        for (my in 0 until mh) {
            val y = oy + my
            if (y < 0 || y >= h) continue
            for (mx in 0 until mw) {
                val x = ox + mx
                if (x < 0 || x >= w) continue
                val a = alphaOf(conf[my * mw + mx])
                if (a == 0) continue
                if (a > 128) visible++
                val i = y * w + x
                out[i] = (a shl 24) or (src[i] and 0x00FFFFFF)
            }
        }
        if (visible < w * h / 400) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }

    /** Cut-out from a mask that covers the whole photo but may be smaller (scaled). */
    private fun buildScaledCutout(photo: Bitmap, conf: FloatArray, mw: Int, mh: Int): Bitmap? {
        val w = photo.width
        val h = photo.height
        val pixels = IntArray(w * h)
        photo.getPixels(pixels, 0, w, 0, 0, w, h)
        var visible = 0
        for (y in 0 until h) {
            val my = (y.toLong() * mh / h).toInt().coerceIn(0, mh - 1)
            for (x in 0 until w) {
                val mx = (x.toLong() * mw / w).toInt().coerceIn(0, mw - 1)
                val a = alphaOf(conf[my * mw + mx])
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
}
