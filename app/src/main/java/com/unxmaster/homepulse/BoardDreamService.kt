package com.unxmaster.homepulse

import android.service.dreams.DreamService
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
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

class BoardDreamService : DreamService(), SavedStateRegistryOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry(this)
    override val viewModelStore = ViewModelStore()
    private val savedState = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = savedState.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycle.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        window.decorView.apply {
            setViewTreeLifecycleOwner(this@BoardDreamService)
            setViewTreeViewModelStoreOwner(this@BoardDreamService)
            setViewTreeSavedStateRegistryOwner(this@BoardDreamService)
        }
        val extras = MutableCreationExtras().apply { this[APPLICATION_KEY] = application }
        val viewModel = ViewModelProvider.create(this, BoardViewModel.Factory, extras)[BoardViewModel::class]
        viewModel.setLocationAccess(BoardViewModel.LocationAccess.CacheOnly)
        setContentView(
            ComposeView(this).apply {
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
                                }
                            }
                            if (active) HomePulseTheme(settings.palette) {
                                val weather by viewModel.weather.collectAsStateWithLifecycle()
                                LiveBoard(settings, weather)
                            }
                        }
                        BoardState.ReadError -> LaunchedEffect(Unit) { finish() }
                        BoardState.Loading -> Unit
                    }
                }
            },
        )
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycle.currentState = Lifecycle.State.RESUMED
    }

    override fun onDreamingStopped() {
        lifecycle.currentState = Lifecycle.State.CREATED
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        lifecycle.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        super.onDestroy()
    }
}
