package com.unxmaster.homepulse

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import java.io.Serializable
import kotlin.math.abs

data class ClockTarget(val packageName: String, val label: String? = null) : Serializable

internal sealed interface ClockTime {
    data class Running(val deadlineMillis: Long) : ClockTime
    data class Paused(val seconds: Int?, val atMillis: Long) : ClockTime
    data object Removed : ClockTime
}

internal data class ClockUpdate(val key: String, val time: ClockTime, val clock: ClockTarget)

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

private fun BoardTimer.matchesDeadline(time: ClockTime, last: ClockTime? = null): Boolean {
    val expected = (last as? ClockTime.Running)?.deadlineMillis ?: (startedAtMillis + durationSeconds * 1_000L)
    return time is ClockTime.Running && abs(time.deadlineMillis - expected) <= 2_500L
}

private fun BoardTimer.matchesHidden(packageName: String, key: String, fields: List<String>, time: ClockTime): Boolean {
    if (clock?.packageName != packageName) return false
    if (clock.label?.let { label -> fields.any { it.contains(label) } } == true) return true
    // DeskClock reuses its notification key for the next countdown.
    return notificationKey == key && (time is ClockTime.Paused || matchesDeadline(time))
}

internal class ClockWatch(private val timer: BoardTimer?, private val hidden: BoardTimer? = null) {
    val target = timer?.clock
    private var key = timer?.notificationKey
    private val latest = MutableStateFlow<ClockUpdate?>(null)

    suspend fun observe(onUpdate: (ClockUpdate?) -> Unit) {
        latest.collectLatest { update ->
            // DeskClock hides its notification while open. Give it time to repost on return.
            if (update?.time == ClockTime.Removed) delay(1_500)
            onUpdate(update)
        }
    }

    fun posted(
        packageName: String,
        notificationKey: String,
        fields: List<String>,
        actions: List<String>,
        deadlineMillis: Long?,
        postedMillis: Long,
        nowMillis: Long = postedMillis,
    ) {
        if (timer != null && target?.packageName != packageName) return
        val time = clockTime(fields, actions, deadlineMillis, postedMillis)
        val clock = when {
            time == null -> null
            timer == null -> {
                if (key != null && key != notificationKey) return
                if (time is ClockTime.Running) {
                    if (time.deadlineMillis <= nowMillis || time.deadlineMillis - postedMillis !in 1..86_400_000L) return
                }
                if (time is ClockTime.Paused && time.seconds == null) return
                if (hidden?.matchesHidden(packageName, notificationKey, fields, time) == true) return
                ClockTarget(packageName)
            }
            target?.label != null && fields.any { it.contains(target.label) } -> target
            key == notificationKey && target?.label == null -> target
            // Some clocks replace the timer label with "Paused" until the timer resumes.
            key == notificationKey && time is ClockTime.Paused && fields.all { field ->
                val text = field.replace(duration, "").trim()
                text.isEmpty() || text.equals("Paused", true) || text.equals("Timer paused", true)
            } -> target
            // Clock can omit EXTRA_MESSAGE initially or strip it when the alarm rings.
            (key == null || key == notificationKey) && timer.matchesDeadline(time, latest.value?.time) &&
                fields.none { "HomePulse #" in it } -> if (key == null) ClockTarget(packageName) else target
            else -> null
        }
        if (clock == null || time == null) {
            if (key == notificationKey) {
                // A ringing alert can replace the countdown. Keep its key until dismissal
                // unless Clock has reused it for a different timer.
                if (target == null || time != null) key = null
                latest.value = null
            }
            return
        }
        key = notificationKey
        latest.value = ClockUpdate(notificationKey, time, clock)
    }

    fun snapshot(keys: Set<String>) {
        // Clock can cancel a previously matched timer while HomePulse isn't listening.
        key?.takeUnless { it in keys }?.let { removed(it, true) }
    }

    fun removed(notificationKey: String, cancelledByClock: Boolean) {
        if (key != notificationKey) return
        val clock = latest.value?.clock ?: target ?: return
        latest.value = if (cancelledByClock) ClockUpdate(notificationKey, ClockTime.Removed, clock) else null
    }

    fun disconnected() {
        latest.value = null
    }
}

internal fun BoardTimer?.reconcile(update: ClockUpdate, now: Long): BoardTimer? {
    return when (val time = update.time) {
        is ClockTime.Running -> {
            val remaining = (time.deadlineMillis - now).coerceAtLeast(0)
            if (this == null && remaining == 0L) return null
            val total = maxOf(this?.durationSeconds ?: 0, ((remaining + 999) / 1_000).toInt())
            BoardTimer(
                durationSeconds = total,
                startedAtMillis = time.deadlineMillis - total * 1_000L,
                clock = update.clock,
                notificationKey = update.key,
            )
        }
        is ClockTime.Paused -> {
            val seconds = time.seconds ?: this?.remainingSeconds(time.atMillis) ?: return null
            BoardTimer(maxOf(this?.durationSeconds ?: 0, seconds), this?.startedAtMillis ?: now, update.clock, update.key, seconds)
        }
        ClockTime.Removed -> null
    }
}
