package com.technologic.glow3d

import android.content.Context
import android.graphics.Canvas
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Shows the 3D effect live; moves with the phone tilt or with the finger. */
class Glow3DView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), SensorEventListener {

    var renderer: GlowRenderer? = null
        set(value) {
            field = value
            invalidate()
        }

    /** When set, a tap calls this with the tapped point in photo pixels (to choose a person). */
    var onTapPhoto: ((Float, Float) -> Unit)? = null

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var baseX = 0f
    private var baseY = 0f
    private var hasBase = false
    private var targetX = 0f
    private var targetY = 0f
    private var curX = 0f
    private var curY = 0f

    private var touching = false
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var moved = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensor != null) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onDetachedFromWindow() {
        sensorManager.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (touching) return
        val gx = event.values[0] / 9.81f
        val gy = event.values[1] / 9.81f
        if (!hasBase) {
            baseX = gx; baseY = gy; hasBase = true
        }
        // slowly re-center on how the phone is being held
        baseX += (gx - baseX) * 0.008f
        baseY += (gy - baseY) * 0.008f
        targetX = ((baseX - gx) * 3.2f).coerceIn(-1f, 1f)
        targetY = ((gy - baseY) * 3.2f).coerceIn(-1f, 1f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val r = renderer ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                moved = false
                touchStartX = event.x
                touchStartY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - touchStartX) > 20f || abs(event.y - touchStartY) > 20f) moved = true
                targetX = ((event.x - touchStartX) / (width * 0.35f)).coerceIn(-1f, 1f)
                targetY = ((event.y - touchStartY) / (height * 0.35f)).coerceIn(-1f, 1f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                targetX = 0f
                targetY = 0f
                val tap = onTapPhoto
                if (event.actionMasked == MotionEvent.ACTION_UP && !moved && tap != null) {
                    val t = r.personTransform(width.toFloat(), height.toFloat(), 0f, 0f, false)
                    tap((event.x - t[1]) / t[0], (event.y - t[2]) / t[0])
                }
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = renderer ?: return
        val t = SystemClock.uptimeMillis()
        // gentle idle sway so it feels alive even when the phone is still
        val sway = 0.12f * sin((t % 6000L) / 6000.0 * 2.0 * PI).toFloat()
        curX += (targetX + sway - curX) * 0.14f
        curY += (targetY - curY) * 0.14f
        val phase = (t % 3200L) / 3200f
        r.draw(canvas, width.toFloat(), height.toFloat(), curX, curY, phase)
        postInvalidateOnAnimation()
    }
}
