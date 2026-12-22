package com.unxmaster.homepulse

import android.animation.ValueAnimator
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.BitmapImage
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImage
import coil3.compose.preferEndFirstIntrinsicSize
import coil3.compose.useExistingImageAsPlaceholder
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.transitionFactory
import coil3.transition.CrossfadeTransition
import coil3.transition.Transition
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.unxmaster.homepulse.BoardSize as Dimens

data class BoardActions(
    val customize: (() -> Unit)?,
    val editMemo: (() -> Unit)?,
    val openWeather: () -> Unit,
    val openTimer: () -> Unit,
    val openClockTimers: (() -> Unit)?,
    val clearTimer: () -> Unit,
    val openEvent: (CalendarEvent) -> Unit,
    val exitScreenSaver: (() -> Unit)? = null,
)

@Composable
fun LiveBoard(
    settings: BoardSettings,
    weather: Weather,
    actions: BoardActions,
    timer: BoardTimer? = null,
    agenda: Agenda? = null,
    music: NowPlaying? = null,
) {
    val now by remember { minuteTicks() }.collectAsStateWithLifecycle(LocalDateTime.now())
    Board(settings, now, DateFormat.is24HourFormat(LocalContext.current), actions, weather, timer, agenda, music)
}

private fun slideKey(uri: String) = "slide:$uri"

@Composable
internal fun currentPhoto(settings: BoardSettings): String? {
    val photos = settings.photos
    if (photos.size < 2) return photos.firstOrNull()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var slide by rememberSaveable(photos, settings.slideOrder, settings.interval) {
        mutableStateOf(settings.nextSlide(SystemClock.elapsedRealtime()))
    }
    LaunchedEffect(lifecycle, photos, settings.slideOrder, settings.interval) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(slide.changeAtMillis - SystemClock.elapsedRealtime())
                slide = settings.nextSlide(SystemClock.elapsedRealtime(), slide)
            }
        }
    }
    return photos[slide.remaining.first()]
}

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun PhotoBackground(
    settings: BoardSettings,
    onUnavailable: (Boolean) -> Unit,
) {
    val photos = settings.photos
    // Null until a slide is loaded. Transparent images still need the illustrated backdrop.
    var photoHasAlpha by remember { mutableStateOf<Boolean?>(null) }
    if (photoHasAlpha != false) {
        Landscape(settings.palette.scene, Modifier.fillMaxSize(), mirror = settings.position == Position.Right)
    }
    val uri = currentPhoto(settings) ?: return
    val context = LocalContext.current
    val size = LocalWindowInfo.current.containerSize
    // A loop larger than the cache evicts each slide before it is used again.
    val cache = context.imageLoader.memoryCache
    val loopBytes = size.width.toLong() * size.height * 4 * photos.size
    val cacheSlides = cache != null && loopBytes in 1L..cache.maxSize
    if (cacheSlides) {
        DisposableEffect(cache, photos) {
            onDispose { photos.forEach { cache.remove(MemoryCache.Key(slideKey(it))) } }
        }
    }
    val request = remember(context, uri, cacheSlides) {
        ImageRequest.Builder(context)
            .data(uri)
            .memoryCachePolicy(if (cacheSlides) CachePolicy.ENABLED else CachePolicy.DISABLED)
            .memoryCacheKey(if (cacheSlides) slideKey(uri) else null)
            .useExistingImageAsPlaceholder(true)
            .preferEndFirstIntrinsicSize(true)
            .transitionFactory { target, result ->
                // Coil normally skips the fade for cache hits.
                if (photoHasAlpha != null && result is SuccessResult && ValueAnimator.areAnimatorsEnabled()) {
                    CrossfadeTransition(target, result, 900)
                } else {
                    Transition.Factory.NONE.create(target, result)
                }
            }
            .build()
    }
    AsyncImage(
        model = request, contentDescription = null,
        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer(),
        onSuccess = {
            photoHasAlpha = (it.result.image as? BitmapImage)?.bitmap?.hasAlpha() ?: true
            onUnavailable(false)
        },
        onError = {
            photoHasAlpha = null
            onUnavailable(true)
        },
    )
}

@Composable
private fun Board(
    settings: BoardSettings,
    now: LocalDateTime,
    system24Hour: Boolean,
    actions: BoardActions,
    weather: Weather = Weather.Loading,
    timer: BoardTimer? = null,
    agenda: Agenda? = null,
    music: NowPlaying? = null,
) {
    val scene = settings.palette.scene
    val right = settings.position == Position.Right
    var unavailable by remember(settings.photos) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(scene.night)) {
        key(settings.photos) {
            PhotoBackground(settings) { unavailable = it }
        }
        val showingPhoto = settings.photos.isNotEmpty() && !unavailable
        val shade = if (showingPhoto) Color.Black else scene.sky
        val strong = shade.copy(alpha = if (showingPhoto) 0.65f else 0.54f)
        val dim = shade.copy(alpha = if (showingPhoto) 0.46f else 0f)
        val scrim = when {
            agenda != null -> listOf(strong, shade.copy(alpha = 0.60f))
            settings.position == Position.Left -> listOf(strong, dim)
            settings.position == Position.Center -> listOf(dim, strong, dim)
            else -> listOf(dim, strong)
        }
        Box(
            Modifier.fillMaxSize().background(Brush.horizontalGradient(scrim)),
        )
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val compact = maxWidth < Dimens.compactWidth
            val short = maxHeight < Dimens.shortHeight
            val portrait = maxHeight > maxWidth
            val edge = if (compact) Dimens.large else maxWidth * 0.055f
            val vertical = when {
                short -> Dimens.small
                compact -> Dimens.regular
                else -> Dimens.generous
            }
            val horizontal = when (settings.position) {
                Position.Left -> -1f
                Position.Center -> 0f
                Position.Right -> 1f
            }
            Column(Modifier.fillMaxSize().padding(horizontal = edge, vertical = vertical)) {
                val musicInHeader = short && !compact
                Header(actions, timer, compact, if (musicInHeader) music else null)
                val alignment = BiasAbsoluteAlignment(horizontal, if (portrait) -0.64f else -0.12f)
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = alignment) {
                    val clockSize = minOf(maxWidth * if (portrait) 0.345f else 0.197f, maxHeight * 0.61f)
                    val inset = clockSize * 0.048f
                    val clock: @Composable () -> Unit = {
                        Clock(settings, now, system24Hour, clockSize, inset, weather, actions, if (musicInHeader) null else music)
                    }
                    if (agenda == null) {
                        clock()
                    } else if (portrait || settings.position == Position.Center) {
                        val tight = maxHeight < Dimens.shortHeight
                        val limit = maxHeight * when {
                            music != null && !musicInHeader -> 0.4f
                            tight -> 0.44f
                            else -> 0.55f
                        }
                        Column {
                            Box(Modifier.fillMaxWidth().weight(1f, fill = false), contentAlignment = alignment) {
                                clock()
                            }
                            AgendaPanel(
                                agenda, now.toLocalDate(), settings, system24Hour, actions.openEvent,
                                Modifier.padding(
                                    start = inset, end = inset,
                                    top = if (tight) Dimens.tiny else Dimens.large,
                                    bottom = if (tight) Dimens.tiny else Dimens.gap,
                                ).heightIn(max = limit),
                            )
                        }
                    } else {
                        val width = (maxWidth - maxOf(edge, Dimens.generous)) / 2
                        val clockSide = if (right) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft
                        val eventSide = if (right) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight
                        Box(
                            Modifier.align(clockSide).width(width).fillMaxHeight(),
                            contentAlignment = alignment,
                        ) { clock() }
                        AgendaPanel(
                            agenda, now.toLocalDate(), settings, system24Hour, actions.openEvent,
                            Modifier.align(eventSide).width(width)
                                .padding(horizontal = inset, vertical = Dimens.small),
                        )
                    }
                }
                if (unavailable && actions.exitScreenSaver == null) {
                    Text(
                        stringResource(R.string.photo_unavailable),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = Dimens.small),
                    )
                }
                val hasMemo = settings.showMemo && (settings.memo.isNotBlank() || actions.editMemo != null)
                if (hasMemo && agenda is Agenda.Upcoming && agenda.events.isNotEmpty()) {
                    Spacer(Modifier.height(Dimens.gap))
                }
                if (settings.showMemo && settings.memo.isNotBlank()) {
                    MemoCard(settings.memo, short, actions.editMemo)
                } else if (settings.showMemo && actions.editMemo != null) {
                    BoardButton(R.drawable.ic_memo, stringResource(R.string.add_memo), actions.editMemo, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Header(actions: BoardActions, timer: BoardTimer?, compact: Boolean, music: NowPlaying?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (music != null) {
            Box(Modifier.weight(1f).padding(end = Dimens.small)) {
                MusicControls(music)
            }
        } else if (timer == null || !compact) {
            Icon(
                painterResource(R.drawable.ic_sunset), contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(Dimens.brand).scale(1.85f),
            )
            Spacer(Modifier.width(Dimens.gap))
            Text(
                stringResource(R.string.app_name), color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium,
                letterSpacing = (-0.035).em, modifier = Modifier.weight(1f), maxLines = 1,
            )
        }
        if (timer != null) {
            Box(if (compact) Modifier.weight(1f) else Modifier) {
                TimerReadout(timer, compact || music != null, actions)
            }
            Spacer(Modifier.width(Dimens.regular))
        }
        actions.customize?.let {
            BoardButton(R.drawable.ic_customize, stringResource(R.string.customize), it, iconOnly = true)
        }
        actions.exitScreenSaver?.let {
            BoardButton(R.drawable.ic_close, stringResource(R.string.exit_screen_saver), it, iconOnly = compact)
        }
    }
}

@Composable
private fun BoardButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
) {
    Surface(
        onClick = onClick, shape = CircleShape,
        modifier = modifier.semantics { role = Role.Button },
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.52f),
        border = BorderStroke(Dimens.hairline, MaterialTheme.colorScheme.outline),
    ) {
        Row(
            Modifier.heightIn(min = Dimens.touch).widthIn(min = Dimens.touch)
                .padding(horizontal = if (iconOnly) Dimens.gap else Dimens.regular, vertical = Dimens.small),
            horizontalArrangement = Arrangement.spacedBy(Dimens.small, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(icon), contentDescription = label.takeIf { iconOnly },
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(Dimens.icon),
            )
            if (!iconOnly) Text(label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Clock(
    settings: BoardSettings,
    now: LocalDateTime,
    system24Hour: Boolean,
    clockSize: Dp,
    inset: Dp,
    weather: Weather,
    actions: BoardActions,
    music: NowPlaying?,
) {
    val locale = LocalConfiguration.current.locales[0]
    val time = now.toLocalTime().clockText(settings.clockMode, system24Hour, locale)
    val date = remember(locale, now.toLocalDate()) {
        val pattern = DateFormat.getBestDateTimePattern(locale, "EEEEMMMMd")
        now.format(DateTimeFormatter.ofPattern(pattern, locale))
    }
    val align = when (settings.position) {
        Position.Left -> AbsoluteAlignment.Left
        Position.Center -> Alignment.CenterHorizontally
        Position.Right -> AbsoluteAlignment.Right
    }
    BoxWithConstraints {
        val maxSize = with(LocalDensity.current) {
            minOf(clockSize, maxHeight * 0.61f).toSp()
        }.value.coerceAtLeast(Dimens.clockMin.value).sp
        val white = MaterialTheme.colorScheme.onSurface
        val shadow = boardTextShadow()
        val showWeather = settings.showWeather && (actions.exitScreenSaver == null || weather is Weather.Current)
        val timerAction = Modifier.clickable(
            role = Role.Button, onClickLabel = stringResource(R.string.set_timer), onClick = actions.openTimer,
        )
        val compactWeather = maxWidth < Dimens.compactWidth || maxHeight < Dimens.shortHeight
        val dateLine: @Composable () -> Unit = {
            if (settings.showDate) {
                BasicText(
                    date,
                    modifier = Modifier.padding(horizontal = inset),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        color = white, shadow = shadow, lineHeight = 1.3.em,
                    ),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(
                        Dimens.dateMin,
                        (maxSize.value * 0.165f).coerceIn(Dimens.dateMin.value, Dimens.dateMax.value).sp,
                    ),
                )
            }
        }
        Column(horizontalAlignment = align) {
            if (showWeather) dateLine()
            BasicText(
                modifier = Modifier.weight(1f, fill = false).then(timerAction),
                text = buildAnnotatedString {
                    append(time.digits)
                    time.period?.let {
                        withStyle(SpanStyle(fontSize = 0.20.em, fontWeight = FontWeight.Medium, letterSpacing = 0.03.em)) {
                            append("  $it")
                        }
                    }
                },
                style = MaterialTheme.typography.displayLarge.copy(
                    color = white, fontWeight = FontWeight.Light, letterSpacing = (-0.035).em,
                    lineHeight = 1.1.em, fontFeatureSettings = "tnum", shadow = shadow,
                ),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(Dimens.clockMin, maxSize, Dimens.clockStep),
            )
            if (!showWeather) {
                dateLine()
            } else {
                Box(Modifier.padding(horizontal = inset).padding(top = Dimens.small)) {
                    WeatherReadout(settings.city, settings.fahrenheit, weather, actions.openWeather, compactWeather, shadow)
                }
            }
            if (music != null) {
                val gap = if (showWeather) Dimens.weatherToMusic else Dimens.gap
                MusicControls(music, Modifier.padding(horizontal = inset).padding(top = gap))
            }
        }
    }
}

@Composable
private fun MemoCard(memo: String, short: Boolean, onEdit: (() -> Unit)?) {
    val content: @Composable () -> Unit = {
        Row(
            Modifier.padding(horizontal = Dimens.regular, vertical = Dimens.gap),
            horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_memo), stringResource(R.string.memo),
                Modifier.size(Dimens.icon), tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                memo, modifier = Modifier.weight(1f), maxLines = if (short) 1 else 4,
                style = MaterialTheme.typography.bodyLarge, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (onEdit != null) {
                Icon(
                    painterResource(R.drawable.ic_edit), stringResource(R.string.edit_memo),
                    Modifier.size(Dimens.icon), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    val background = MaterialTheme.colorScheme.surface.copy(alpha = 0.74f)
    val shape = MaterialTheme.shapes.large
    val border = BorderStroke(Dimens.hairline, MaterialTheme.colorScheme.outline)
    val modifier = Modifier.fillMaxWidth()
    if (onEdit == null) {
        Surface(modifier, shape, background, border = border, content = content)
    } else {
        Surface(onEdit, modifier, shape = shape, color = background, border = border, content = content)
    }
}

internal val previewActions = BoardActions({}, {}, {}, {}, {}, {}, {})

@Preview(name = "Tablet agenda", widthDp = 1280, heightDp = 800)
@Preview(name = "Portrait tablet agenda", widthDp = 800, heightDp = 1280)
@Preview(name = "Phone agenda", widthDp = 360, heightDp = 800)
@Preview(name = "Landscape agenda", widthDp = 740, heightDp = 360)
@Composable
fun AgendaPreview() = AgendaBoardPreview(Position.Left)

@Preview(name = "Events left", widthDp = 1280, heightDp = 800)
@Composable
fun EventsLeftPreview() = AgendaBoardPreview(Position.Right)

@Preview(name = "Centered tablet", widthDp = 1280, heightDp = 800)
@Preview(name = "Centered portrait", widthDp = 360, heightDp = 800)
@Preview(name = "Centered landscape", widthDp = 740, heightDp = 360)
@Composable
fun CenteredAgendaPreview() = AgendaBoardPreview(Position.Center)

@Composable
private fun AgendaBoardPreview(position: Position, actions: BoardActions = previewActions) {
    val zone = ZoneId.of("America/Los_Angeles")
    val events = listOf(
        CalendarEvent(
            1, "Evening walk", Instant.parse("2026-12-22T04:00:00Z"), Instant.parse("2026-12-22T04:45:00Z"), false,
            location = "Riverside Park", description = "Meet at the footbridge.\nBring a flashlight.",
        ),
        CalendarEvent(
            2, "Museum day", Instant.parse("2026-12-22T00:00:00Z"), Instant.parse("2026-12-23T00:00:00Z"), true,
            description = "Pick up the tickets at the front desk before the guided tour.",
        ),
        CalendarEvent(
            3, "Breakfast with Alex", Instant.parse("2026-12-22T16:30:00Z"), Instant.parse("2026-12-22T17:15:00Z"), false,
            location = "Garden Cafe",
        ),
        CalendarEvent(4, "Coastal getaway", Instant.parse("2026-12-23T00:00:00Z"), Instant.parse("2026-12-26T00:00:00Z"), true),
        CalendarEvent(5, "Overnight train", Instant.parse("2026-12-27T05:30:00Z"), Instant.parse("2026-12-27T15:15:00Z"), false),
    )
    HomePulseTheme {
        Board(
            BoardSettings(position = position, memo = "Pack the camera for tomorrow", fahrenheit = false),
            LocalDateTime.of(2026, 12, 21, 18, 40), false, actions,
            Weather.Current(null, Coordinates(34.05, -118.24), 17.8, 0, false),
            agenda = Agenda.Upcoming(events, zone),
        )
    }
}

@Preview(name = "Tablet timer", widthDp = 1280, heightDp = 800)
@Preview(name = "Phone timer", widthDp = 360, heightDp = 800)
@Composable
fun TimerBoardPreview() {
    HomePulseTheme {
        Board(
            BoardSettings(fahrenheit = false), LocalDateTime.of(2026, 9, 21, 9, 41),
            false, previewActions, Weather.Current(null, Coordinates(51.5, -0.12), 21.4, 2, true),
            timer = BoardTimer(5400, SystemClock.elapsedRealtime() - 1_077_000, ClockTarget("clock", "HomePulse")),
        )
    }
}

@Preview(name = "Tablet", widthDp = 1280, heightDp = 800)
@Composable
fun TabletPreview() {
    HomePulseTheme {
        Board(
            BoardSettings(fahrenheit = false), LocalDateTime.of(2026, 9, 21, 9, 41),
            false, previewActions,
            Weather.Current(null, Coordinates(51.5, -0.12), 21.4, 2, true),
            agenda = Agenda.Upcoming(emptyList(), ZoneId.systemDefault()),
        )
    }
}

@Preview(name = "Phone", widthDp = 390, heightDp = 844)
@Composable
fun PhonePreview() {
    val city = City("Paris, FR", 48.85341, 2.3488)
    val settings = BoardSettings(
        palette = Palette.Lagoon, memo = "Water the herbs after breakfast", city = city, fahrenheit = true,
    )
    HomePulseTheme(settings.palette) {
        Board(
            settings, LocalDateTime.of(2026, 9, 21, 18, 24), true,
            previewActions,
            Weather.Current(city, Coordinates(city.latitude, city.longitude), 7.4, 61, false),
            agenda = Agenda.PermissionRequired,
        )
    }
}

@Preview(name = "Screen saver", widthDp = 1024, heightDp = 600)
@Preview(name = "Phone screen saver", widthDp = 360, heightDp = 800)
@Composable
fun ScreenSaverPreview() {
    AgendaBoardPreview(Position.Right, remember { ScreenSaverSession({}, { true }) }.actions)
}
