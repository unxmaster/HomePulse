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
    data class Removed(val atMillis: Long) : ClockTime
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

private fun BoardTimer.matchesDeadline(time: ClockTime) = time is ClockTime.Running &&
    abs(time.deadlineMillis - (startedAtMillis + durationSeconds * 1_000L)) <= 2_500L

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
            if (update?.time is ClockTime.Removed) delay(1_500)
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
    ) {
        if (timer != null && target?.packageName != packageName) return
        val time = clockTime(fields, actions, deadlineMillis, postedMillis)
        val clock = when {
            time == null -> null
            timer == null -> {
                if (key != null && key != notificationKey) return
                if (time is ClockTime.Running && time.deadlineMillis - postedMillis !in 1..86_400_000L) return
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
            // Some clocks drop EXTRA_MESSAGE. Bind only near the deadline we requested.
            key == null && timer.matchesDeadline(time) && fields.none { "HomePulse #" in it } -> ClockTarget(packageName)
            else -> null
        }
        if (clock == null || time == null) {
            if (key == notificationKey) {
                key = null
                latest.value = null
            }
            return
        }
        key = notificationKey
        latest.value = ClockUpdate(notificationKey, time, clock)
    }

    fun snapshot(keys: Set<String>, now: Long) {
        // Clock can cancel a previously matched timer while HomePulse isn't listening.
        key?.takeUnless { it in keys }?.let { removed(it, true, now) }
    }

    fun removed(notificationKey: String, cancelledByClock: Boolean, now: Long) {
        if (key != notificationKey) return
        val clock = latest.value?.clock ?: target ?: return
        latest.value = if (cancelledByClock) ClockUpdate(notificationKey, ClockTime.Removed(now), clock) else null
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
        is ClockTime.Removed -> this?.takeIf { remainingSeconds(time.atMillis) == 0 }
    }
}
