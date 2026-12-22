package com.unxmaster.homepulse

import android.app.PendingIntent
import android.content.ComponentName
import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

data class NowPlaying(
    val title: String?,
    val artist: String?,
    val artwork: Bitmap?,
    val artworkUri: Uri?,
    val playing: Boolean,
    val previous: (() -> Unit)?,
    val playPause: (() -> Unit)?,
    val next: (() -> Unit)?,
    val playerPackage: String,
    val sessionActivity: () -> PendingIntent? = { null },
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeNowPlaying(manager: MediaSessionManager, component: ComponentName): Flow<NowPlaying?> {
    val handler = Handler(Looper.getMainLooper())
    return callbackFlow {
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { trySend(it.orEmpty().toList()) }
        manager.addOnActiveSessionsChangedListener(listener, component, handler)
        try {
            trySend(manager.getActiveSessions(component).toList())
            awaitClose()
        } finally {
            manager.removeOnActiveSessionsChangedListener(listener)
        }
    }.conflate().flatMapLatest { controllers ->
        if (controllers.isEmpty()) return@flatMapLatest flowOf(null)
        // Preserve Android's priority order, but prefer playback over a paused session.
        combine(controllers.map { it.trackChanges(handler) }) { tracks ->
            tracks.firstOrNull { it?.playing == true } ?: tracks.firstOrNull { it != null }
        }
    }.distinctUntilChanged().catch { error ->
        if (error !is SecurityException) throw error
        Log.w("HomePulse", "Media session access was revoked", error)
        emit(null)
    }
}

private fun MediaController.trackChanges(handler: Handler) = callbackFlow<NowPlaying?> {
    var info: MediaMetadata? = null
    var playback: PlaybackState? = null
    val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            playback = state
            trySend(track(playback, info))
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            info = metadata
            trySend(track(playback, info))
        }

        override fun onSessionDestroyed() {
            trySend(null)
            close()
        }
    }
    registerCallback(callback, handler)
    try {
        info = metadata
        callback.onPlaybackStateChanged(playbackState)
        awaitClose()
    } finally {
        unregisterCallback(callback)
    }
}.conflate()

private fun MediaController.track(state: PlaybackState?, info: MediaMetadata?): NowPlaying? {
    val playing = when (state?.state) {
        PlaybackState.STATE_PAUSED -> false
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING, PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> true
        else -> return null
    }
    val controls = transportControls
    val toggle = if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
    fun supports(mask: Long) = state.actions and mask != 0L
    fun text(key: String) = info?.getString(key)?.takeIf(String::isNotBlank)
    val description = info?.description
    return NowPlaying(
        title = text(MediaMetadata.METADATA_KEY_TITLE) ?: text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
        artist = text(MediaMetadata.METADATA_KEY_ARTIST) ?: text(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
        artwork = info?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: description?.iconBitmap,
        artworkUri = description?.iconUri?.takeIf {
            it.scheme == ContentResolver.SCHEME_CONTENT || it.scheme == ContentResolver.SCHEME_ANDROID_RESOURCE
        },
        playing = playing,
        previous = controls::skipToPrevious.takeIf { supports(PlaybackState.ACTION_SKIP_TO_PREVIOUS) },
        playPause = (if (playing) controls::pause else controls::play).takeIf {
            supports(toggle or PlaybackState.ACTION_PLAY_PAUSE)
        },
        next = controls::skipToNext.takeIf { supports(PlaybackState.ACTION_SKIP_TO_NEXT) },
        playerPackage = packageName,
        // A player can change its launch activity without a metadata or playback callback.
        sessionActivity = this::getSessionActivity,
    )
}
