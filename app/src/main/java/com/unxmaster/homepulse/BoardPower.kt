package com.unxmaster.homepulse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import java.time.LocalTime

internal fun Context.observeAlwaysOn(
    settings: BoardSettings,
    screenSaver: Boolean,
    onChange: (Boolean) -> Unit,
): BroadcastReceiver {
    val battery = getSystemService(BatteryManager::class.java)
    var last: Boolean? = null
    fun refresh() {
        val awake = settings.allowsAlwaysOn(battery.isCharging, LocalTime.now(), screenSaver)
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
    return receiver
}
