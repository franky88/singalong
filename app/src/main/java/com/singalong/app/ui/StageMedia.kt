package com.singalong.app.ui

import android.content.Context
import android.graphics.Matrix
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.singalong.app.data.ManagedFileLeases
import com.singalong.app.data.StageBackgroundFiles
import com.singalong.core.BackgroundKind
import com.singalong.core.BackgroundScale
import com.singalong.core.StageBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class StageVideoTexture(context: Context, private val player: Player) : TextureView(context), Player.Listener {
    var scale = BackgroundScale.FIT
        set(value) { field = value; resizeVideo() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        player.addListener(this)
        player.setVideoTextureView(this)
        resizeVideo()
    }
    override fun onDetachedFromWindow() {
        player.removeListener(this)
        player.clearVideoTextureView(this)
        super.onDetachedFromWindow()
    }
    override fun onVideoSizeChanged(videoSize: VideoSize) = resizeVideo()
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resizeVideo()
    }
    private fun resizeVideo() {
        val video = player.videoSize
        val videoWidth = video.width * video.pixelWidthHeightRatio
        if (width <= 0 || height <= 0 || videoWidth <= 0 || video.height <= 0) return
        val x = width / videoWidth
        val y = height.toFloat() / video.height
        val factor = if (scale == BackgroundScale.FIT) minOf(x, y) else maxOf(x, y)
        setTransform(Matrix().apply { setScale(videoWidth * factor / width, video.height * factor / height, width / 2f, height / 2f) })
    }
}

@Composable
internal fun StageVideo(player: Player, scale: BackgroundScale, modifier: Modifier = Modifier) {
    AndroidView(factory = { StageVideoTexture(it, player).apply { tag = "stage-video-surface" } },
        modifier = modifier.testTag("stage-video"), update = { it.scale = scale })
}

@OptIn(UnstableApi::class)
@Composable
internal fun StageBackdrop(background: StageBackground, playing: Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var foreground by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var failed by remember(background.uri) { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> foreground = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    if (background.kind == BackgroundKind.IMAGE) {
        val image by produceState<android.graphics.Bitmap?>(null, background.uri) {
            value = withContext(Dispatchers.IO) { runCatching { StageBackgroundFiles.image(background) }.getOrNull() }
            failed = value == null
        }
        image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().testTag("stage-backdrop-image"),
            contentScale = if (background.scale == BackgroundScale.FIT) ContentScale.Fit else ContentScale.Crop) }
    } else {
        val player = remember(background.uri) {
            ExoPlayer.Builder(context).build().apply {
                volume = 0f
                trackSelectionParameters = TrackSelectionParameters.Builder(context).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                repeatMode = Player.REPEAT_MODE_ONE
            }
        }
        DisposableEffect(player) {
            val lease = ManagedFileLeases.acquire(listOfNotNull(ManagedFileLeases.songPath(background.uri)))
            val listener = object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { failed = true; player.stop() }
            }
            player.addListener(listener)
            player.setMediaItem(MediaItem.fromUri(background.uri)); player.prepare()
            onDispose { player.release(); lease.close() }
        }
        LaunchedEffect(player, playing, foreground) { player.playWhenReady = playing && foreground }
        if (!failed) StageVideo(player, background.scale, Modifier.fillMaxSize())
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .52f)))
    if (failed) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Text("Background unavailable. Choose another file.", Modifier.padding(12.dp), color = Color.White)
    }
}
