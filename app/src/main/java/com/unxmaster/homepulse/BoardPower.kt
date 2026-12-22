package com.unxmaster.homepulse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.Window
import androidx.core.content.ContextCompat
import java.time.LocalTime

internal fun Context.observeBoardPower(
    window: Window,
    settings: BoardSettings,
    screenSaver: Boolean,
    now: () -> LocalTime = LocalTime::now,
    onChange: (Boolean) -> Unit,
): () -> Unit {
    val battery = getSystemService(BatteryManager::class.java)
    val brightness = if (settings.brightnessMode == BrightnessMode.Adaptive) {
        BoardBrightness(window, settings).takeIf { it.start() }
    } else null
    var last: Boolean? = null
    fun refresh() {
        val time = now()
        val awake = settings.allowsAlwaysOn(battery.isCharging, time, screenSaver, canDim = brightness != null)
        brightness?.setDimmed(settings.dimDuringSleep && settings.inSleepHours(time))
        if (last != awake) {
            last = awake
            onChange(awake)
        }
    }
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }
    val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
        if (settings.sleepEnabled) {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
    }
    ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    refresh()
    return {
        unregisterReceiver(receiver)
        brightness?.stop()
    }
}
