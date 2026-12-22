package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ClockTimerTest {
    private val label = "HomePulse #abc123"
    private val target = ClockTarget("clock", label)
    private val timer = BoardTimer(60, 0, target)
    private val watch = ClockWatch(timer)

    @Test
    fun `Clock deadline corrects the board and pause freezes the reported time until resume`() = runTest {
        var board = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            watch.observe { if (it != null) board = checkNotNull(board.reconcile(it, currentTime)) }
        }
        watch.posted("clock", "key", listOf(label), listOf("Pause"), 60_250, 250)
        assertEquals(1, board.remainingSeconds(60_249))
        assertEquals(0, board.remainingSeconds(60_250))
        watch.posted("clock", "key", listOf("Timer paused", "00:37"), listOf("Resume"), null, 23_000)
        assertEquals(listOf(37), board.ticks { 200_000 + currentTime }.toList())
        advanceTimeBy(200_000)
        watch.posted("clock", "key", listOf(label), listOf("Pause"), 237_000, currentTime)
        assertNull(board.pausedSeconds)
        assertEquals(36, board.remainingSeconds(201_000))
        watch.posted("clock", "key", listOf(label), listOf("Pause"), 297_000, currentTime)
        assertEquals(97, board.remainingSeconds(currentTime))
        assertEquals(0, board.remainingSeconds(297_000))
    }

    @Test
    fun `only the requested timer can bind and unrelated removals cannot clear it`() = runTest {
        var update: ClockUpdate? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { watch.observe { update = it } }
        watch.posted("other.app", "other", listOf(label), emptyList(), 60_000, 0)
        watch.posted("clock", "other", listOf("HomePulse #older"), emptyList(), 60_000, 0)
        watch.posted("clock", "other", listOf("Paused"), listOf("Resume"), null, 0)
        watch.posted("clock", "key", listOf(label), emptyList(), null, 0)
        assertNull(update)
        watch.posted("clock", "key", listOf(label), listOf("Pause"), 60_000, 0)
        watch.removed("other", true)
        advanceTimeBy(3_000)
        assertEquals(ClockTime.Running(60_000), update?.time)
        watch.posted("clock", "key", listOf("Tea", "Paused"), emptyList(), 90_000, 4_000)
        watch.removed("key", true)
        advanceTimeBy(3_000)
        assertNull(update)
    }

    @Test
    fun `text-only notifications need a timer control and use the post time as their reference`() = runTest {
        var update: ClockUpdate? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { watch.observe { update = it } }
        val fields = listOf(label, "01:02:03")
        watch.posted("clock", "key", fields, emptyList(), null, 5_000)
        assertNull(update)
        watch.posted("clock", "key", fields, listOf("Pause"), null, 5_000)
        assertEquals(ClockTime.Running(3_728_000), update?.time)
        watch.posted("clock", "key", fields, listOf("Resume"), null, 5_000)
        assertEquals(ClockTime.Paused(3723, 5_000), update?.time)
    }

    @Test
    fun `notification hidden while in Clock is not cancellation if it returns paused`() = runTest {
        var board: BoardTimer? = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            watch.observe { if (it != null) board = board?.reconcile(it, currentTime) }
        }
        watch.posted("clock", "key", listOf(label), emptyList(), 60_000, 0)
        watch.removed("key", true)
        advanceTimeBy(500)
        watch.posted("clock", "key", listOf("Paused"), listOf("Resume"), 62_350, 10_000)
        advanceTimeBy(3_000)
        assertEquals(53, board?.pausedSeconds)
        watch.removed("key", true)
        advanceTimeBy(3_000)
        assertNull(board)
    }

    @Test
    fun `restored timer uses pause time rather than the return time and survives a lost listener`() = runTest {
        val restored = ClockWatch(timer.copy(notificationKey = "key"))
        restored.posted("clock", "key", listOf("Paused"), emptyList(), null, 11_500)
        var board: BoardTimer? = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            restored.observe { if (it != null) board = board?.reconcile(it, 90_000) }
        }
        assertEquals(49, board?.pausedSeconds)
        restored.removed("key", false)
        restored.disconnected()
        advanceTimeBy(3_000)
        assertEquals(49, board?.pausedSeconds)
    }

    @Test
    fun `a missing matched notification clears the countdown unless Clock reposts it on return`() = runTest {
        var board: BoardTimer? = timer.copy(notificationKey = "key")
        val restored = ClockWatch(board)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            restored.observe { if (it != null) board = board.reconcile(it, currentTime) }
        }
        restored.snapshot(emptySet())
        advanceTimeBy(500)
        restored.posted("clock", "key", listOf(label), emptyList(), 60_000, 0)
        advanceTimeBy(2_000)
        assertEquals(58, board?.remainingSeconds(currentTime))
        restored.snapshot(setOf("other"))
        advanceTimeBy(2_000)
        assertNull(board)
    }

    @Test
    fun `Clock dropping the requested label can bind only near the expected deadline`() = runTest {
        var update: ClockUpdate? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { watch.observe { update = it } }
        watch.posted("clock", "tea", emptyList(), emptyList(), 95_000, 0)
        assertNull(update)
        watch.posted("clock", "key", emptyList(), emptyList(), 60_500, 0)
        assertEquals(ClockUpdate("key", ClockTime.Running(60_500), ClockTarget("clock")), update)
    }

    @Test
    fun `hiding a Clock countdown does not hide the next timer using the same key`() = runTest {
        val hidden = timer.copy(clock = ClockTarget("clock"), notificationKey = "key")
        val discover = ClockWatch(null, hidden)
        var board: BoardTimer? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            discover.observe { if (it != null) board = board.reconcile(it, currentTime) }
        }
        discover.posted("clock", "key", emptyList(), emptyList(), 60_000, 0)
        assertNull(board)
        discover.posted("clock", "key", listOf("Tea"), emptyList(), 180_000, 0)
        assertEquals(180, board?.remainingSeconds(0))
        assertEquals(ClockTarget("clock"), board?.clock)
        assertEquals("key", board?.notificationKey)
    }

    @Test
    fun `a ringing notification without a countdown keeps the finished readout only until dismissal`() = runTest {
        var board: BoardTimer? = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            watch.observe { if (it != null) board = board.reconcile(it, currentTime) }
        }
        watch.posted("clock", "key", listOf(label), listOf("Pause"), 60_000, 0)
        advanceTimeBy(60_000)
        watch.posted("clock", "key", listOf("Time's up"), listOf("Dismiss"), null, currentTime)
        advanceTimeBy(2_000)
        assertEquals(0, board?.remainingSeconds(currentTime))
        watch.removed("key", true)
        advanceTimeBy(2_000)
        assertNull(board)
    }

    @Test
    fun `dismissal still clears a timer when the alert drops its label but retains its deadline`() = runTest {
        var board: BoardTimer? = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            watch.observe { if (it != null) board = board.reconcile(it, currentTime) }
        }
        watch.posted("clock", "key", listOf(label), listOf("Pause"), 60_000, 0)
        watch.posted("clock", "key", listOf(label), listOf("Pause"), 120_000, 10_000)
        advanceTimeBy(120_000)
        watch.posted("clock", "key", listOf("Time's up"), listOf("Dismiss"), 120_000, currentTime)
        watch.removed("key", true)
        advanceTimeBy(2_000)
        assertNull(board)
    }
}
