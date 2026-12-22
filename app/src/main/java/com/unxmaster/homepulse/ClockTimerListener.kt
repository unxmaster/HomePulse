package com.unxmaster.homepulse

import android.app.Notification
import android.content.res.Resources
import android.os.Process
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.InflateException
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.view.allViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class ClockTimerListener : NotificationListenerService() {
    internal companion object {
        val watch = MutableStateFlow<ClockWatch?>(null)
    }

    private var subscription: Job? = null

    override fun onListenerConnected() {
        subscription?.cancel()
        subscription = CoroutineScope(Dispatchers.Main.immediate).launch {
            watch.collect { current ->
                if (current?.target?.packageName != null) {
                    try {
                        activeNotifications.forEach { onNotificationPosted(it) }
                    } catch (error: SecurityException) {
                        Log.w("HomePulse", "Clock notification access was revoked", error)
                        current.disconnected()
                    }
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        subscription?.cancel()
        subscription = null
        watch.value?.disconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val current = watch.value ?: return
        if (sbn.user != Process.myUserHandle() || sbn.packageName != current.target.packageName) return

        val notification = sbn.notification
        val extras = notification.extras
        val fields = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_TITLE),
            extras.getCharSequence(Notification.EXTRA_TEXT),
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
        ).mapTo(mutableListOf()) { it.toString() }
        val offset = SystemClock.elapsedRealtime() - System.currentTimeMillis()
        val deadline = if (notification.`when` > 0 && extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) &&
            extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        ) {
            notification.`when` + offset
        } else {
            notification.customDeadline(sbn.packageName, fields)
        }
        current.posted(
            sbn.key, fields, notification.actions.orEmpty().map { it.title.toString() },
            deadline, sbn.postTime + offset,
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        val current = watch.value ?: return
        if (sbn.user != Process.myUserHandle() || sbn.packageName != current.target.packageName) return
        val cancelledByClock = reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL
        current.removed(sbn.key, cancelledByClock, SystemClock.elapsedRealtime())
    }

    // DeskClock renders the label and countdown in a custom notification instead of extras.
    @Suppress("DEPRECATION")
    private fun Notification.customDeadline(clockPackage: String, fields: MutableList<String>): Long? {
        val content = contentView ?: bigContentView ?: return null
        if (content.`package` != clockPackage) return null
        val root = try {
            content.apply(this@ClockTimerListener, FrameLayout(this@ClockTimerListener))
        } catch (error: RemoteViews.ActionException) {
            Log.w("HomePulse", "Unsupported Clock timer view", error)
            return null
        } catch (error: InflateException) {
            Log.w("HomePulse", "Unable to inflate Clock timer layout", error)
            return null
        } catch (error: Resources.NotFoundException) {
            Log.w("HomePulse", "Clock timer resources unavailable", error)
            return null
        } catch (error: SecurityException) {
            Log.w("HomePulse", "Clock timer layout access denied", error)
            return null
        }
        val views = root.allViews.filterIsInstance<TextView>().toList()
        fields.addAll(views.filterNot { it is Chronometer }.map { it.text.toString() })
        val countdown = views.filterIsInstance<Chronometer>().singleOrNull { it.isCountDown } ?: return null
        // DeskClock adds a second to compensate for Android's round-down Chronometer.
        return countdown.base - if (channelId == "TimerModelNotification") 1_000 else 0
    }
}
