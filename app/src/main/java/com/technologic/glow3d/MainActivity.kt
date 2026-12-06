package com.technologic.glow3d

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedOutputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var glowView: Glow3DView
    private lateinit var hint: TextView
    private lateinit var busy: View
    private lateinit var busyText: TextView
    private lateinit var btnWhatsApp: Button
    private lateinit var styleButtons: Map<GlowStyle, Button>
    private lateinit var btnPop: Button

    private val worker = Executors.newSingleThreadExecutor()
    private var renderer: GlowRenderer? = null
    private var currentStyle = GlowStyle.NEON
    private var popOut = false
    private var working = false

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadPhoto(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        glowView = findViewById(R.id.glowView)
        hint = findViewById(R.id.hint)
        busy = findViewById(R.id.busy)
        busyText = findViewById(R.id.busyText)
        btnWhatsApp = findViewById(R.id.btnWhatsApp)
        btnPop = findViewById(R.id.stylePop)
        styleButtons = mapOf(
            GlowStyle.NEON to findViewById<Button>(R.id.styleNeon),
            GlowStyle.GOLD to findViewById<Button>(R.id.styleGold),
            GlowStyle.SOFT to findViewById<Button>(R.id.styleSoft)
        )

        styleButtons.forEach { (style, btn) -> btn.setOnClickListener { setStyle(style) } }
        btnPop.setOnClickListener {
            popOut = !popOut
            btnPop.isSelected = popOut
            renderer?.popOut = popOut
        }
        findViewById<Button>(R.id.btnPick).setOnClickListener { if (!working) pickImage.launch("image/*") }
        findViewById<Button>(R.id.btnSave).setOnClickListener { savePicture() }
        findViewById<Button>(R.id.btnGif).setOnClickListener { saveGif() }
        findViewById<Button>(R.id.btnSticker).setOnClickListener { makeSticker() }
        btnWhatsApp.setOnClickListener { addPackToWhatsApp() }

        setStyle(GlowStyle.NEON)
        updateWhatsAppButton()

        // opened from "Share" in the gallery
        if (intent?.action == Intent.ACTION_SEND) {
            sharedImageUri(intent)?.let { loadPhoto(it) }
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun sharedImageUri(i: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= 33) {
            i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }
    }

    private fun setStyle(style: GlowStyle) {
        currentStyle = style
        styleButtons.forEach { (s, b) -> b.isSelected = s == style }
        renderer?.style = style
    }

    private fun updateWhatsAppButton() {
        btnWhatsApp.text = "واتساب (${StickerStore.count(this)})"
    }

    private fun showBusy(text: String?) {
        working = text != null
        busy.visibility = if (text != null) View.VISIBLE else View.GONE
        if (text != null) busyText.text = text
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------------- load + cut out ----------------

    private fun loadPhoto(uri: Uri) {
        showBusy("بحدد الأشخاص في الصورة...")
        worker.execute {
            val photo = try {
                decode(uri, 1600)
            } catch (e: Throwable) {
                null
            }
            if (photo == null) {
                runOnUiThread { showBusy(null); toast("مش قادر أفتح الصورة دي") }
                return@execute
            }
            PersonCutter.cut(photo) { fg, err ->
                if (fg == null) {
                    runOnUiThread { showBusy(null); toast(err ?: "مش لاقي أشخاص في الصورة") }
                } else {
                    worker.execute {
                        val r = try {
                            GlowRenderer(photo, fg)
                        } catch (e: Throwable) {
                            null
                        }
                        runOnUiThread {
                            showBusy(null)
                            if (r == null) {
                                toast("الصورة كبيرة جداً، جرّب صورة تانية")
                            } else {
                                r.style = currentStyle
                                r.popOut = popOut
                                renderer = r
                                glowView.renderer = r
                                hint.visibility = View.GONE
                            }
                        }
                    }
                }
            }
        }
    }

    private fun decode(uri: Uri, maxSide: Int): Bitmap {
        val src = ImageDecoder.createSource(contentResolver, uri)
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            val w = info.size.width
            val h = info.size.height
            val big = max(w, h)
            if (big > maxSide) {
                val s = maxSide.toFloat() / big
                decoder.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
            }
        }.let { if (it.config != Bitmap.Config.ARGB_8888) it.copy(Bitmap.Config.ARGB_8888, true) else it }
    }

    private fun needPhoto(): GlowRenderer? {
        val r = renderer
        if (r == null) toast("اختار صورة الأول 📷")
        return if (working) null else r
    }

    // ---------------- save picture ----------------

    private fun savePicture() {
        val r = needPhoto() ?: return
        showBusy("بحفظ الصورة...")
        worker.execute {
            val uri = try {
                val bmp = r.renderBitmap(1600, 0f, 0f, 0.3f)
                saveToGallery("Glow3D_${System.currentTimeMillis()}.png", "image/png") {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                showBusy(null)
                if (uri != null) askShare(uri, "image/png", "اتحفظت في الصور ✅ (Pictures/Glow3D)")
                else toast("حصلت مشكلة في الحفظ")
            }
        }
    }

    // ---------------- GIF ----------------

    private fun saveGif() {
        val r = needPhoto() ?: return
        showBusy("بعمل الـ GIF...")
        worker.execute {
            val uri = try {
                val frames = 36
                val first = r.renderBitmap(480, 0f, 0f, 0f)
                val w = first.width
                val h = first.height
                first.recycle()
                saveToGallery("Glow3D_${System.currentTimeMillis()}.gif", "image/gif") { os ->
                    val enc = GifEncoder(BufferedOutputStream(os), w, h, 60)
                    val px = IntArray(w * h)
                    for (i in 0 until frames) {
                        val a = 2.0 * PI * i / frames
                        val tx = (sin(a) * 0.85).toFloat()
                        val ty = (cos(a) * 0.25).toFloat()
                        val frame = r.renderBitmap(480, tx, ty, i.toFloat() / frames)
                        frame.getPixels(px, 0, w, 0, 0, w, h)
                        frame.recycle()
                        enc.addFrame(px)
                        if (i % 6 == 0) {
                            val pct = i * 100 / frames
                            runOnUiThread { busyText.text = "بعمل الـ GIF... $pct%" }
                        }
                    }
                    enc.finish()
                }
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                showBusy(null)
                if (uri != null) askShare(uri, "image/gif", "الـ GIF اتحفظ في الصور ✅")
                else toast("حصلت مشكلة في عمل الـ GIF")
            }
        }
    }

    // ---------------- stickers ----------------

    private fun makeSticker() {
        val r = needPhoto() ?: return
        showBusy("بعمل الاستيكر...")
        val glow = if (currentStyle == GlowStyle.SOFT) null else currentStyle.glowColor
        worker.execute {
            val result = try {
                val sticker = StickerStore.makeSticker(r.personEnhanced, glow)
                val added = StickerStore.addToPack(this, sticker)
                val uri = saveToGallery("Glow3D_sticker_${System.currentTimeMillis()}.png", "image/png") {
                    sticker.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                sticker.recycle()
                Pair(added, uri)
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                showBusy(null)
                updateWhatsAppButton()
                when {
                    result == null -> toast("حصلت مشكلة في عمل الاستيكر")
                    !result.first -> toast("الباكدج مليانة (${StickerStore.MAX_STICKERS} استيكر)")
                    else -> {
                        val n = StickerStore.count(this)
                        val left = StickerStore.MIN_STICKERS - n
                        toast(
                            if (left > 0) "الاستيكر اتعمل ✅ ($n) — اعمل $left كمان عشان تقدر تضيفهم لواتساب"
                            else "الاستيكر اتعمل ✅ — دوس زرار واتساب عشان تضيفه"
                        )
                    }
                }
            }
        }
    }

    private fun addPackToWhatsApp() {
        val n = StickerStore.count(this)
        if (n < StickerStore.MIN_STICKERS) {
            toast("واتساب محتاج ${StickerStore.MIN_STICKERS} استيكرات على الأقل — عندك $n")
            return
        }
        val i = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
            putExtra("sticker_pack_id", StickerStore.PACK_ID)
            putExtra("sticker_pack_authority", StickerStore.AUTHORITY)
            putExtra("sticker_pack_name", StickerStore.PACK_NAME)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, 200)
        } catch (e: ActivityNotFoundException) {
            toast("واتساب مش متسطب على الموبايل")
        }
    }

    // ---------------- helpers ----------------

    private fun saveToGallery(name: String, mime: String, write: (OutputStream) -> Unit): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Glow3D")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            contentResolver.openOutputStream(uri)?.use { write(it) } ?: throw IllegalStateException("no stream")
        } catch (e: Throwable) {
            contentResolver.delete(uri, null, null)
            throw e
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        return uri
    }

    private fun askShare(uri: Uri, mime: String, message: String) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton("مشاركة") { _, _ ->
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(send, "مشاركة"))
            }
            .setNegativeButton("تمام", null)
            .show()
    }
}
