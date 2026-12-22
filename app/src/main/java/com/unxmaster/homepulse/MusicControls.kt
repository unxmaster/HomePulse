package com.unxmaster.homepulse

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.unxmaster.homepulse.BoardSize as Dimens

@Composable
internal fun MusicControls(track: NowPlaying, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.widthIn(max = Dimens.panel).fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = colors.surface.copy(alpha = 0.74f), border = BorderStroke(Dimens.hairline, colors.outline),
    ) {
        BoxWithConstraints {
            val stacked = maxWidth < Dimens.musicInlineWidth && maxHeight >= Dimens.touch * 4
            Row(Modifier.padding(Dimens.small), verticalAlignment = Alignment.CenterVertically) {
                val context = LocalContext.current
                val openLabel = stringResource(R.string.open_music_player)
                val openPlayer = Modifier.clickable(role = Role.Button, onClickLabel = openLabel) {
                    context.openMusicPlayer(track)
                }
                val artwork = track.artwork ?: track.artworkUri
                val cover = remember(context, artwork) {
                    ImageRequest.Builder(context).data(artwork)
                        .diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED).build()
                }
                val note = painterResource(R.drawable.ic_music)
                AsyncImage(
                    model = cover, contentDescription = if (artwork != null) stringResource(R.string.album_art) else openLabel,
                    modifier = Modifier.size(if (stacked) Dimens.photoThumbnail else Dimens.touch)
                        .clip(MaterialTheme.shapes.medium).background(colors.surfaceVariant).then(openPlayer),
                    contentScale = ContentScale.Crop, fallback = note, error = note,
                )
                Column(Modifier.weight(1f).padding(horizontal = Dimens.small)) {
                    Column(
                        openPlayer.fillMaxWidth().heightIn(min = Dimens.touch),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            track.title ?: stringResource(R.string.now_playing), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurface,
                        )
                        track.artist?.let {
                            Text(
                                it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (stacked) TransportButtons(track)
                }
                if (!stacked) TransportButtons(track)
            }
        }
    }
}

@Composable
private fun TransportButtons(track: NowPlaying) {
    Row {
        MusicButton(R.drawable.ic_previous, R.string.previous_track, track.previous)
        MusicButton(
            if (track.playing) R.drawable.ic_pause else R.drawable.ic_play,
            if (track.playing) R.string.pause_music else R.string.play_music,
            track.playPause, primary = true,
        )
        MusicButton(R.drawable.ic_next, R.string.next_track, track.next)
    }
}

@Composable
private fun MusicButton(@DrawableRes icon: Int, @StringRes label: Int, action: (() -> Unit)?, primary: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    IconButton(
        onClick = {
            try {
                action?.invoke()
            } catch (_: SecurityException) {
                Toast.makeText(context, R.string.music_control_unavailable, Toast.LENGTH_SHORT).show()
            }
        },
        modifier = Modifier.size(Dimens.touch), enabled = action != null,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (primary) colors.primary else Color.Transparent,
            contentColor = if (primary) colors.onPrimary else colors.onSurface,
        ),
    ) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(Dimens.large))
    }
}
