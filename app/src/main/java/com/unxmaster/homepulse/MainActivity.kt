package com.unxmaster.homepulse

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.READ_CALENDAR
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import android.view.Window
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.unxmaster.homepulse.BoardViewModel.LocationAccess
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<BoardViewModel> { BoardViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent { HomePulse(viewModel, window) }
    }
}

private enum class Editor { Customize, Memo, Timer }
private enum class LocationPrompt { Explain, Denied }

internal fun Context.hasCalendarAccess() =
    ContextCompat.checkSelfPermission(this, READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

private fun Context.tryLaunch(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

private fun Context.openWeatherApp() =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        tryLaunch(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_WEATHER))

internal fun Context.openMusicPlayer(track: NowPlaying) {
    try {
        val activity = track.sessionActivity()?.takeIf { Build.VERSION.SDK_INT < Build.VERSION_CODES.S || it.isActivity }
        if (activity != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Allow this user tap to open the session activity from the visible board.
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                } else {
                    @Suppress("DEPRECATION")
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                }
                activity.send(ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle())
            } else {
                activity.send()
            }
            return
        }
    } catch (error: PendingIntent.CanceledException) {
        Log.w("HomePulse", "Player session activity expired", error)
    } catch (error: SecurityException) {
        Log.w("HomePulse", "Player session activity denied", error)
    }
    val launcher = packageManager.getLaunchIntentForPackage(track.playerPackage)
    if (launcher == null || !tryLaunch(launcher)) {
        Toast.makeText(this, R.string.music_player_unavailable, Toast.LENGTH_SHORT).show()
    }
}

private fun Context.openScreenSaverSettings() {
    if (tryLaunch(Intent(Settings.ACTION_DREAM_SETTINGS))) return
    val message = if (tryLaunch(Intent(Settings.ACTION_DISPLAY_SETTINGS))) {
        R.string.screen_saver_display_settings
    } else {
        R.string.screen_saver_unavailable
    }
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}

private fun Context.startTimer(seconds: Int, component: ComponentName?): BoardTimer {
    val label = getString(R.string.clock_timer_label, UUID.randomUUID().toString().take(6))
    val intent = Intent(AlarmClock.ACTION_SET_TIMER)
        .setComponent(component)
        .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
        .putExtra(AlarmClock.EXTRA_MESSAGE, label)
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    val target = if (component != null && tryLaunch(intent)) {
        ClockTarget(component.packageName, label)
    } else {
        Toast.makeText(this, R.string.clock_unavailable, Toast.LENGTH_LONG).show()
        null
    }
    return BoardTimer(seconds, SystemClock.elapsedRealtime(), target)
}

private fun Context.hasNotificationAccess(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, ClockTimerListener::class.java))
    } else {
        packageName in NotificationManagerCompat.getEnabledListenerPackages(this)
    }

private fun Context.openNotificationAccess() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(this, ClockTimerListener::class.java).flattenToString(),
            )
        if (tryLaunch(intent)) return
    }
    if (!tryLaunch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) {
        Toast.makeText(this, R.string.clock_access_unavailable, Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun HomePulse(viewModel: BoardViewModel, window: Window) {
    val board by viewModel.board.collectAsStateWithLifecycle()
    val error by viewModel.saveError.collectAsStateWithLifecycle()
    var editor by rememberSaveable { mutableStateOf<Editor?>(null) }
    var timer by rememberSaveable { mutableStateOf<BoardTimer?>(null) }
    var hiddenTimer by rememberSaveable { mutableStateOf<BoardTimer?>(null) }
    var choosingCity by rememberSaveable { mutableStateOf(false) }
    var showingForecast by rememberSaveable { mutableStateOf(false) }
    var prompt by rememberSaveable { mutableStateOf<LocationPrompt?>(null) }
    val context = LocalContext.current
    var notificationAccess by remember { mutableStateOf(false) }
    var calendarAccess by remember { mutableStateOf(context.hasCalendarAccess()) }
    var requestingCalendar by rememberSaveable { mutableStateOf(false) }
    var eventKey by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationAccess = context.hasNotificationAccess()
        calendarAccess = context.hasCalendarAccess()
        viewModel.setLocationAccess(if (context.hasWeatherPermission()) LocationAccess.Foreground else LocationAccess.None)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var synced by remember(notificationAccess, timer?.clock) { mutableStateOf(false) }
    LaunchedEffect(notificationAccess, timer?.clock, timer == null, lifecycle) {
        if (!notificationAccess || timer?.sentToClock == false) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val watch = ClockWatch(timer, hiddenTimer)
            ClockTimerListener.watch.value = watch
            try {
                watch.observe { update ->
                    synced = update != null && update.time != ClockTime.Removed
                    if (update != null && timer?.clock == watch.target && timer?.sentToClock != false) {
                        timer = timer.reconcile(update, SystemClock.elapsedRealtime())
                    }
                }
            } finally {
                ClockTimerListener.watch.compareAndSet(watch, null)
            }
        }
    }
    fun useCurrentLocation() {
        if (context.hasWeatherPermission()) {
            viewModel.setLocationAccess(LocationAccess.Foreground)
            viewModel.update { it.copy(city = null, locationExplained = true) }
        } else {
            prompt = LocationPrompt.Explain
        }
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) useCurrentLocation() else prompt = LocationPrompt.Denied
    }
    val calendarPermission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        calendarAccess = granted
        requestingCalendar = false
    }
    val appSettings = rememberLauncherForActivityResult(StartActivityForResult()) {
        if (context.hasWeatherPermission()) useCurrentLocation()
    }
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(MaxPhotos)) { selected ->
        if (selected.isNotEmpty()) viewModel.addPhotos(selected.map { it.toString() })
    }
    val singlePicker = rememberLauncherForActivityResult(PickVisualMedia()) { selected ->
        if (selected != null) viewModel.addPhotos(listOf(selected.toString()))
    }
    fun pickPhotos(remaining: Int) {
        if (remaining == 1) {
            singlePicker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        } else if (remaining > 1) {
            picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly, maxItems = remaining))
        }
    }
    val settings = (board as? BoardState.Ready)?.settings
    HomePulseTheme(settings?.palette ?: Palette.Twilight) {
        if (settings == null) {
            Column(
                Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (board == BoardState.ReadError) {
                    Text(stringResource(R.string.load_error), color = MaterialTheme.colorScheme.onSurface)
                    Button(viewModel::retryLoad) { Text(stringResource(R.string.retry)) }
                } else {
                    CircularProgressIndicator()
                }
            }
        } else {
            val weather by viewModel.weather.collectAsStateWithLifecycle()
            val music = if (settings.showMusic && notificationAccess) {
                viewModel.nowPlaying.collectAsStateWithLifecycle(null, minActiveState = Lifecycle.State.RESUMED).value
            } else null
            val requestCalendar = settings.showCalendar && !calendarAccess && !settings.calendarRequested
            LaunchedEffect(requestCalendar) {
                if (requestCalendar && !requestingCalendar) {
                    requestingCalendar = true
                    calendarPermission.launch(READ_CALENDAR)
                    viewModel.update { it.copy(calendarRequested = true) }
                }
            }
            val agenda = when {
                !settings.showCalendar -> null
                requestCalendar || requestingCalendar -> Agenda.Loading
                !calendarAccess -> Agenda.PermissionRequired
                else -> viewModel.agenda.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED).value
            }
            val selectedEvent = (agenda as? Agenda.Upcoming)?.occurrence(eventKey)
            val chooseCity = { choosingCity = true }
            LaunchedEffect(weather, settings.locationExplained, requestCalendar, requestingCalendar) {
                if (!requestCalendar && !requestingCalendar &&
                    weather == Weather.PermissionRequired && settings.showWeather && settings.city == null &&
                    !settings.locationExplained && !context.hasWeatherPermission()
                ) {
                    prompt = LocationPrompt.Explain
                    viewModel.update { it.copy(locationExplained = true) }
                }
            }
            val clearTimer = {
                hiddenTimer = timer?.takeIf { it.sentToClock }
                timer = null
                editor = null
            }
            LiveBoard(
                settings, weather, timer = timer, agenda = agenda, music = music,
                actions = BoardActions(
                    customize = { editor = Editor.Customize },
                    editMemo = { editor = Editor.Memo },
                    openEvent = { eventKey = it.key },
                    openTimer = { editor = Editor.Timer },
                    openClockTimers = {
                        val intent = Intent(AlarmClock.ACTION_SHOW_TIMERS).setPackage(timer?.clock?.packageName)
                        if (!context.tryLaunch(intent)) {
                            Toast.makeText(context, R.string.clock_timers_unavailable, Toast.LENGTH_LONG).show()
                        }
                    },
                    clearTimer = clearTimer,
                    openWeather = {
                        when (weather) {
                            Weather.PermissionRequired -> prompt = LocationPrompt.Explain
                            Weather.LocationUnavailable -> chooseCity()
                            else -> showingForecast = !context.openWeatherApp()
                        }
                    },
                ),
            )
            when (editor) {
                Editor.Customize -> CustomizeDialog(
                    settings, agenda, viewModel::update,
                    notificationAccess = notificationAccess,
                    onNotificationAccess = context::openNotificationAccess,
                    onPick = { pickPhotos(MaxPhotos - settings.photos.size) },
                    onRemove = viewModel::removePhoto,
                    onClear = viewModel::clearPhotos,
                    onChooseCity = chooseCity,
                    onUseCurrentLocation = if (settings.city != null || weather == Weather.PermissionRequired) {
                        ::useCurrentLocation
                    } else null,
                    onScreenSaver = context::openScreenSaverSettings,
                    onDismiss = { editor = null },
                )
                Editor.Memo -> MemoDialog(settings.memo, viewModel::saveMemo, onDismiss = { editor = null })
                Editor.Timer -> TimerDialog(
                    timer = timer,
                    clockAccess = notificationAccess,
                    synced = synced,
                    onClockAccess = context::openNotificationAccess,
                    onStart = { seconds, component ->
                        hiddenTimer = null
                        timer = context.startTimer(seconds, component)
                        editor = null
                    },
                    onClear = clearTimer,
                    onDismiss = { editor = null },
                )
                null -> if (error == null && !choosingCity && prompt == null && !showingForecast && selectedEvent == null) {
                    BoardPower(settings, window)
                }
            }
            if (agenda is Agenda.Upcoming && selectedEvent != null) {
                EventDialog(selectedEvent, agenda.zone, settings.clockMode, onDismiss = { eventKey = null })
            }
            if (showingForecast) {
                ForecastDialog(settings, weather, viewModel::forecast, onDismiss = { showingForecast = false })
            }
            prompt?.let { current ->
                val denied = current == LocationPrompt.Denied
                LocationDialog(
                    denied = denied,
                    onConfirm = {
                        prompt = null
                        if (denied) {
                            val uri = "package:${context.packageName}".toUri()
                            appSettings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                        } else {
                            permission.launch(ACCESS_COARSE_LOCATION)
                        }
                    },
                    onChooseCity = {
                        prompt = null
                        chooseCity()
                    },
                    onDismiss = { prompt = null },
                )
            }
            if (choosingCity) {
                CityDialog(
                    search = viewModel::searchCities,
                    onSelect = { city ->
                        viewModel.update { it.copy(city = city) }
                        choosingCity = false
                    },
                    onDismiss = { choosingCity = false },
                )
            }
        }
        error?.let {
            val message = when (it) {
                SaveError.Storage -> stringResource(R.string.storage_error)
                SaveError.PhotoAccess -> stringResource(R.string.photo_error)
                SaveError.TooManyPhotos -> stringResource(R.string.photo_limit, MaxPhotos)
            }
            AlertDialog(
                onDismissRequest = viewModel::dismissError,
                text = { Text(message) },
                confirmButton = {
                    TextButton(viewModel::dismissError) { Text(stringResource(R.string.ok)) }
                },
            )
        }
    }
}

@Composable
private fun BoardPower(settings: BoardSettings, window: Window) {
    if (settings.screenOnMode == ScreenOnMode.System && settings.brightnessMode == BrightnessMode.System) return
    val view = LocalView.current
    LifecycleResumeEffect(view, window, settings) {
        val stop = view.context.observeBoardPower(window, settings, screenSaver = false) { awake ->
            view.keepScreenOn = awake
        }
        onPauseOrDispose {
            stop()
            view.keepScreenOn = false
        }
    }
}
