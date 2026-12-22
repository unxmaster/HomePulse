package com.unxmaster.homepulse

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import java.io.Serializable

data class ClockTarget(val packageName: String?, val label: String) : Serializable

internal sealed interface ClockTime {
    data class Running(val deadlineMillis: Long) : ClockTime
    data class Paused(val seconds: Int?, val atMillis: Long) : ClockTime
    data class Removed(val atMillis: Long) : ClockTime
}

internal data class ClockUpdate(val key: String, val time: ClockTime)

private val duration = Regex("""(?<![\d:])(?:(\d{1,2}):)?([0-5]?\d):([0-5]\d)(?![\d:])""")
private val pausedText = Regex("""\bpaused\b""", RegexOption.IGNORE_CASE)

private fun clockTime(
    fields: List<String>,
    actions: List<String>,
    deadlineMillis: Long?,
    postedMillis: Long,
): ClockTime? {
    val paused = actions.any { it.equals("Resume", ignoreCase = true) } || fields.any(pausedText::containsMatchIn)
    if (!paused && deadlineMillis != null) return ClockTime.Running(deadlineMillis)

    val match = fields.firstNotNullOfOrNull { duration.find(it) }
    val displayed = match?.destructured?.let { (h, m, s) ->
        h.ifEmpty { "0" }.toInt() * 3600 + m.toInt() * 60 + s.toInt()
    }
    if (paused) {
        val seconds = displayed ?: deadlineMillis?.let { ((it - postedMillis + 999) / 1_000).toInt() }
        return ClockTime.Paused(seconds?.takeIf { it > 0 }, postedMillis)
    }
    // A time of day alone isn't evidence of a countdown.
    if (displayed != null && actions.any { it.equals("Pause", ignoreCase = true) }) {
        return ClockTime.Running(postedMillis + displayed * 1_000L)
    }
    return null
}

internal class ClockWatch(val target: ClockTarget, initialKey: String?) {
    private var key = initialKey
    private val latest = MutableStateFlow<ClockUpdate?>(null)

    suspend fun observe(onUpdate: (ClockUpdate?) -> Unit) {
        latest.collectLatest { update ->
            // DeskClock hides its notification while open. Give it time to repost on return.
            if (update?.time is ClockTime.Removed) delay(1_500)
            onUpdate(update)
        }
    }

    fun posted(
        notificationKey: String,
        fields: List<String>,
        actions: List<String>,
        deadlineMillis: Long?,
        postedMillis: Long,
    ) {
        val matchesLabel = fields.any { it.contains(target.label) }
        if (!matchesLabel && key != notificationKey) return
        val time = clockTime(fields, actions, deadlineMillis, postedMillis)
        // Some clocks replace the timer label with "Paused" until the timer resumes.
        val replacedLabel = time is ClockTime.Paused && fields.all { field ->
            val text = field.replace(duration, "").trim()
            text.isEmpty() || text.equals("Paused", true) || text.equals("Timer paused", true)
        }
        if (time == null || (!matchesLabel && !replacedLabel)) {
            if (key == notificationKey) {
                key = null
                latest.value = null
            }
            return
        }
        key = notificationKey
        latest.value = ClockUpdate(notificationKey, time)
    }

    fun removed(notificationKey: String, cancelledByClock: Boolean, now: Long) {
        if (key != notificationKey) return
        latest.value = if (cancelledByClock) ClockUpdate(notificationKey, ClockTime.Removed(now)) else null
    }

    fun disconnected() {
        latest.value = null
    }
}

internal fun BoardTimer.reconcile(update: ClockUpdate, now: Long): BoardTimer? {
    return when (val time = update.time) {
        is ClockTime.Running -> {
            val remaining = (time.deadlineMillis - now).coerceAtLeast(0)
            val total = maxOf(durationSeconds, ((remaining + 999) / 1_000).toInt())
            copy(
                durationSeconds = total,
                startedAtMillis = time.deadlineMillis - total * 1_000L,
                notificationKey = update.key,
                pausedSeconds = null,
            )
        }
        is ClockTime.Paused -> {
            val seconds = time.seconds ?: remainingSeconds(time.atMillis)
            copy(durationSeconds = maxOf(durationSeconds, seconds), notificationKey = update.key, pausedSeconds = seconds)
        }
        is ClockTime.Removed -> takeIf { remainingSeconds(time.atMillis) == 0 }
    }
}
