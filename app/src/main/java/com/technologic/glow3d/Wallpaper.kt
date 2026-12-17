package com.technologic.glow3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/** Saves / loads what the live wallpaper shows. */
object WallpaperStore {

    private fun dir(ctx: Context) = File(ctx.filesDir, "wallpaper").apply { mkdirs() }

    fun save(ctx: Context, photo: Bitmap, person: Bitmap, s: EffectSettings, clock: Boolean) {
        val d = dir(ctx)
        File(d, "photo.png").outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        File(d, "person.png").outputStream().use { person.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val bd = File(d, "backdrop.jpg")
        val b = s.backdrop
        if (b != null && !b.isRecycled) bd.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        else bd.delete()
        ctx.getSharedPreferences("wallpaper", Context.MODE_PRIVATE).edit()
            .putString("style", s.style.name)
            .putFloat("hue", s.customHue)
            .putFloat("intensity", s.intensity)
            .putFloat("halo", s.halo)
            .putFloat("depth", s.depth)
            .putFloat("bg", s.bgBright)
            .putBoolean("pop", s.popOut)
            .putString("particles", s.particles.name)
            .putFloat("brightness", s.brightness)
            .putFloat("contrast", s.contrast)
            .putFloat("saturation", s.saturation)
            .putFloat("warmth", s.warmth)
            .putFloat("bgBlur", s.bgBlur)
            .putFloat("vignette", s.vignette)
            .putBoolean("clock", clock)
            .putLong("stamp", System.currentTimeMillis())
            .apply()
    }

    fun stamp(ctx: Context): Long =
        ctx.getSharedPreferences("wallpaper", Context.MODE_PRIVATE).getLong("stamp", 0L)

    fun showClock(ctx: Context): Boolean =
        ctx.getSharedPreferences("wallpaper", Context.MODE_PRIVATE).getBoolean("clock", true)

    fun load(ctx: Context): GlowRenderer? {
        val d = dir(ctx)
        val pf = File(d, "photo.png")
        val ff = File(d, "person.png")
        if (!pf.exists() || !ff.exists()) return null
        val opts = BitmapFactory.Options().apply { inMutable = true }
        val photo = BitmapFactory.decodeFile(pf.absolutePath, opts) ?: return null
        val person = BitmapFactory.decodeFile(ff.absolutePath, opts) ?: return null
        val p = ctx.getSharedPreferences("wallpaper", Context.MODE_PRIVATE)
        val s = EffectSettings().apply {
            style = runCatching { GlowStyle.valueOf(p.getString("style", "NEON")!!) }.getOrDefault(GlowStyle.NEON)
            customHue = p.getFloat("hue", 190f)
            intensity = p.getFloat("intensity", 0.8f)
            halo = p.getFloat("halo", 0.35f)
            depth = p.getFloat("depth", 1f)
            bgBright = p.getFloat("bg", 0.62f)
            popOut = p.getBoolean("pop", false)
            brightness = p.getFloat("brightness", 0f)
            contrast = p.getFloat("contrast", 1f)
            saturation = p.getFloat("saturation", 1f)
            warmth = p.getFloat("warmth", 0f)
            bgBlur = p.getFloat("bgBlur", 0f)
            vignette = p.getFloat("vignette", 0f)
            particles = runCatching { ParticleType.valueOf(p.getString("particles", "NONE")!!) }.getOrDefault(ParticleType.NONE)
            val bd = File(d, "backdrop.jpg")
            backdrop = if (bd.exists()) BitmapFactory.decodeFile(bd.absolutePath) else null
        }
        return GlowRenderer(photo, person, s).apply { cover = true }
    }
}

/** Live wallpaper: the 3D photo moves with the phone, with a big clock behind the person. */
class GlowWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = GlowEngine()

    inner class GlowEngine : Engine(), SensorEventListener {
        private val handler = Handler(Looper.getMainLooper())
        private var renderer: GlowRenderer? = null
        private var loadedStamp = -1L
        private var visible = false
        private var showClock = true
        private val sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        private var baseX = 0f
        private var baseY = 0f
        private var hasBase = false
        private var targetX = 0f
        private var targetY = 0f
        private var curX = 0f
        private var curY = 0f
        private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val dateFmt = SimpleDateFormat("EEEE d MMMM", Locale("ar"))
        private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
        }
        private val frameRunnable = Runnable { drawFrame() }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            if (v) {
                val st = WallpaperStore.stamp(this@GlowWallpaperService)
                if (st != loadedStamp) reload(st)
                val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
                    ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                if (sensor != null) sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
                handler.post(frameRunnable)
            } else {
                sensorManager.unregisterListener(this)
                handler.removeCallbacks(frameRunnable)
            }
        }

        private fun reload(st: Long) {
            loadedStamp = st
            showClock = WallpaperStore.showClock(this@GlowWallpaperService)
            Thread {
                val r = try { WallpaperStore.load(this@GlowWallpaperService) } catch (e: Throwable) { null }
                handler.post { renderer = r; if (visible) drawFrame() }
            }.start()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(frameRunnable)
            sensorManager.unregisterListener(this)
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            handler.removeCallbacks(frameRunnable)
            sensorManager.unregisterListener(this)
            super.onDestroy()
        }

        override fun onSensorChanged(event: SensorEvent) {
            val gx = event.values[0] / 9.81f
            val gy = event.values[1] / 9.81f
            if (!hasBase) { baseX = gx; baseY = gy; hasBase = true }
            baseX += (gx - baseX) * 0.008f
            baseY += (gy - baseY) * 0.008f
            targetX = ((baseX - gx) * 3.2f).coerceIn(-1f, 1f)
            targetY = ((gy - baseY) * 3.2f).coerceIn(-1f, 1f)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

        private fun drawFrame() {
            if (!visible) return
            val holder = surfaceHolder
            val canvas = try { holder.lockHardwareCanvas() } catch (e: Throwable) { null } ?: return
            try {
                val w = canvas.width.toFloat()
                val h = canvas.height.toFloat()
                canvas.drawColor(Color.rgb(10, 10, 18))
                val r = renderer
                if (r != null) {
                    val t = SystemClock.uptimeMillis()
                    val sway = 0.10f * sin((t % 6000L) / 6000.0 * 2.0 * PI).toFloat()
                    curX += (targetX + sway - curX) * 0.12f
                    curY += (targetY - curY) * 0.12f
                    val phase = (t % 3200L) / 3200f
                    r.draw(canvas, w, h, curX, curY, phase, exportMode = true,
                        underPerson = if (showClock) { c, frame -> drawClock(c, w, h, frame) } else null)
                }
            } finally {
                try { holder.unlockCanvasAndPost(canvas) } catch (ignored: Throwable) {}
            }
            handler.removeCallbacks(frameRunnable)
            if (visible) handler.postDelayed(frameRunnable, 33)
        }

        private fun drawClock(c: Canvas, w: Float, h: Float, frame: RectF) {
            val now = Date()
            clockPaint.textSize = w * 0.30f
            clockPaint.setShadowLayer(w * 0.02f, 0f, 0f, Color.argb(160, 0, 0, 0))
            val y = h * 0.30f
            c.drawText(timeFmt.format(now), w / 2f, y, clockPaint)
            datePaint.textSize = w * 0.055f
            datePaint.setShadowLayer(w * 0.01f, 0f, 0f, Color.argb(160, 0, 0, 0))
            c.drawText(dateFmt.format(now), w / 2f, y - w * 0.27f, datePaint)
        }
    }
}
