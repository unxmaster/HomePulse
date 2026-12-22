package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ScreenSaverSessionTest {
    @Test
    fun `opening details rechecks access and closing panels does not exit the saver`() {
        var exited = false
        var allowed = true
        val session = ScreenSaverSession({ exited = true }, { allowed })
        val event = CalendarEvent(1, "Walk", Instant.EPOCH, Instant.EPOCH.plusSeconds(600), false)
        session.actions.openEvent(event)
        assertEquals(SaverPanel.Event(event.key), session.panel)
        session.dismiss()
        allowed = false
        session.actions.openEvent(event)
        assertNull(session.panel)
        session.actions.openWeather()
        assertEquals(SaverPanel.Forecast, session.panel)
        session.dismiss()
        assertFalse(exited)
        checkNotNull(session.actions.exitScreenSaver).invoke()
        assertTrue(exited)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `only the current timer alerts and reveals the finished countdown without exiting`() = runTest {
        val session = ScreenSaverSession({ error("Unexpected exit") }, { false })
        val alerts = mutableListOf<Long>()
        session.startTimer(2, currentTime)
        launch { session.alertAtDeadline({ currentTime }) { alerts.add(currentTime) } }
        advanceTimeBy(500)
        session.startTimer(3, currentTime)
        session.actions.openWeather()
        session.alertAtDeadline({ currentTime }) { alerts.add(currentTime) }
        assertEquals(listOf(3_500L), alerts)
        assertNull(session.panel)
        assertEquals(0, session.timer?.remainingSeconds(currentTime))
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `stopping the alarm wait cancels it and resuming waits only the remaining time`() = runTest {
        val session = ScreenSaverSession({}, { false })
        session.startTimer(4, currentTime)
        val wait = launch { session.alertAtDeadline({ currentTime }) { error("Stopped alarm played") } }
        advanceTimeBy(1_250)
        wait.cancel()
        advanceTimeBy(2_100)
        var alertedAt: Long? = null
        session.alertAtDeadline({ currentTime }) { alertedAt = currentTime }
        assertEquals(4_000L, alertedAt)
    }

    @Test
    fun `timer stays in the saver across panels and clearing it leaves the board open`() {
        val session = ScreenSaverSession({ error("Unexpected exit") }, { false })
        session.actions.openTimer()
        assertEquals(SaverPanel.Timer, session.panel)
        session.startTimer(seconds = 60, now = 100)
        assertNull(session.panel)
        session.actions.openWeather()
        session.dismiss()
        assertEquals(45, session.timer?.remainingSeconds(15_100))
        assertFalse(checkNotNull(session.timer).sentToClock)
        session.actions.openTimer()
        session.actions.clearTimer()
        assertNull(session.timer)
        assertNull(session.panel)
    }
}
