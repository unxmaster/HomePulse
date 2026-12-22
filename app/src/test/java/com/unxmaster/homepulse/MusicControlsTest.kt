package com.unxmaster.homepulse

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w960dp-h600dp-land-mdpi")
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MusicControlsTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(app, ClockTimerListener::class.java)
    private val player = MediaSession(app, "Music")
    private val controller = shadowOf(player.controller)
    private val controls = shadowOf(player.controller.transportControls)
    private val art = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
    private val track = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, "Morning light")
        .putString(MediaMetadata.METADATA_KEY_ARTIST, "The Waves")
        .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
        .build()

    private fun playback(state: Int, actions: Long) = PlaybackState.Builder()
        .setState(state, 0L, 1f).setActions(actions).build()

    private fun startPlayer() {
        controller.setMetadata(track)
        controller.setPlaybackState(playback(
            PlaybackState.STATE_PLAYING,
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT,
        ))
        shadowOf(manager).addController(player.controller)
    }

    @After
    fun tearDown() {
        shadowOf(manager).clearControllers()
        player.release()
    }

    @Test
    fun `board requires opt in and access, follows the player and sends only supported controls`() = runTest {
        startPlayer()
        BoardRepository(app.boardStore, PickerAccess(app.contentResolver)).update {
            it.copy(showCalendar = false, showWeather = false)
        }
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            ui.waitUntilExactlyOneExists(hasContentDescription("Customize"), 5_000)
            ui.onNodeWithContentDescription("Customize").performClick()
            ui.onNodeWithText("Show music controls").performScrollTo().performClick()
            ui.waitUntilExactlyOneExists(hasText("Set up notification access"), 5_000)
            assertTrue(controller.callbacks.isEmpty())
            host.pause()
            shadowOf(host.get().getSystemService(NotificationManager::class.java))
                .setNotificationListenerAccessGranted(listener, true)
            host.resume()
            ui.onNodeWithText("Done").performClick()
            ui.waitUntilExactlyOneExists(hasText("Morning light"), 5_000)
            ui.onNodeWithText("The Waves").assertIsDisplayed()
            ui.onNodeWithContentDescription("Album art").assertIsDisplayed()
            ui.onNodeWithContentDescription("Previous track").performClick()
            assertEquals(PlaybackState.ACTION_SKIP_TO_PREVIOUS, controls.lastPerformedAction)
            ui.onNodeWithContentDescription("Next track").performClick()
            assertEquals(PlaybackState.ACTION_SKIP_TO_NEXT, controls.lastPerformedAction)
            ui.onNodeWithContentDescription("Pause").performClick()
            assertEquals(PlaybackState.ACTION_PAUSE, controls.lastPerformedAction)

            controller.callbacks.single().onPlaybackStateChanged(playback(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PLAY))
            ui.onNodeWithText("Morning light").assertIsDisplayed()
            ui.onNodeWithContentDescription("Next track").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Play").performClick()
            assertEquals(PlaybackState.ACTION_PLAY, controls.lastPerformedAction)

            host.pause()
            ui.waitForIdle()
            assertTrue(controller.callbacks.isEmpty())
            shadowOf(host.get().getSystemService(NotificationManager::class.java))
                .setNotificationListenerAccessGranted(listener, false)
            host.resume()
            ui.onNodeWithText("Morning light").assertDoesNotExist()
        } finally {
            host.close()
        }
    }

    @Test
    fun `art and song details open the session or its own launcher when the activity expires`() = runTest {
        val playerApp = ComponentName("test.player", "Player")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(playerApp)
            addIntentFilterForActivity(playerApp, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
        }
        fun screen(action: String) = PendingIntent.getActivity(
            app, 0, Intent(action).setComponent(playerApp), PendingIntent.FLAG_IMMUTABLE,
        )
        controller.setPackageName(playerApp.packageName)
        controller.setSessionActivity(screen("test.player.NOW_PLAYING"))
        startPlayer()
        val playing = requireNotNull(observeNowPlaying(manager, listener).first())
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.get().setContent { HomePulseTheme { MusicControls(playing) } }
            ui.onNodeWithContentDescription("Album art").performTouchInput { click() }
            assertEquals("test.player.NOW_PLAYING", shadowOf(app).nextStartedActivity.action)
            val session = screen("test.player.UPDATED")
            controller.setSessionActivity(session)
            ui.onNodeWithText("Morning light", useUnmergedTree = true).performTouchInput { click() }
            assertEquals("test.player.UPDATED", shadowOf(app).nextStartedActivity.action)
            session.cancel()
            ui.onNodeWithText("The Waves", useUnmergedTree = true).performTouchInput { click() }
            val fallback = shadowOf(app).nextStartedActivity
            assertEquals(Intent.ACTION_MAIN, fallback.action)
            assertTrue(fallback.hasCategory(Intent.CATEGORY_LAUNCHER))
            assertEquals(playerApp, fallback.component)
        } finally {
            host.close()
        }
    }

    @Test
    fun `playing beats paused, track changes replace art, and removing the last session clears the panel`() = runTest {
        val paused = MediaSession(app, "Paused")
        val other = shadowOf(paused.controller)
        other.setPlaybackState(playback(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PLAY_PAUSE))
        other.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, "Podcast").build())
        shadowOf(manager).addController(paused.controller)
        val updates = mutableListOf<NowPlaying?>()
        val job = backgroundScope.launch { observeNowPlaying(manager, listener).toList(updates) }
        try {
            runCurrent()
            assertEquals("Podcast", updates.last()?.title)
            startPlayer()
            runCurrent()
            assertEquals(art, updates.last()?.artwork)
            assertEquals("Morning light", updates.last()?.title)
            controller.callbacks.single().onMetadataChanged(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "Sunset")
                    .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, "The Coast")
                    .putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, "content://player/cover/2").build(),
            )
            runCurrent()
            val changed = requireNotNull(updates.last())
            assertEquals("Sunset", changed.title)
            assertEquals("The Coast", changed.artist)
            assertNull(changed.artwork)
            assertEquals("content://player/cover/2", changed.artworkUri.toString())
            controller.callbacks.single().onSessionDestroyed()
            runCurrent()
            assertEquals("Podcast", updates.last()?.title)
            shadowOf(manager).clearControllers()
            runCurrent()
            assertNull(updates.last())
            assertTrue(other.callbacks.isEmpty())
            assertTrue(controller.callbacks.isEmpty())
        } finally {
            job.cancel()
            paused.release()
        }
    }
}
