package com.technologic.glow3d

import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var glowView: Glow3DView
    private lateinit var hint: TextView
    private lateinit var selectHint: TextView
    private lateinit var busy: View
    private lateinit var busyText: TextView
    private lateinit var panel: FrameLayout
    private lateinit var tabsRow: LinearLayout
    private lateinit var btnPerson: Button

    private val worker = Executors.newSingleThreadExecutor()
    private val settings = EffectSettings()
    private var renderer: GlowRenderer? = null
    private var photo: Bitmap? = null
    private var cut: CutResult? = null
    private var person: Bitmap? = null
    private var working = false
    private var selecting = false
    private var currentTab = 0
    private var currentBackdrop = Backdrop.ORIGINAL
    private var pendingMusic: MusicChoice = MusicChoice.NONE

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadPhoto(uri)
    }
    private val pickBackdrop = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadBackdropFromGallery(uri)
    }
    private val pickMusic = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) makeVideo(MusicChoice.PHONE, uri)
    }

    // ======================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        glowView = findViewById(R.id.glowView)
        hint = findViewById(R.id.hint)
        selectHint = findViewById(R.id.selectHint)
        busy = findViewById(R.id.busy)
        busyText = findViewById(R.id.busyText)
        panel = findViewById(R.id.panel)
        tabsRow = findViewById(R.id.tabs)
        btnPerson = findViewById(R.id.btnPerson)

        findViewById<Button>(R.id.btnPick).setOnClickListener { if (!working) pickImage.launch("image/*") }
        findViewById<Button>(R.id.btnAbout).setOnClickListener { showAbout() }
        btnPerson.setOnClickListener { togglePersonSelect() }

        buildTabs()
        showTab(0)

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

    // ======================================================================
    // small UI helpers

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun chip(text: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextColor(Color.rgb(242, 242, 247))
        textSize = 14f
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(14), 0, dp(14), 0)
        setBackgroundResource(R.drawable.btn_bg)
        stateListAnimator = null
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)
        ).apply { marginEnd = dp(6) }
    }

    private fun chipRow(buttons: List<Button>): HorizontalScrollView {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.forEach { row.addView(it) }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.rgb(138, 138, 160))
        textSize = 13f
        setPadding(dp(4), dp(6), dp(4), dp(2))
    }

    private fun slider(title: String, value: Float, lo: Float, hi: Float, onChange: (Float) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val lbl = label(title)
        val bar = SeekBar(this).apply {
            max = 100
            progress = (((value - lo) / (hi - lo)) * 100).toInt().coerceIn(0, 100)
            progressTintList = ColorStateList.valueOf(Color.rgb(0, 229, 255))
            thumbTintList = ColorStateList.valueOf(Color.rgb(255, 201, 74))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) onChange(lo + (hi - lo) * p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        box.addView(lbl)
        box.addView(bar)
        return box
    }

    private fun column(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
    }

    // ======================================================================
    // tabs

    private val tabNames = listOf("🎨 ستايل", "🎚️ تحكم", "🛠️ تعديل", "🌄 خلفية", "✨ مؤثرات", "💾 حفظ")
    private val tabButtons = ArrayList<Button>()

    private fun buildTabs() {
        tabNames.forEachIndexed { i, name ->
            val b = Button(this).apply {
                text = name
                isAllCaps = false
                textSize = 12f
                setTextColor(Color.rgb(242, 242, 247))
                setBackgroundResource(R.drawable.btn_bg)
                stateListAnimator = null
                minWidth = 0
                minimumWidth = 0
                setPadding(0, 0, 0, 0)
                setOnClickListener { showTab(i) }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = dp(2); marginEnd = dp(2)
                }
            }
            tabButtons.add(b)
            tabsRow.addView(b)
        }
    }

    private fun showTab(i: Int) {
        currentTab = i
        tabButtons.forEachIndexed { j, b -> b.isSelected = j == i }
        panel.removeAllViews()
        panel.addView(
            when (i) {
                0 -> stylePanel()
                1 -> controlPanel()
                2 -> adjustPanel()
                3 -> backdropPanel()
                4 -> particlePanel()
                else -> savePanel()
            }
        )
    }

    private fun stylePanel(): View {
        val buttons = ArrayList<Button>()
        val hueBox = slider("🎨 اختار لونك", settings.customHue, 0f, 360f) { settings.customHue = it }
        hueBox.visibility = if (settings.style == GlowStyle.CUSTOM) View.VISIBLE else View.GONE
        GlowStyle.values().forEach { st ->
            buttons.add(chip(st.label) {
                settings.style = st
                buttons.forEachIndexed { k, b -> b.isSelected = GlowStyle.values()[k] == st }
                hueBox.visibility = if (st == GlowStyle.CUSTOM) View.VISIBLE else View.GONE
            }.apply { isSelected = settings.style == st })
        }
        // rainbow strip under the hue slider
        val strip = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)
            ).apply { cornerRadius = dp(4).toFloat() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply {
                marginStart = dp(16); marginEnd = dp(16)
            }
        }
        (hueBox as LinearLayout).addView(strip)
        return column(label("اختار ستايل اللمعان:"), chipRow(buttons), hueBox)
    }

    private fun controlPanel(): View {
        val pop = chip("🖼️ خروج من الإطار") {}
        pop.isSelected = settings.popOut
        pop.setOnClickListener {
            settings.popOut = !settings.popOut
            pop.isSelected = settings.popOut
        }
        return column(
            slider("💡 قوة اللمعان", settings.intensity, 0f, 1.5f) { settings.intensity = it },
            slider("⭕ حجم الهالة", settings.halo, 0f, 1f) { settings.halo = it },
            slider("🧊 عمق الـ 3D", settings.depth, 0f, 2f) { settings.depth = it },
            slider("🌗 إضاءة الخلفية", settings.bgBright, 0.15f, 1f) { settings.bgBright = it },
            chipRow(listOf(pop))
        )
    }

    private fun adjustPanel(): View {
        val reset = chip("↺ رجّع الأصلي") {
            settings.resetAdjustments()
            showTab(2)
        }
        return column(
            slider("☀️ السطوع", settings.brightness, -0.4f, 0.4f) { settings.brightness = it },
            slider("◐ التباين", settings.contrast, 0.6f, 1.6f) { settings.contrast = it },
            slider("🎨 تشبّع الألوان", settings.saturation, 0f, 2f) { settings.saturation = it },
            slider("🌡️ دفء الألوان (أزرق ← برتقالي)", settings.warmth, -1f, 1f) { settings.warmth = it },
            slider("🌫️ تغبيش الخلفية (بورتريه)", settings.bgBlur, 0f, 1f) { settings.bgBlur = it },
            slider("🔲 تعتيم الأطراف", settings.vignette, 0f, 1f) { settings.vignette = it },
            slider("🌗 إضاءة الخلفية", settings.bgBright, 0.15f, 1f) { settings.bgBright = it },
            chipRow(listOf(reset))
        )
    }

    private fun backdropPanel(): View {
        val buttons = ArrayList<Button>()
        Backdrop.values().forEach { bd ->
            buttons.add(chip(bd.label) {
                if (bd == Backdrop.GALLERY) {
                    if (needPhoto() != null) pickBackdrop.launch("image/*")
                } else {
                    setBackdrop(bd)
                }
                buttons.forEachIndexed { k, b -> b.isSelected = Backdrop.values()[k] == bd }
            }.apply { isSelected = currentBackdrop == bd })
        }
        return column(
            label("غيّر خلفية الصورة (الشخص بيفضل زي ما هو):"),
            chipRow(buttons),
            label("💡 الخلفية بتتحرك عكس الشخص فبيبان ثري دي أكتر")
        )
    }

    private fun particlePanel(): View {
        val buttons = ArrayList<Button>()
        ParticleType.values().forEach { pt ->
            buttons.add(chip(pt.label) {
                settings.particles = pt
                buttons.forEachIndexed { k, b -> b.isSelected = ParticleType.values()[k] == pt }
            }.apply { isSelected = settings.particles == pt })
        }
        return column(label("مؤثرات بتتطاير حوالين الشخص:"), chipRow(buttons))
    }

    private fun savePanel(): View {
        val grid = GridLayout(this).apply { columnCount = 3 }
        fun add(text: String, action: () -> Unit) {
            val b = Button(this).apply {
                this.text = text
                isAllCaps = false
                textSize = 13f
                setTextColor(Color.rgb(242, 242, 247))
                setBackgroundResource(R.drawable.btn_bg)
                stateListAnimator = null
                minWidth = 0
                minimumWidth = 0
                setOnClickListener { action() }
            }
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                height = dp(48)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            grid.addView(b, lp)
        }
        add("💾 صورة") { savePicture() }
        add("🎞️ GIF") { saveGif() }
        add("🎬 فيديو") { askMusic() }
        add("🏷️ استيكر") { makeSticker() }
        add("🎭 استيكر متحرك") { makeAnimatedSticker() }
        add("🖥️ خلفية متحركة") { setLiveWallpaper() }
        add("📲 واتساب (${StickerPack.STATIC.count(this)})") { addPackToWhatsApp(StickerPack.STATIC) }
        add("📲 متحرك (${StickerPack.ANIMATED.count(this)})") { addPackToWhatsApp(StickerPack.ANIMATED) }
        add("🖼️ خلفية ثابتة") { setStaticWallpaper() }
        return grid
    }

    private fun refreshSaveTab() {
        if (currentTab == 5) showTab(5)
    }

    // ======================================================================
    // busy / messages

    private fun showBusy(text: String?) {
        working = text != null
        busy.visibility = if (text != null) View.VISIBLE else View.GONE
        if (text != null) busyText.text = text
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun needPhoto(): GlowRenderer? {
        val r = renderer
        if (r == null) {
            toast("اختار صورة الأول 📷")
            return null
        }
        if (working) return null
        return r
    }

    private fun showAbout() {
        val msg = """
            Glow 3D — الإصدار 2.0

            صورتك ثري دي منوّرة زي آيفون 16 ✨
            لمعان • خلفيات • مؤثرات • GIF • فيديو • استيكرات • خلفية للموبايل

            © 2026 Techno Logic
            جميع الحقوق محفوظة

            البرمجة والتطوير:
            Haytham Elsaadany

            📞 01223999366
            📞 01066774623
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("عن البرنامج")
            .setMessage(msg)
            .setPositiveButton("📞 اتصال") { _, _ ->
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:01223999366")))
            }
            .setNeutralButton("💬 واتساب") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/201223999366")))
                } catch (e: ActivityNotFoundException) {
                    toast("واتساب مش متسطب")
                }
            }
            .setNegativeButton("تمام", null)
            .show()
    }

    // ======================================================================
    // load + cut out + build

    private fun loadPhoto(uri: Uri) {
        if (selecting) togglePersonSelect()
        showBusy("بحدد الأشخاص في الصورة...")
        worker.execute {
            val p = try {
                decode(uri, MAX_PHOTO)
            } catch (e: Throwable) {
                null
            }
            if (p == null) {
                runOnUiThread { showBusy(null); toast("مش قادر أفتح الصورة دي") }
                return@execute
            }
            PersonCutter.cut(p) { result, err ->
                if (result == null) {
                    runOnUiThread { showBusy(null); toast(err ?: "مش لاقي أشخاص في الصورة") }
                } else {
                    photo = p
                    cut = result
                    // keep a chosen ready-made background, but a gallery one belongs to the old photo too
                    worker.execute {
                        if (currentBackdrop != Backdrop.ORIGINAL && currentBackdrop != Backdrop.GALLERY) {
                            settings.backdrop = currentBackdrop.make(p.width, p.height)
                        }
                    }
                    buildRenderer(result.foreground, "بجهّز التأثير...")
                }
            }
        }
    }

    private fun buildRenderer(personBmp: Bitmap, message: String) {
        val p = photo ?: return
        runOnUiThread { showBusy(message) }
        worker.execute {
            val r = try {
                GlowRenderer(p, personBmp, settings)
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                showBusy(null)
                if (r == null) {
                    toast("الصورة كبيرة جداً، جرّب صورة تانية")
                } else {
                    person = personBmp
                    renderer = r
                    glowView.renderer = r
                    hint.visibility = View.GONE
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

    // ======================================================================
    // choose one person

    private fun togglePersonSelect() {
        if (selecting) {
            selecting = false
            glowView.onTapPhoto = null
            selectHint.visibility = View.GONE
            btnPerson.isSelected = false
            btnPerson.text = "👤 اختار شخص"
            return
        }
        if (needPhoto() == null) return
        val subjects = cut?.subjects ?: emptyList()
        if (subjects.size < 2) {
            toast("البرنامج لاقي شخص واحد بس في الصورة دي")
            return
        }
        selecting = true
        selectHint.visibility = View.VISIBLE
        btnPerson.isSelected = true
        btnPerson.text = "👥 الكل"
        btnPerson.setOnClickListener {
            if (selecting) {
                // back to everybody
                val c = cut
                togglePersonSelect()
                if (c != null && person !== c.foreground) buildRenderer(c.foreground, "برجّع كل الأشخاص...")
            } else togglePersonSelect()
        }
        glowView.onTapPhoto = { x, y -> pickSubjectAt(x, y) }
    }

    private fun pickSubjectAt(x: Float, y: Float) {
        val c = cut ?: return
        val p = photo ?: return
        val ix = x.toInt()
        val iy = y.toInt()
        var chosen: Bitmap? = null
        if (ix in 0 until p.width && iy in 0 until p.height) {
            chosen = c.subjects.firstOrNull { (it.getPixel(ix, iy) ushr 24) > 60 }
        }
        if (chosen == null) {
            toast("المس الشخص نفسه 👆")
            return
        }
        buildRenderer(chosen, "بنوّر الشخص ده...")
    }

    // ======================================================================
    // backgrounds

    private fun setBackdrop(bd: Backdrop) {
        currentBackdrop = bd
        val p = photo
        if (bd == Backdrop.ORIGINAL || p == null) {
            settings.backdrop = null
            return
        }
        showBusy("بجهّز الخلفية...")
        worker.execute {
            val b = try { bd.make(p.width, p.height) } catch (e: Throwable) { null }
            runOnUiThread {
                showBusy(null)
                settings.backdrop = b
            }
        }
    }

    private fun loadBackdropFromGallery(uri: Uri) {
        currentBackdrop = Backdrop.GALLERY
        showBusy("بجهّز الخلفية...")
        worker.execute {
            val b = try { decode(uri, MAX_PHOTO) } catch (e: Throwable) { null }
            runOnUiThread {
                showBusy(null)
                if (b == null) toast("مش قادر أفتح الصورة دي") else settings.backdrop = b
            }
        }
    }

    // ======================================================================
    // save picture / GIF

    private fun savePicture() {
        val r = needPhoto() ?: return
        showBusy("بحفظ الصورة...")
        worker.execute {
            val uri = try {
                val bmp = r.renderBitmap(max(r.width, r.height), 0f, 0f, STILL_PHASE)
                saveToGallery("Glow3D_${System.currentTimeMillis()}.png", "image/png", false) {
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
                saveToGallery("Glow3D_${System.currentTimeMillis()}.gif", "image/gif", false) { os ->
                    val enc = GifEncoder(BufferedOutputStream(os), w, h, 90)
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

    // ======================================================================
    // video

    private fun askMusic() {
        if (needPhoto() == null) return
        val choices = MusicChoice.values()
        AlertDialog.Builder(this)
            .setTitle("🎬 فيديو — اختار الصوت")
            .setItems(choices.map { it.label }.toTypedArray()) { _, which ->
                val m = choices[which]
                pendingMusic = m
                if (m == MusicChoice.PHONE) pickMusic.launch("audio/*") else makeVideo(m, null)
            }
            .show()
    }

    private fun makeVideo(music: MusicChoice, musicUri: Uri?) {
        val r = needPhoto() ?: return
        showBusy("بعمل الفيديو...")
        worker.execute {
            val uri = try {
                val tmp = File(cacheDir, "glow3d_video.mp4")
                VideoMaker.make(this, r, music, musicUri, tmp) { pct ->
                    runOnUiThread { busyText.text = "بعمل الفيديو... $pct%" }
                }
                val u = saveToGallery("Glow3D_${System.currentTimeMillis()}.mp4", "video/mp4", true) { os ->
                    tmp.inputStream().use { it.copyTo(os) }
                }
                tmp.delete()
                u
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                showBusy(null)
                if (uri != null) askShare(uri, "video/mp4", "الفيديو اتحفظ ✅ (Movies/Glow3D)\nينفع ستوري واتساب وانستجرام")
                else toast("حصلت مشكلة في عمل الفيديو")
            }
        }
    }

    // ======================================================================
    // stickers

    private fun glowForSticker(): Int? {
        if (settings.style == GlowStyle.SOFT) return null
        val c = IntArray(2)
        settings.style.colorsAt(0.25f, settings.customHue, c)
        return c[0]
    }

    private fun makeSticker() {
        val r = needPhoto() ?: return
        showBusy("بعمل الاستيكر...")
        val glow = glowForSticker()
        worker.execute {
            val result = try {
                val sticker = StickerStore.makeSticker(r.personEnhanced, glow)
                val added = StickerStore.addToPack(this, StickerPack.STATIC, StickerStore.encodeStaticSticker(sticker), sticker)
                saveToGallery("Glow3D_sticker_${System.currentTimeMillis()}.png", "image/png", false) {
                    sticker.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                sticker.recycle()
                added
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                showBusy(null)
                afterSticker(result, StickerPack.STATIC)
            }
        }
    }

    private fun makeAnimatedSticker() {
        val r = needPhoto() ?: return
        showBusy("بعمل الاستيكر المتحرك...")
        val glow = glowForSticker()
        worker.execute {
            val result = try {
                val webp = StickerStore.makeAnimatedSticker(r.personEnhanced, settings)
                val tray = StickerStore.makeSticker(r.personEnhanced, glow)
                val added = StickerStore.addToPack(this, StickerPack.ANIMATED, webp, tray)
                tray.recycle()
                saveToGallery("Glow3D_anim_${System.currentTimeMillis()}.webp", "image/webp", false) {
                    it.write(webp)
                }
                added
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                showBusy(null)
                afterSticker(result, StickerPack.ANIMATED)
            }
        }
    }

    private fun afterSticker(result: Boolean?, pack: StickerPack) {
        refreshSaveTab()
        when (result) {
            null -> toast("حصلت مشكلة في عمل الاستيكر")
            false -> toast("الباكدج مليانة (${StickerStore.MAX_STICKERS} استيكر)")
            true -> {
                val n = pack.count(this)
                val left = StickerStore.MIN_STICKERS - n
                toast(
                    if (left > 0) "الاستيكر اتعمل ✅ ($n) — اعمل $left كمان عشان تقدر تضيفهم لواتساب"
                    else "الاستيكر اتعمل ✅ — دوس زرار واتساب عشان تضيفه"
                )
            }
        }
    }

    private fun addPackToWhatsApp(pack: StickerPack) {
        val n = pack.count(this)
        if (n < StickerStore.MIN_STICKERS) {
            toast("واتساب محتاج ${StickerStore.MIN_STICKERS} استيكرات على الأقل في الباكدج — عندك $n")
            return
        }
        val i = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
            putExtra("sticker_pack_id", pack.id)
            putExtra("sticker_pack_authority", StickerStore.AUTHORITY)
            putExtra("sticker_pack_name", pack.title)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, 200)
        } catch (e: ActivityNotFoundException) {
            toast("واتساب مش متسطب على الموبايل")
        }
    }

    // ======================================================================
    // wallpapers

    private fun setLiveWallpaper() {
        needPhoto() ?: return
        val p = photo ?: return
        val pr = person ?: return
        AlertDialog.Builder(this)
            .setTitle("🖥️ خلفية متحركة 3D")
            .setMessage("الصورة هتتحرك مع ميل الموبايل.\nتحب ساعة كبيرة تظهر ورا الشخص زي الأيفون؟")
            .setPositiveButton("أيوه بالساعة") { _, _ -> applyLive(p, pr, true) }
            .setNegativeButton("من غير ساعة") { _, _ -> applyLive(p, pr, false) }
            .show()
    }

    private fun applyLive(p: Bitmap, pr: Bitmap, clock: Boolean) {
        showBusy("بجهّز الخلفية...")
        worker.execute {
            val ok = try { WallpaperStore.save(this, p, pr, settings, clock); true } catch (e: Throwable) { false }
            runOnUiThread {
                showBusy(null)
                if (!ok) { toast("حصلت مشكلة"); return@runOnUiThread }
                val comp = ComponentName(this, GlowWallpaperService::class.java)
                try {
                    startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                        putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, comp)
                    })
                    toast("دوس \"تعيين خلفية\" ✅")
                } catch (e: Throwable) {
                    try {
                        startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
                        toast("اختار Glow 3D من القائمة")
                    } catch (e2: Throwable) {
                        toast("الموبايل ده مش بيدعم الخلفيات المتحركة")
                    }
                }
            }
        }
    }

    private fun setStaticWallpaper() {
        needPhoto() ?: return
        val modes = arrayOf(
            "📱 ملء الشاشة (الصورة تتكبّر وتملى الشاشة)",
            "🖼️ الصورة كاملة (من غير قص، والفراغ بخلفية مغبّشة)"
        )
        AlertDialog.Builder(this)
            .setTitle("🖼️ شكل الخلفية")
            .setItems(modes) { _, m -> chooseWallpaperTarget(m == 0) }
            .show()
    }

    private fun chooseWallpaperTarget(fill: Boolean) {
        val r = needPhoto() ?: return
        val options = arrayOf("🏠 الشاشة الرئيسية", "🔒 شاشة القفل", "📱 الاتنين")
        AlertDialog.Builder(this)
            .setTitle("🖼️ تتحط فين؟")
            .setItems(options) { _, which ->
                val flags = when (which) {
                    0 -> WallpaperManager.FLAG_SYSTEM
                    1 -> WallpaperManager.FLAG_LOCK
                    else -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                }
                showBusy("بحط الخلفية بجودة كاملة...")
                worker.execute {
                    val ok = try {
                        val size = realScreenSize()
                        val bmp = r.renderSized(size.first, size.second, fill, STILL_PHASE)
                        val wm = WallpaperManager.getInstance(this)
                        // ask the launcher not to stretch the picture wider than the screen
                        try { wm.suggestDesiredDimensions(size.first, size.second) } catch (e: Throwable) {}
                        wm.setBitmap(bmp, null, false, flags)
                        true
                    } catch (e: Throwable) {
                        false
                    }
                    runOnUiThread {
                        showBusy(null)
                        toast(if (ok) "الخلفية اتغيّرت ✅" else "حصلت مشكلة في تغيير الخلفية")
                    }
                }
            }
            .show()
    }

    /** Full physical screen size in pixels (including status & navigation bars). */
    private fun realScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = windowManager.currentWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(m)
            Pair(m.widthPixels, m.heightPixels)
        }
    }

    companion object {
        /** Photos are kept up to this size (longest side) for sharp results. */
        const val MAX_PHOTO = 2600

        /** Animation moment used for still pictures (no light sweep over the person). */
        const val STILL_PHASE = 0.98f
    }

    private fun saveToGallery(name: String, mime: String, video: Boolean, write: (OutputStream) -> Unit): Uri? {
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val folder = (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Glow3D"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(collection, values) ?: return null
        try {
            contentResolver.openOutputStream(uri)?.use { write(it) } ?: throw IllegalStateException("no stream")
        } catch (e: Throwable) {
            contentResolver.delete(uri, null, null)
            throw e
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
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
