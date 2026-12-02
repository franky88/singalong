package com.singalong.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.singalong.app.ui.SingAlongApp

class MainActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[SingAlongViewModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.rgb(16, 21, 18)),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.rgb(16, 21, 18)),
        )
        setContent {
            val state = model.state.collectAsStateWithLifecycle()
            ReportDrawnWhen { !state.value.loading && !state.value.search.loading }
            DisposableEffect(state.value.isPlaying, state.value.room.active, state.value.recording.active) {
                window.decorView.keepScreenOn = state.value.isPlaying || state.value.room.active || state.value.recording.active
                onDispose { window.decorView.keepScreenOn = false }
            }
            SingAlongApp(state.value, model, window)
        }
    }

    override fun onStart() { super.onStart(); model.onForeground() }
    override fun onStop() {
        if (!isChangingConfigurations) model.onBackground()
        super.onStop()
    }
}
