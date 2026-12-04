package com.example.ui.components

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.example.R
import com.example.data.remote.IlayMediaCache
import okhttp3.OkHttpClient

/**
 * Coordinates inline tap-to-play GIFs across scrolling feeds so at most one inline
 * Media3 ExoPlayer instance decodes at a time, conserving RAM and battery.
 */
@Stable
class InlineGifCoordinator {
    var activeGifKey by mutableStateOf<String?>(null)
        private set

    fun toggle(key: String) {
        activeGifKey = if (activeGifKey == key) null else key
    }

    fun stop(key: String? = null) {
        if (key == null || activeGifKey == key) {
            activeGifKey = null
        }
    }
}

val LocalInlineGifCoordinator = compositionLocalOf { InlineGifCoordinator() }
val LocalMediaOkHttpClient = compositionLocalOf<OkHttpClient?> { null }

/**
 * Inflates an XML-configured Media3 [PlayerView] backed by `TextureView` so video frames
 * clip cleanly inside rounded cards, `HorizontalPager`, and scale animations without
 * `SurfaceView` Z-ordering glitches.
 */
@SuppressLint("InflateParams")
@OptIn(UnstableApi::class)
@Composable
fun IlayTexturePlayerSurface(
    player: Player,
    resizeMode: Int,
    modifier: Modifier = Modifier,
    keepScreenOn: Boolean = false,
) {
    AndroidView(
        factory = { ctx ->
            val inflated = LayoutInflater.from(ctx)
                .inflate(R.layout.ilay_texture_player_view, null, false) as PlayerView
            inflated.apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                useController = false
                this.resizeMode = resizeMode
                this.keepScreenOn = keepScreenOn
                this.player = player
            }
        },
        update = { playerView ->
            if (playerView.player !== player) {
                playerView.player = player
            }
            if (playerView.resizeMode != resizeMode) {
                playerView.resizeMode = resizeMode
            }
            if (playerView.keepScreenOn != keepScreenOn) {
                playerView.keepScreenOn = keepScreenOn
            }
        },
        onRelease = { playerView ->
            playerView.keepScreenOn = false
            playerView.player = null
        },
        modifier = modifier,
    )
}

/**
 * Lightweight muted looping Media3 player for feed GIFs, sharing [IlayMediaCache]'s
 * 250 MB disk cache with the fullscreen lightbox so expanding or replaying never re-downloads.
 */
@OptIn(UnstableApi::class)
@Composable
fun IlayInlineGifPlayer(
    gifKey: String,
    mediaId: String,
    streamUrl: String,
    thumbnailRequest: ImageRequest,
    contentDescription: String,
    onPlaybackFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val okHttpClient = LocalMediaOkHttpClient.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coordinator = LocalInlineGifCoordinator.current

    val normalizedUrl = remember(streamUrl) { IlayMediaCache.normalizeMediaStreamUrl(streamUrl) }
    var isBuffering by remember(gifKey, normalizedUrl) { mutableStateOf(true) }
    var hasRenderedFirstFrame by remember(gifKey, normalizedUrl) { mutableStateOf(false) }

    val player = remember(gifKey, normalizedUrl) {
        IlayMediaCache.createExoPlayer(context, okHttpClient).apply {
            repeatMode = Player.REPEAT_MODE_ALL
            volume = 0f
            playWhenReady = true
        }
    }

    LaunchedEffect(player, mediaId, normalizedUrl) {
        if (normalizedUrl.isBlank()) {
            onPlaybackFailed()
            return@LaunchedEffect
        }
        isBuffering = true
        hasRenderedFirstFrame = false
        player.setMediaItem(IlayMediaCache.buildMediaItem(mediaId, normalizedUrl))
        player.prepare()
    }

    DisposableEffect(player, gifKey, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> isBuffering = true
                    Player.STATE_READY -> isBuffering = false
                    else -> Unit
                }
            }

            override fun onRenderedFirstFrame() {
                isBuffering = false
                hasRenderedFirstFrame = true
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                coordinator.stop(gifKey)
                onPlaybackFailed()
            }
        }
        player.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                player.playWhenReady = false
                coordinator.stop(gifKey)
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            runCatching {
                player.playWhenReady = false
                player.release()
            }
        }
    }

    Box(modifier = modifier) {
        if (normalizedUrl.isNotBlank()) {
            IlayTexturePlayerSurface(
                player = player,
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!hasRenderedFirstFrame) {
            AsyncImage(
                model = thumbnailRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isBuffering) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.62f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(8.dp),
            ) {
                IlayLoadingIndicator(
                    size = 24.dp,
                    color = Color.White,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    }
}
