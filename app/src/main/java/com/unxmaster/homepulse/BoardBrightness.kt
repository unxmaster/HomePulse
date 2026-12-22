package com.unxmaster.homepulse

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Window
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Give dim rooms more of the adjustment range; a well-lit room reaches the cap.
internal fun BoardSettings.brightnessPercent(lux: Float): Int {
    val fraction = sqrt(lux.coerceIn(0f, 500f) / 500f)
    return minBrightness + ((maxBrightness - minBrightness) * fraction).roundToInt()
}

internal class BoardBrightness(
    private val window: Window,
    private val settings: BoardSettings,
) : SensorEventListener {
    private val sensors = window.context.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val original = window.attributes.screenBrightness
    private var ambient: Int? = null
    private var dimmed = false
    private var current = 0
    private var target = 0

    fun start(): Boolean {
        val light = sensors.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return false
        return try {
            sensors.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL).also { registered ->
                if (!registered) Log.w("HomePulse", "Light sensor unavailable; following system brightness")
            }
        } catch (error: SecurityException) {
            Log.w("HomePulse", "Light sensor access denied; following system brightness", error)
            false
        }
    }

    fun stop() {
        sensors.unregisterListener(this)
        handler.removeCallbacks(fade)
        window.attributes = window.attributes.apply { screenBrightness = original }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val lux = event.values[0]
        if (!lux.isFinite() || lux < 0) return
        val percent = settings.brightnessPercent(lux)
        ambient = percent
        if (!dimmed) adjust(percent)
    }

    fun setDimmed(enabled: Boolean) {
        if (dimmed == enabled) return
        dimmed = enabled
        val percent = if (enabled) settings.minBrightness else ambient ?: return
        adjust(percent, scheduled = true)
    }

    private fun adjust(percent: Int, scheduled: Boolean = false) {
        if (percent == target) return
        val previous = target
        target = percent
        if (current == 0) {
            applyPercent(target)
            return
        }
        // Don't let noisy readings in the same direction keep restarting the delay.
        if (!scheduled && previous.compareTo(current) == target.compareTo(current)) return
        handler.removeCallbacks(fade)
        if (target != current) handler.postDelayed(fade, if (scheduled) 0 else 2_000)
    }

    private val fade = object : Runnable {
        override fun run() {
            applyPercent(current + (target - current).coerceIn(-1, 1))
            if (current != target) handler.postDelayed(this, 50)
        }
    }

    private fun applyPercent(percent: Int) {
        current = percent
        window.attributes = window.attributes.apply { screenBrightness = percent / 100f }
    }
}
