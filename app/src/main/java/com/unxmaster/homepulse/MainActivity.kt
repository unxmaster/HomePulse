package com.unxmaster.homepulse

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.READ_CALENDAR
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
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
        setContent { HomePulse(viewModel) }
    }
}

private enum class Editor { Customize, Memo, Timer }
private enum class LocationPrompt { Explain, Denied }

private fun Context.hasCalendarAccess() =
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

private fun Context.openScreenSaverSettings() {
    if (tryLaunch(Intent(Settings.ACTION_DREAM_SETTINGS))) return
    val message = if (tryLaunch(Intent(Settings.ACTION_DISPLAY_SETTINGS))) {
        R.string.screen_saver_display_settings
    } else {
        R.string.screen_saver_unavailable
    }
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}

private fun Context.startTimer(seconds: Int): BoardTimer {
    val label = getString(R.string.clock_timer_label, UUID.randomUUID().toString().take(6))
    val intent = Intent(AlarmClock.ACTION_SET_TIMER)
        .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
        .putExtra(AlarmClock.EXTRA_MESSAGE, label)
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    val resolved = intent.resolveActivity(packageManager)?.packageName
    // A system chooser is not a Clock app. Don't observe it when there is no default.
    val packageName = resolved?.takeIf { name ->
        packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.packageName == name }
    }
    val sent = tryLaunch(intent)
    if (!sent) Toast.makeText(this, R.string.clock_unavailable, Toast.LENGTH_LONG).show()
    return BoardTimer(seconds, SystemClock.elapsedRealtime(), if (sent) ClockTarget(packageName, label) else null)
}

private fun Context.hasClockAccess(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, ClockTimerListener::class.java))
    } else {
        packageName in NotificationManagerCompat.getEnabledListenerPackages(this)
    }

private fun Context.openClockAccess() {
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
private fun HomePulse(viewModel: BoardViewModel) {
    val board by viewModel.board.collectAsStateWithLifecycle()
    val error by viewModel.saveError.collectAsStateWithLifecycle()
    var editor by rememberSaveable { mutableStateOf<Editor?>(null) }
    var timer by rememberSaveable { mutableStateOf<BoardTimer?>(null) }
    var choosingCity by rememberSaveable { mutableStateOf(false) }
    var showingForecast by rememberSaveable { mutableStateOf(false) }
    var prompt by rememberSaveable { mutableStateOf<LocationPrompt?>(null) }
    val context = LocalContext.current
    var clockAccess by remember { mutableStateOf(false) }
    var calendarAccess by remember { mutableStateOf(context.hasCalendarAccess()) }
    var requestingCalendar by rememberSaveable { mutableStateOf(false) }
    var eventKey by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        clockAccess = context.hasClockAccess()
        calendarAccess = context.hasCalendarAccess()
        viewModel.setLocationAccess(if (context.hasWeatherPermission()) LocationAccess.Foreground else LocationAccess.None)
    }
    val watch = remember(clockAccess, timer?.clock) {
        timer?.clock?.takeIf { clockAccess && it.packageName != null }?.let { ClockWatch(it, timer?.notificationKey) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var synced by remember(watch) { mutableStateOf(false) }
    LaunchedEffect(watch, lifecycle) {
        if (watch == null) return@LaunchedEffect
        ClockTimerListener.watch.value = watch
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                watch.observe { update ->
                    synced = update != null && update.time !is ClockTime.Removed
                    if (update != null && timer?.clock == watch.target) {
                        timer = timer?.reconcile(update, SystemClock.elapsedRealtime())
                    }
                }
            }
        } finally {
            ClockTimerListener.watch.compareAndSet(watch, null)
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
        if (selected.isNotEmpty()) viewModel.replacePhotos(selected.map { it.toString() })
    }
    val pick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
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
                timer = null
                editor = null
            }
            LiveBoard(
                settings, weather, timer = timer, agenda = agenda,
                actions = BoardActions(
                    customize = { editor = Editor.Customize },
                    editMemo = { editor = Editor.Memo },
                    openEvent = { eventKey = it.key },
                    openTimer = { editor = Editor.Timer },
                    openClockTimers = {
                        if (!context.tryLaunch(Intent(AlarmClock.ACTION_SHOW_TIMERS))) {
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
                    settings, agenda, viewModel::update, pick, onClear = { viewModel.replacePhotos(emptyList()) },
                    onChooseCity = chooseCity,
                    onUseCurrentLocation = if (settings.city != null || weather == Weather.PermissionRequired) {
                        ::useCurrentLocation
                    } else null,
                    onScreenSaver = context::openScreenSaverSettings,
                    onDismiss = { editor = null },
                )
                Editor.Memo -> MemoDialog(
                    settings.memo,
                    onSave = { memo ->
                        viewModel.update { it.copy(memo = memo) }
                        editor = null
                    },
                    onDismiss = { editor = null },
                )
                Editor.Timer -> TimerDialog(
                    timer = timer,
                    clockAccess = clockAccess,
                    synced = synced,
                    onClockAccess = context::openClockAccess,
                    onStart = { seconds ->
                        timer = context.startTimer(seconds)
                        editor = null
                    },
                    onClear = clearTimer,
                    onDismiss = { editor = null },
                )
                null -> if (error == null && !choosingCity && prompt == null && !showingForecast && selectedEvent == null) {
                    KeepBoardAwake(settings.screenOnMode)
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
private fun KeepBoardAwake(mode: ScreenOnMode) {
    val view = LocalView.current
    LifecycleResumeEffect(view, mode) {
        val context = view.context
        val battery = if (mode == ScreenOnMode.Charging) context.getSystemService(BatteryManager::class.java) else null
        fun update() {
            view.keepScreenOn = mode.keepAwake(battery?.isCharging == true)
        }
        val receiver = battery?.let {
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = update()
            }
        }
        if (receiver != null) {
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        update()
        onPauseOrDispose {
            if (receiver != null) context.unregisterReceiver(receiver)
            view.keepScreenOn = false
        }
    }
}
