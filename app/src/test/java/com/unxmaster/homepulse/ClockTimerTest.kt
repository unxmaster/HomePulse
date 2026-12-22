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
    private val target = ClockTarget("clock", "HomePulse #abc123")
    private val watch = ClockWatch(target, null)
    private val timer = BoardTimer(60, 0, target)

    @Test
    fun `Clock deadline corrects the board and pause freezes the reported time until resume`() = runTest {
        var board = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            watch.observe { if (it != null) board = checkNotNull(board.reconcile(it, currentTime)) }
        }
        watch.posted("key", listOf(target.label), listOf("Pause"), 60_250, 250)
        assertEquals(1, board.remainingSeconds(60_249))
        assertEquals(0, board.remainingSeconds(60_250))
        watch.posted("key", listOf("Timer paused", "00:37"), listOf("Resume"), null, 23_000)
        assertEquals(listOf(37), board.ticks { 200_000 + currentTime }.toList())
        advanceTimeBy(200_000)
        watch.posted("key", listOf(target.label), listOf("Pause"), 237_000, currentTime)
        assertNull(board.pausedSeconds)
        assertEquals(36, board.remainingSeconds(201_000))
        watch.posted("key", listOf(target.label), listOf("Pause"), 297_000, currentTime)
        assertEquals(97, board.remainingSeconds(currentTime))
        assertEquals(0, board.remainingSeconds(297_000))
    }

    @Test
    fun `only the requested timer can bind and unrelated removals cannot clear it`() = runTest {
        var update: ClockUpdate? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { watch.observe { update = it } }
        watch.posted("other", listOf("HomePulse #older"), emptyList(), 20_000, 0)
        watch.posted("other", listOf("Paused"), listOf("Resume"), null, 0)
        watch.posted("key", listOf(target.label), emptyList(), null, 0)
        assertNull(update)
        watch.posted("key", listOf(target.label), listOf("Pause"), 60_000, 0)
        watch.removed("other", true, 1_000)
        advanceTimeBy(3_000)
        assertEquals(ClockTime.Running(60_000), update?.time)
        watch.posted("key", listOf("Tea", "Paused"), emptyList(), 90_000, 4_000)
        watch.removed("key", true, 5_000)
        advanceTimeBy(3_000)
        assertNull(update)
    }

    @Test
    fun `text-only notifications need a timer control and use the post time as their reference`() = runTest {
        var update: ClockUpdate? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { watch.observe { update = it } }
        val fields = listOf(target.label, "01:02:03")
        watch.posted("key", fields, emptyList(), null, 5_000)
        assertNull(update)
        watch.posted("key", fields, listOf("Pause"), null, 5_000)
        assertEquals(ClockTime.Running(3_728_000), update?.time)
        watch.posted("key", fields, listOf("Resume"), null, 5_000)
        assertEquals(ClockTime.Paused(3723, 5_000), update?.time)
    }

    @Test
    fun `notification hidden while in Clock is not cancellation if it returns paused`() = runTest {
        var board: BoardTimer? = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            watch.observe { if (it != null) board = board?.reconcile(it, currentTime) }
        }
        watch.posted("key", listOf(target.label), emptyList(), 60_000, 0)
        watch.removed("key", true, 1_000)
        advanceTimeBy(500)
        watch.posted("key", listOf("Paused"), listOf("Resume"), 62_350, 10_000)
        advanceTimeBy(3_000)
        assertEquals(53, board?.pausedSeconds)
        watch.removed("key", true, 15_000)
        advanceTimeBy(3_000)
        assertNull(board)
    }

    @Test
    fun `restored timer uses pause time rather than the return time and survives a lost listener`() = runTest {
        val restored = ClockWatch(target, "key")
        restored.posted("key", listOf("Paused"), emptyList(), null, 11_500)
        var board: BoardTimer? = timer
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            restored.observe { if (it != null) board = board?.reconcile(it, 90_000) }
        }
        assertEquals(49, board?.pausedSeconds)
        restored.removed("key", false, 20_000)
        restored.disconnected()
        advanceTimeBy(3_000)
        assertEquals(49, board?.pausedSeconds)
    }

    @Test
    fun `expiration retains the finished readout but cancellation before the deadline clears it`() {
        assertEquals(timer, timer.reconcile(ClockUpdate("key", ClockTime.Removed(60_000)), 62_000))
        assertNull(timer.reconcile(ClockUpdate("key", ClockTime.Removed(59_900)), 62_000))
    }
}
