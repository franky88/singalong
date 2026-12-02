package com.singalong.app.ui

import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.Player
import com.singalong.app.AppState

@Composable
internal fun FullscreenStage(state: AppState, player: Player, onToggle: () -> Unit, onStop: () -> Unit,
    onNext: () -> Unit, onExit: () -> Unit, snackbar: SnackbarHostState, window: Window) {
    DisposableEffect(window) {
        val view = window.decorView
        val controller = WindowCompat.getInsetsController(window, view)
        val insets = ViewCompat.getRootWindowInsets(view)
        val restoreBars = listOf(WindowInsetsCompat.Type.statusBars(), WindowInsetsCompat.Type.navigationBars())
            .filter { insets == null || insets.isVisible(it) }.fold(0) { types, type -> types or type }
        val behavior = controller.systemBarsBehavior
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.show(restoreBars)
            controller.systemBarsBehavior = behavior
        }
    }
    BackHandler(onBack = onExit)
    Box(Modifier.fillMaxSize().background(Ink).testTag("maximized-stage")) {
        StagePresentation(state, player, maximized = true)
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .7f), Color.Transparent)))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(state.currentSong?.title.orEmpty(), Modifier.weight(1f), color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(12.dp))
            if (state.recording.active) Text("● Recording", color = Lime)
            TextButton(onClick = onExit) { Text("Exit full screen", color = Lime) }
        }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .7f))))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onStop) { Icon(AppIcons.Stop, "Stop", tint = Color.White) }
            FilledIconButton(onClick = onToggle, modifier = Modifier.size(60.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Lime, contentColor = Ink)) {
                Icon(if (state.isPlaying) AppIcons.Pause else Icons.Default.PlayArrow, if (state.isPlaying) "Pause" else "Play")
            }
            IconButton(onClick = onNext) { Icon(AppIcons.SkipNext, "Next song", tint = Color.White) }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 88.dp).safeDrawingPadding())
    }
}
