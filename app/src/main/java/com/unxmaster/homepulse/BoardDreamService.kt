package com.unxmaster.homepulse

import android.app.KeyguardManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.dreams.DreamService
import android.util.Log
import android.view.KeyEvent
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

class BoardDreamService : DreamService(), SavedStateRegistryOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry(this)
    override val viewModelStore = ViewModelStore()
    private val savedState = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = savedState.savedStateRegistry
    private val viewModel by lazy {
        val extras = MutableCreationExtras().apply { this[APPLICATION_KEY] = application }
        ViewModelProvider.create(this, BoardViewModel.Factory, extras)[BoardViewModel::class]
    }
    private val session = ScreenSaverSession(onExit = { wakeUp() }, canReadCalendar = ::canReadCalendar)

    private fun canReadCalendar(): Boolean {
        val board = viewModel.board.value as? BoardState.Ready ?: return false
        return board.settings.allowsScreenSaverCalendar(
            hasCalendarAccess(), getSystemService(KeyguardManager::class.java).isDeviceLocked,
        )
    }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycle.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = false
        window.decorView.apply {
            setViewTreeLifecycleOwner(this@BoardDreamService)
            setViewTreeViewModelStoreOwner(this@BoardDreamService)
            setViewTreeSavedStateRegistryOwner(this@BoardDreamService)
        }
        viewModel.setLocationAccess(BoardViewModel.LocationAccess.CacheOnly)
        setContentView(
            ComposeView(window.context).apply {
                setContent {
                    val board by viewModel.board.collectAsStateWithLifecycle()
                    when (val current = board) {
                        is BoardState.Ready -> {
                            val settings = current.settings
                            var active by remember { mutableStateOf(false) }
                            LifecycleResumeEffect(settings) {
                                val receiver = observeAlwaysOn(settings, screenSaver = true) { awake ->
                                    isScreenBright = awake
                                    active = awake
                                    if (!awake) finish()
                                }
                                onPauseOrDispose {
                                    unregisterReceiver(receiver)
                                    isScreenBright = false
                                    active = false
                                }
                            }
                            if (active) ActiveBoard(settings)
                        }
                        BoardState.ReadError -> LaunchedEffect(Unit) { finish() }
                        BoardState.Loading -> Unit
                    }
                }
            },
        )
    }

    @Composable
    private fun ActiveBoard(settings: BoardSettings) {
        val weather by viewModel.weather.collectAsStateWithLifecycle()
        val agenda = screenSaverAgenda(settings)
        HomePulseTheme(settings.palette) {
            ScreenSaverBoard(settings, weather, agenda, session, viewModel::forecast)
        }
        if (session.panel != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            DisposableEffect(Unit) {
                val dispatcher = window.onBackInvokedDispatcher
                val close = OnBackInvokedCallback(session::dismiss)
                dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, close)
                onDispose { dispatcher.unregisterOnBackInvokedCallback(close) }
            }
        }
        if (session.timer != null) LaunchedEffect(session.timer) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                session.alertAtDeadline(SystemClock::elapsedRealtime, ::playTimerSound)
            }
        }
    }

    @Composable
    private fun screenSaverAgenda(settings: BoardSettings): Agenda? {
        if (!settings.showCalendar || !settings.showScreenSaverCalendar) return null
        // Android's lock-state listener requires a privileged permission. Recheck on taps as well.
        val allowed by remember {
            flow {
                while (true) {
                    emit(canReadCalendar())
                    delay(1_000)
                }
            }
        }.collectAsStateWithLifecycle(false)
        if (!allowed) return null
        return viewModel.agenda.collectAsStateWithLifecycle().value
    }

    private suspend fun playTimerSound() = withContext(Dispatchers.IO) {
        val sound = RingtoneManager.getRingtone(this@BoardDreamService, Settings.System.DEFAULT_ALARM_ALERT_URI)
        if (sound == null) {
            Log.w("HomePulse", "No alarm sound available for the screen saver timer")
            return@withContext
        }
        try {
            sound.audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            ensureActive()
            sound.play()
            delay(15_000)
        } catch (error: SecurityException) {
            Log.w("HomePulse", "Screen saver alarm sound unavailable", error)
        } finally {
            sound.stop()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK || session.panel == null) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) session.dismiss()
        return true
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycle.currentState = Lifecycle.State.RESUMED
    }

    override fun onDreamingStopped() {
        lifecycle.currentState = Lifecycle.State.CREATED
        session.clearTimer()
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        lifecycle.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        super.onDestroy()
    }
}
