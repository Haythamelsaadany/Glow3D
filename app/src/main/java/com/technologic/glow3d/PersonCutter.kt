package com.technologic.glow3d

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions

/**
 * Cuts the people out of the photo (transparent background), on the phone itself.
 * 1st try: ML Kit Subject Segmentation (best quality).
 * Fallback: ML Kit Selfie Segmentation (built into the app, works offline always).
 */
object PersonCutter {

    fun cut(photo: Bitmap, onDone: (Bitmap?, String?) -> Unit) {
        try {
            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundBitmap()
                .build()
            val segmenter = SubjectSegmentation.getClient(options)
            segmenter.process(InputImage.fromBitmap(photo, 0))
                .addOnSuccessListener { result ->
                    val fg = result.foregroundBitmap
                    if (fg != null && hasContent(fg)) {
                        onDone(fg.copy(Bitmap.Config.ARGB_8888, true), null)
                    } else {
                        selfie(photo, onDone)
                    }
                }
                .addOnFailureListener { selfie(photo, onDone) }
        } catch (e: Throwable) {
            selfie(photo, onDone)
        }
    }

    private fun selfie(photo: Bitmap, onDone: (Bitmap?, String?) -> Unit) {
        try {
            val options = SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
            val segmenter = Segmentation.getClient(options)
            segmenter.process(InputImage.fromBitmap(photo, 0))
                .addOnSuccessListener { mask ->
                    Thread {
                        val fg = applyMask(photo, mask)
                        onDone(fg, if (fg == null) "مش لاقي أشخاص واضحين في الصورة" else null)
                    }.start()
                }
                .addOnFailureListener { e -> onDone(null, e.message ?: "حصل خطأ في تحديد الأشخاص") }
        } catch (e: Throwable) {
            onDone(null, e.message ?: "حصل خطأ في تحديد الأشخاص")
        }
    }

    private fun applyMask(photo: Bitmap, mask: SegmentationMask): Bitmap? {
        val mw = mask.width
        val mh = mask.height
        val buffer = mask.buffer
        buffer.rewind()
        val conf = FloatArray(mw * mh)
        buffer.asFloatBuffer().get(conf)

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
                // soft edge between 0.35 and 0.65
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
