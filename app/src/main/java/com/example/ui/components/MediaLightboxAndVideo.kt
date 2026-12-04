package com.example.ui.components

import android.content.Intent
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import com.example.R
import com.example.data.remote.AdaptiveImageQualitySelector
import com.example.data.remote.IlayImageCache
import com.example.data.remote.IlayMediaCache
import com.example.data.remote.ImageUsage
import com.example.data.remote.LocalImageQualityMode
import com.example.domain.model.MediaAttachment
import com.example.domain.model.MediaType
import com.example.ui.theme.IlayMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Full-screen Material 3 Expressive Media Viewer for photos, videos, and GIFs.
 * - Swipeable HorizontalPager with smooth spring pill indicators (locks paging while zoomed)
 * - Pinch-to-zoom (1x..5x), double-tap zoom (1x <-> 2.5x), and viewport-clamped panning
 * - Vertical drag-to-dismiss at 1x scale with dynamic backdrop alpha fade
 * - Tap-to-toggle immersive chrome with Save to Gallery, Share, and expandable ALT description
 * - Custom Video/GIF player with buffering indicator, Play/Pause, Mute toggle, and lifecycle cleanup
 */
internal const val LIGHTBOX_CHROME_AUTO_HIDE_MS = 3_000L

@Composable
fun MediaLightboxDialog(
    mediaList: List<MediaAttachment>,
    initialIndex: Int,
    onDismiss: () -> Unit,
    onSaveMedia: (suspend (MediaAttachment) -> Result<Boolean>)? = null,
    onShowMessage: (String) -> Unit = {},
) {
    if (mediaList.isEmpty()) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 130.dp.toPx() }

    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, mediaList.lastIndex),
        pageCount = { mediaList.size },
    )
    val current = mediaList[pagerState.currentPage]

    val imageQualityMode = LocalImageQualityMode.current
    val networkTier = remember(context, imageQualityMode) {
        AdaptiveImageQualitySelector.detectNetworkTier(context)
    }

    var chromeVisible by remember { mutableStateOf(true) }
    var chromeInteractionNonce by remember { mutableIntStateOf(0) }
    var isCurrentPageZoomed by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isVideoScrubbing by remember { mutableStateOf(false) }
    var altExpanded by remember(pagerState.currentPage) { mutableStateOf(false) }
    var forcedOriginalIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val bumpChromeTimer: () -> Unit = {
        chromeInteractionNonce++
    }

    // Automatically collapse top/bottom overlays & system bars after 3s of inactivity
    LaunchedEffect(chromeVisible, chromeInteractionNonce, altExpanded, isSaving, isVideoScrubbing) {
        if (chromeVisible && !altExpanded && !isSaving && !isVideoScrubbing) {
            delay(LIGHTBOX_CHROME_AUTO_HIDE_MS)
            chromeVisible = false
        }
    }

    // Vertical drag-to-dismiss state (active when unzoomed)
    val dismissDragY = remember { Animatable(0f) }
    val dragProgress = (abs(dismissDragY.value) / (dismissThresholdPx * 2.2f)).coerceIn(0f, 1f)
    val backdropAlpha = (1f - dragProgress * 0.65f).coerceIn(0.35f, 1f)
    val contentScale = 1f - dragProgress * 0.14f

    LaunchedEffect(pagerState.currentPage) {
        isCurrentPageZoomed = false
        isVideoScrubbing = false
        dismissDragY.snapTo(0f)
        if (chromeVisible) {
            chromeInteractionNonce++
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // Configure Dialog Window for true edge-to-edge full-screen rendering & immersive system bars
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                window.setBackgroundDrawable(android.graphics.Color.BLACK.toDrawable())
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                WindowCompat.setDecorFitsSystemWindows(window, false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val attrs = window.attributes
                    attrs.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    window.attributes = attrs
                }
            }
            onDispose {
                val w = (dialogView.parent as? DialogWindowProvider)?.window
                if (w != null) {
                    WindowCompat.getInsetsController(w, dialogView)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        LaunchedEffect(dialogView, chromeVisible) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            val controller = WindowCompat.getInsetsController(window, dialogView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            if (chromeVisible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = backdropAlpha)),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !isCurrentPageZoomed && abs(dismissDragY.value) < 6f,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = dismissDragY.value
                        scaleX = contentScale
                        scaleY = contentScale
                    },
            ) { page ->
                val item = mediaList[page]
                val isActivePage = pagerState.currentPage == page
                if ((item.type == MediaType.VIDEO || item.type == MediaType.GIF) &&
                    !item.videoUrl.isNullOrBlank()
                ) {
                    val (playbackVideoUrl, _) = remember(
                        item.id,
                        item.videoUrl,
                        item.dataSaverVideoUrl,
                        imageQualityMode,
                        networkTier,
                        forcedOriginalIds,
                    ) {
                        AdaptiveImageQualitySelector.selectVideoUrl(
                            media = item,
                            mode = imageQualityMode,
                            networkTier = networkTier,
                            forceOriginal = item.id in forcedOriginalIds,
                        )
                    }
                    LightboxVideoPage(
                        media = item,
                        videoUrl = playbackVideoUrl,
                        isActivePage = isActivePage,
                        chromeVisible = chromeVisible,
                        hasBottomPagerOverlay = mediaList.size > 1 || item.altText.isNotBlank(),
                        onToggleChrome = {
                            chromeVisible = !chromeVisible
                            if (chromeVisible) bumpChromeTimer()
                        },
                        onChromeInteraction = bumpChromeTimer,
                        onScrubbingChanged = { scrubbing ->
                            isVideoScrubbing = scrubbing
                            if (!scrubbing && chromeVisible) bumpChromeTimer()
                        },
                        onVerticalDrag = { dy ->
                            scope.launch { dismissDragY.snapTo(dismissDragY.value + dy) }
                        },
                        onVerticalDragEnd = {
                            scope.launch {
                                if (abs(dismissDragY.value) >= dismissThresholdPx) {
                                    onDismiss()
                                } else {
                                    dismissDragY.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f))
                                }
                            }
                        },
                    )
                } else {
                    val isForcedOriginal = item.id in forcedOriginalIds
                    LightboxPhotoPage(
                        media = item,
                        isActivePage = isActivePage,
                        forceOriginal = isForcedOriginal,
                        onZoomChanged = { zoomed ->
                            if (isActivePage) isCurrentPageZoomed = zoomed
                        },
                        onSingleTap = {
                            chromeVisible = !chromeVisible
                            if (chromeVisible) bumpChromeTimer()
                        },
                        onVerticalDrag = { dy ->
                            scope.launch { dismissDragY.snapTo(dismissDragY.value + dy) }
                        },
                        onVerticalDragEnd = {
                            scope.launch {
                                if (abs(dismissDragY.value) >= dismissThresholdPx) {
                                    onDismiss()
                                } else {
                                    dismissDragY.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f))
                                }
                            }
                        },
                    )
                }
            }

            // Top Chrome Scrim + Action Row
            AnimatedVisibility(
                visible = chromeVisible && dragProgress < 0.2f,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.55f),
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("close_lightbox_button"),
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Close media viewer",
                                    tint = Color.White,
                                )
                            }
                        }

                        // Counter + media type pill
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val currentPhotoVariant = remember(
                                current.id,
                                current.url,
                                current.thumbnailUrl,
                                imageQualityMode,
                                networkTier,
                                forcedOriginalIds,
                            ) {
                                if (current.type == MediaType.PHOTO) {
                                    AdaptiveImageQualitySelector.selectVariant(
                                        rawUrl = current.url.ifBlank { current.thumbnailUrl },
                                        usage = ImageUsage.EXPANDED_LIGHTBOX,
                                        mode = imageQualityMode,
                                        networkTier = networkTier,
                                        forceOriginal = current.id in forcedOriginalIds,
                                    )
                                } else {
                                    null
                                }
                            }
                            val (_, isVideoCappedAt1080p) = remember(
                                current.id,
                                current.videoUrl,
                                current.dataSaverVideoUrl,
                                imageQualityMode,
                                networkTier,
                                forcedOriginalIds,
                            ) {
                                if (current.type == MediaType.VIDEO) {
                                    AdaptiveImageQualitySelector.selectVideoUrl(
                                        media = current,
                                        mode = imageQualityMode,
                                        networkTier = networkTier,
                                        forceOriginal = current.id in forcedOriginalIds,
                                    )
                                } else {
                                    "" to false
                                }
                            }
                            val canUpgradePhotoToOrig = current.type == MediaType.PHOTO &&
                                currentPhotoVariant?.variantLabel != "ORIG" &&
                                (current.url.contains("pbs.twimg.com/", ignoreCase = true) ||
                                    current.thumbnailUrl.contains("pbs.twimg.com/", ignoreCase = true))
                            val canUpgradeQuality = canUpgradePhotoToOrig || isVideoCappedAt1080p
                            val typeBadge = when (current.type) {
                                MediaType.GIF -> "GIF"
                                MediaType.VIDEO -> if (isVideoCappedAt1080p) "1080p · MAX" else "VIDEO"
                                MediaType.PHOTO -> when {
                                    canUpgradePhotoToOrig -> "${currentPhotoVariant?.variantLabel ?: "1080p"} · ORIG"
                                    else -> currentPhotoVariant?.variantLabel ?: "ORIG"
                                }
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.16f),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .let { base ->
                                        if (canUpgradeQuality) {
                                            base.clickable {
                                                bumpChromeTimer()
                                                forcedOriginalIds = forcedOriginalIds + current.id
                                            }
                                        } else {
                                            base
                                        }
                                    }
                                    .testTag("lightbox_quality_badge"),
                            ) {
                                Text(
                                    text = typeBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                            if (mediaList.size > 1) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.55f),
                                ) {
                                    Text(
                                        text = "${pagerState.currentPage + 1} / ${mediaList.size}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        // Save & Share buttons
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onSaveMedia != null) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.55f),
                                ) {
                                    IconButton(
                                        onClick = {
                                            bumpChromeTimer()
                                            if (!isSaving) {
                                                scope.launch {
                                                    isSaving = true
                                                    onSaveMedia(current)
                                                        .onSuccess { onShowMessage("Saved to Gallery") }
                                                        .onFailure { err ->
                                                            onShowMessage(err.message ?: "Failed to save media")
                                                        }
                                                    isSaving = false
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("lightbox_save_button"),
                                    ) {
                                        if (isSaving) {
                                            IlayLoadingIndicator(
                                                size = 18.dp,
                                                color = Color.White,
                                            )
                                        } else {
                                            Icon(
                                                Icons.Outlined.Download,
                                                contentDescription = "Save media to gallery",
                                                tint = Color.White,
                                            )
                                        }
                                    }
                                }
                            }

                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.55f),
                            ) {
                                IconButton(
                                    onClick = {
                                        bumpChromeTimer()
                                        val shareTarget = current.videoUrl?.takeIf { it.isNotBlank() }
                                            ?: current.url.ifBlank { current.thumbnailUrl }
                                        if (shareTarget.isNotBlank()) {
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareTarget)
                                            }
                                            context.startActivity(Intent.createChooser(intent, "Share media"))
                                        }
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("lightbox_share_button"),
                                ) {
                                    Icon(
                                        Icons.Outlined.Share,
                                        contentDescription = "Share media link",
                                        tint = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Chrome Scrim: Page Indicator Dots + Expandable ALT Text
            AnimatedVisibility(
                visible = chromeVisible && dragProgress < 0.2f && (mediaList.size > 1 || current.altText.isNotBlank()),
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (current.altText.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.Black.copy(alpha = 0.7f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    altExpanded = !altExpanded
                                    bumpChromeTimer()
                                }
                                .animateContentSize(IlayMotion.spatialDefault())
                                .testTag("lightbox_alt_card"),
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = Color.White.copy(alpha = 0.2f),
                                    ) {
                                        Text(
                                            text = "ALT",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = if (altExpanded) "Tap to collapse description" else "Image description · Tap to expand",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.72f),
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = current.altText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White,
                                    maxLines = if (altExpanded) 12 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = if (altExpanded) {
                                        Modifier.verticalScroll(rememberScrollState())
                                    } else {
                                        Modifier
                                    },
                                )
                            }
                        }
                    }

                    // M3E expanding pill page dots
                    if (mediaList.size > 1) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            repeat(mediaList.size) { idx ->
                                val selected = idx == pagerState.currentPage
                                val dotWidth by animateDpAsState(
                                    targetValue = if (selected) 22.dp else 7.dp,
                                    animationSpec = IlayMotion.spatialDefault(),
                                    label = "pagerDotW",
                                )
                                Box(
                                    modifier = Modifier
                                        .height(7.dp)
                                        .width(dotWidth)
                                        .clip(CircleShape)
                                        .background(
                                            if (selected) Color.White else Color.White.copy(alpha = 0.38f)
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LightboxPhotoPage(
    media: MediaAttachment,
    isActivePage: Boolean,
    forceOriginal: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onSingleTap: () -> Unit,
    onVerticalDrag: (Float) -> Unit,
    onVerticalDragEnd: () -> Unit,
) {
    val context = LocalContext.current
    val imageQualityMode = LocalImageQualityMode.current
    val scope = rememberCoroutineScope()
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val scaleAnim = remember(media.id) { Animatable(1f) }
    var offsetX by remember(media.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(media.id) { mutableFloatStateOf(0f) }

    // Defer full-resolution download until this photo page is actually viewed by the user.
    var shouldLoadFullRes by remember(media.id) { mutableStateOf(isActivePage) }
    var isLoadingFullRes by remember(media.id, forceOriginal) { mutableStateOf(false) }

    LaunchedEffect(isActivePage) {
        if (isActivePage) {
            shouldLoadFullRes = true
        } else if (scaleAnim.value > 1f) {
            scaleAnim.snapTo(1f)
            offsetX = 0f
            offsetY = 0f
        }
    }

    fun clampOffset(rawX: Float, rawY: Float, currentScale: Float): Offset {
        if (currentScale <= 1f || containerSize == IntSize.Zero) return Offset.Zero
        val maxX = ((containerSize.width * (currentScale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((containerSize.height * (currentScale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(
            x = rawX.coerceIn(-maxX, maxX),
            y = rawY.coerceIn(-maxY, maxY),
        )
    }

    val rawMediaUrl = media.url.ifBlank { media.thumbnailUrl }
    val rawThumbUrl = media.thumbnailUrl.ifBlank { media.url }
    val imageRequest = remember(
        rawMediaUrl,
        rawThumbUrl,
        context,
        imageQualityMode,
        shouldLoadFullRes,
        forceOriginal,
    ) {
        if (shouldLoadFullRes) {
            IlayImageCache.lightboxImageRequest(
                context = context,
                highResUrl = rawMediaUrl,
                thumbnailUrl = rawThumbUrl,
                mode = imageQualityMode,
                forceOriginal = forceOriginal,
            )
        } else {
            // Adjacent pager pages reuse the already-cached lower-res timeline preview until swiped into view
            IlayImageCache.cardMediaRequest(
                context = context,
                rawUrl = rawThumbUrl,
                compact = false,
                mode = imageQualityMode,
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(media.id) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { tapOffset ->
                        scope.launch {
                            if (scaleAnim.value > 1.15f) {
                                offsetX = 0f
                                offsetY = 0f
                                onZoomChanged(false)
                                scaleAnim.animateTo(1f, IlayMotion.spatialDefault())
                            } else {
                                val targetScale = 2.5f
                                val centerX = containerSize.width / 2f
                                val centerY = containerSize.height / 2f
                                val clamped = clampOffset(
                                    rawX = (centerX - tapOffset.x) * (targetScale - 1f),
                                    rawY = (centerY - tapOffset.y) * (targetScale - 1f),
                                    currentScale = targetScale,
                                )
                                offsetX = clamped.x
                                offsetY = clamped.y
                                onZoomChanged(true)
                                scaleAnim.animateTo(targetScale, IlayMotion.spatialDefault())
                            }
                        }
                    },
                )
            }
            .pointerInput(media.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var verticalDismissDragging = false
                    var lockedHorizontalForPager = false
                    var accumDx = 0f
                    var accumDy = 0f

                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        if (pointerCount >= 2 || scaleAnim.value > 1.05f) {
                            // Multi-touch pinch or zoomed panning: consume events so pager does not steal them
                            val newScale = (scaleAnim.value * zoomChange).coerceIn(1f, 5f)
                            scope.launch { scaleAnim.snapTo(newScale) }
                            val clamped = clampOffset(
                                rawX = offsetX + panChange.x,
                                rawY = offsetY + panChange.y,
                                currentScale = newScale,
                            )
                            offsetX = clamped.x
                            offsetY = clamped.y
                            onZoomChanged(newScale > 1.05f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pointerCount == 1 && panChange != Offset.Zero) {
                            accumDx += panChange.x
                            accumDy += panChange.y
                            if (!verticalDismissDragging && !lockedHorizontalForPager) {
                                if (abs(accumDy) > 14f && abs(accumDy) > abs(accumDx) * 1.25f) {
                                    verticalDismissDragging = true
                                } else if (abs(accumDx) > 14f) {
                                    lockedHorizontalForPager = true
                                }
                            }
                            if (verticalDismissDragging) {
                                onVerticalDrag(panChange.y)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (verticalDismissDragging) {
                        onVerticalDragEnd()
                    }
                    if (scaleAnim.value <= 1.05f) {
                        offsetX = 0f
                        offsetY = 0f
                        onZoomChanged(false)
                        if (scaleAnim.value != 1f) {
                            scope.launch { scaleAnim.animateTo(1f, IlayMotion.spatialDefault()) }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // AsyncImage renders the cached lower-res timeline preview on frame 0 via placeholderMemoryCacheKey
        // while downloading the full-resolution variant in the background.
        AsyncImage(
            model = imageRequest,
            contentDescription = media.altText.ifBlank { "Full-screen photo" },
            contentScale = ContentScale.Fit,
            onLoading = { if (shouldLoadFullRes) isLoadingFullRes = true },
            onSuccess = { isLoadingFullRes = false },
            onError = { isLoadingFullRes = false },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scaleAnim.value,
                    scaleY = scaleAnim.value,
                    translationX = offsetX,
                    translationY = offsetY,
                ),
        )

        AnimatedVisibility(
            visible = isLoadingFullRes && isActivePage,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 76.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.68f),
                modifier = Modifier.testTag("lightbox_loading_full_res_pill"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    IlayLoadingIndicator(
                        size = 16.dp,
                        color = Color.White,
                    )
                    Text(
                        text = stringResource(R.string.lightbox_loading_full_res),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

private val PLAYBACK_SPEED_STEPS = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.5f)

private fun formatSpeedBadge(speed: Float): String = when {
    abs(speed - 1.0f) < 0.01f -> "1x"
    abs(speed - 1.5f) < 0.01f -> "1.5x"
    abs(speed - 2.0f) < 0.01f -> "2x"
    abs(speed - 0.5f) < 0.01f -> "0.5x"
    else -> "${speed}x"
}

@OptIn(UnstableApi::class)
@Composable
private fun LightboxVideoPage(
    media: MediaAttachment,
    videoUrl: String,
    isActivePage: Boolean,
    chromeVisible: Boolean,
    hasBottomPagerOverlay: Boolean,
    onToggleChrome: () -> Unit,
    onChromeInteraction: () -> Unit,
    onScrubbingChanged: (Boolean) -> Unit,
    onVerticalDrag: (Float) -> Unit,
    onVerticalDragEnd: () -> Unit,
) {
    val context = LocalContext.current
    val okHttpClient = LocalMediaOkHttpClient.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val normalizedVideoUrl = remember(videoUrl) { IlayMediaCache.normalizeMediaStreamUrl(videoUrl) }

    var isBuffering by remember(media.id) { mutableStateOf(true) }
    var hasRenderedFirstFrame by remember(media.id) { mutableStateOf(false) }
    var videoFailed by remember(media.id) { mutableStateOf(false) }
    var errorDetail by remember(media.id) { mutableStateOf<String?>(null) }
    var isPlaying by remember(media.id) { mutableStateOf(true) }
    var isPlayerActivelyPlaying by remember(media.id) { mutableStateOf(false) }
    var hasCompleted by remember(media.id) { mutableStateOf(false) }
    var isMuted by remember(media.id) { mutableStateOf(media.type == MediaType.GIF) }
    var playbackSpeedIndex by remember(media.id) { mutableIntStateOf(0) }
    var currentPositionMs by remember(media.id) { mutableLongStateOf(0L) }
    var bufferedPositionMs by remember(media.id) { mutableLongStateOf(0L) }
    var durationMs by remember(media.id) { mutableLongStateOf(media.durationMs) }
    var isScrubbing by remember(media.id) { mutableStateOf(false) }
    var scrubFraction by remember(media.id) { mutableFloatStateOf(0f) }
    var retryNonce by remember(media.id) { mutableIntStateOf(0) }
    var loadedUrl by remember(media.id) { mutableStateOf<String?>(null) }
    var loadedNonce by remember(media.id) { mutableIntStateOf(-1) }
    var viewportWidthPx by remember(media.id) { mutableIntStateOf(0) }

    val playbackSpeed = PLAYBACK_SPEED_STEPS[playbackSpeedIndex % PLAYBACK_SPEED_STEPS.size]
    val latestIsActive by rememberUpdatedState(isActivePage)

    val player = remember(media.id) {
        IlayMediaCache.createExoPlayer(context, okHttpClient).apply {
            repeatMode = if (media.type == MediaType.GIF) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            volume = if (media.type == MediaType.GIF) 0f else 1f
        }
    }

    // Prepare & load MediaItem only while this page is active in the HorizontalPager
    LaunchedEffect(player, media.id, normalizedVideoUrl, isActivePage, retryNonce) {
        if (!isActivePage || normalizedVideoUrl.isBlank()) return@LaunchedEffect
        val needsReload = loadedUrl != normalizedVideoUrl || loadedNonce != retryNonce
        if (needsReload) {
            val resumeMs = if (loadedNonce == retryNonce) currentPositionMs else 0L
            loadedUrl = normalizedVideoUrl
            loadedNonce = retryNonce
            isBuffering = true
            videoFailed = false
            errorDetail = null
            player.setMediaItem(IlayMediaCache.buildMediaItem(media.id, normalizedVideoUrl))
            if (resumeMs > 0L) {
                player.seekTo(resumeMs)
            }
            player.prepare()
        }
        player.playWhenReady = isPlaying && !hasCompleted && !videoFailed
    }

    // Pause cleanly when swiping away from this pager page
    LaunchedEffect(isActivePage) {
        if (!isActivePage) {
            val pos = player.currentPosition
            if (pos > 0L) currentPositionMs = pos
            player.playWhenReady = false
            isPlayerActivelyPlaying = false
        }
    }

    // Apply mute & speed dynamically
    LaunchedEffect(player, isMuted) {
        player.volume = if (isMuted) 0f else 1f
    }
    LaunchedEffect(player, playbackSpeed) {
        player.setPlaybackSpeed(playbackSpeed)
    }

    // Poll position/buffered progress cleanly while active and playing
    LaunchedEffect(player, media.id, isActivePage, isPlaying, videoFailed) {
        while (isActivePage && !videoFailed) {
            if (!isScrubbing) {
                val d = player.duration
                if (d > 0L && d != androidx.media3.common.C.TIME_UNSET) {
                    durationMs = d
                }
                val p = player.currentPosition.coerceAtLeast(0L)
                currentPositionMs = if (durationMs > 0L) p.coerceAtMost(durationMs) else p
                bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L)
            }
            delay(if (isPlaying) 150L else 400L)
        }
    }

    DisposableEffect(player, media.id, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> isBuffering = true
                    Player.STATE_READY -> {
                        isBuffering = false
                        val d = player.duration
                        if (d > 0L && d != androidx.media3.common.C.TIME_UNSET) {
                            durationMs = d
                        }
                    }
                    Player.STATE_ENDED -> {
                        isBuffering = false
                        if (media.type != MediaType.GIF) {
                            isPlaying = false
                            isPlayerActivelyPlaying = false
                            hasCompleted = true
                            val d = player.duration
                            if (d > 0L && d != androidx.media3.common.C.TIME_UNSET) {
                                durationMs = d
                                currentPositionMs = d
                            }
                        }
                    }
                    Player.STATE_IDLE -> Unit
                }
            }

            override fun onRenderedFirstFrame() {
                isBuffering = false
                hasRenderedFirstFrame = true
            }

            override fun onIsPlayingChanged(playingNow: Boolean) {
                isPlayerActivelyPlaying = playingNow && latestIsActive
                if (latestIsActive && !isScrubbing && !hasCompleted) {
                    isPlaying = playingNow || player.playWhenReady
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                videoFailed = true
                isPlaying = false
                isPlayerActivelyPlaying = false
                errorDetail = error.errorCodeName
            }
        }
        player.addListener(listener)

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                val pos = player.currentPosition
                if (pos > 0L) currentPositionMs = pos
                player.playWhenReady = false
                isPlaying = false
                isPlayerActivelyPlaying = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            runCatching {
                player.playWhenReady = false
                player.release()
            }
        }
    }

    val togglePlayPause: () -> Unit = {
        onChromeInteraction()
        if (isPlaying) {
            currentPositionMs = player.currentPosition.coerceAtLeast(0L)
            player.playWhenReady = false
            isPlaying = false
        } else {
            if (hasCompleted) {
                currentPositionMs = 0L
                player.seekTo(0L)
                hasCompleted = false
            }
            if (player.playbackState == Player.STATE_IDLE && normalizedVideoUrl.isNotBlank()) {
                player.setMediaItem(IlayMediaCache.buildMediaItem(media.id, normalizedVideoUrl))
                player.prepare()
            }
            player.playWhenReady = true
            isPlaying = true
        }
    }

    val liveFraction = if (durationMs > 0L) {
        (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val sliderFraction = if (isScrubbing) scrubFraction else liveFraction
    val displayedPositionMs = if (isScrubbing && durationMs > 0L) {
        (scrubFraction * durationMs).toLong()
    } else {
        currentPositionMs
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewportWidthPx = it.width }
            .pointerInput(media.id, durationMs, viewportWidthPx) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
                    onDoubleTap = { tapOffset ->
                        if (media.type == MediaType.VIDEO && durationMs > 0L && viewportWidthPx > 0 && !videoFailed) {
                            onChromeInteraction()
                            val deltaMs = if (tapOffset.x < viewportWidthPx * 0.45f) -10_000L else 10_000L
                            val targetMs = (player.currentPosition + deltaMs).coerceIn(0L, durationMs)
                            currentPositionMs = targetMs
                            if (targetMs < durationMs - 250L) {
                                hasCompleted = false
                            }
                            player.seekTo(targetMs)
                        } else {
                            togglePlayPause()
                        }
                    },
                )
            }
            .pointerInput(media.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var verticalDragging = false
                    var accumDx = 0f
                    var accumDy = 0f
                    do {
                        val event = awaitPointerEvent()
                        val pan = event.calculatePan()
                        if (event.changes.count { it.pressed } == 1 && pan != Offset.Zero) {
                            accumDx += pan.x
                            accumDy += pan.y
                            if (!verticalDragging && abs(accumDy) > 16f && abs(accumDy) > abs(accumDx) * 1.3f) {
                                verticalDragging = true
                            }
                            if (verticalDragging) {
                                onVerticalDrag(pan.y)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (verticalDragging) onVerticalDragEnd()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (!videoFailed && normalizedVideoUrl.isNotBlank()) {
            val shouldKeepScreenOn = media.type == MediaType.VIDEO &&
                isActivePage &&
                !hasCompleted &&
                (isPlayerActivelyPlaying || (isPlaying && isBuffering))
            IlayTexturePlayerSurface(
                player = player,
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                keepScreenOn = shouldKeepScreenOn,
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds(),
            )

            // Keep cached thumbnail visible until the first Media3 frame renders (eliminates black flash)
            if (!hasRenderedFirstFrame && (media.thumbnailUrl.isNotBlank() || media.url.isNotBlank())) {
                AsyncImage(
                    model = media.thumbnailUrl.ifBlank { media.url },
                    contentDescription = media.altText.ifBlank { "Video preview" },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (isBuffering) {
                IlayLoadingIndicator(
                    size = 40.dp,
                    color = Color.White,
                )
            }

            // Always-visible sleek 3dp playback progress bar at the bottom when chrome is hidden
            if (!chromeVisible && !hasCompleted && !isBuffering && durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { liveFraction },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .testTag("lightbox_video_mini_progress"),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.25f),
                    strokeCap = StrokeCap.Butt,
                    drawStopIndicator = {},
                )
            }

            // Custom sleek Video/GIF controls overlay + seekable progress scrubber
            AnimatedVisibility(
                visible = (chromeVisible || hasCompleted) && !isBuffering,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Centered Play/Pause/Replay pill
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.58f),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        IconButton(
                            onClick = togglePlayPause,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("lightbox_video_play_pause"),
                        ) {
                            Icon(
                                imageVector = when {
                                    isPlaying -> Icons.Filled.Pause
                                    hasCompleted -> Icons.Filled.Replay
                                    else -> Icons.Filled.PlayArrow
                                },
                                contentDescription = when {
                                    isPlaying -> "Pause video"
                                    hasCompleted -> "Replay video"
                                    else -> "Play video"
                                },
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }

                    // Bottom Video Progress Bar & Controls Strip
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                                )
                            )
                            .navigationBarsPadding()
                            .padding(
                                start = 14.dp,
                                end = 14.dp,
                                top = 16.dp,
                                bottom = if (hasBottomPagerOverlay) 56.dp else 14.dp,
                            ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            IconButton(
                                onClick = togglePlayPause,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("lightbox_video_bar_play_pause"),
                            ) {
                                Icon(
                                    imageVector = when {
                                        isPlaying -> Icons.Filled.Pause
                                        hasCompleted -> Icons.Filled.Replay
                                        else -> Icons.Filled.PlayArrow
                                    },
                                    contentDescription = when {
                                        isPlaying -> "Pause"
                                        hasCompleted -> "Replay"
                                        else -> "Play"
                                    },
                                    tint = Color.White,
                                )
                            }

                            Text(
                                text = formatMediaDuration(displayedPositionMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                fontWeight = FontWeight.Medium,
                            )

                            Slider(
                                value = sliderFraction,
                                onValueChange = { fraction ->
                                    if (!isScrubbing) {
                                        isScrubbing = true
                                        onScrubbingChanged(true)
                                    }
                                    scrubFraction = fraction.coerceIn(0f, 1f)
                                },
                                onValueChangeFinished = {
                                    val targetMs = (scrubFraction * durationMs).toLong().coerceAtLeast(0L)
                                    currentPositionMs = targetMs
                                    if (durationMs > 0L && targetMs < durationMs - 250L) {
                                        hasCompleted = false
                                    }
                                    player.seekTo(targetMs)
                                    isScrubbing = false
                                    onScrubbingChanged(false)
                                },
                                enabled = durationMs > 0L,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.30f),
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("lightbox_video_scrubber"),
                            )

                            Text(
                                text = formatMediaDuration(durationMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.80f),
                            )

                            if (media.type == MediaType.VIDEO) {
                                val speedLabel = formatSpeedBadge(playbackSpeed)
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable(
                                            onClickLabel = stringResource(R.string.video_speed_cd, speedLabel),
                                            onClick = {
                                                onChromeInteraction()
                                                playbackSpeedIndex = (playbackSpeedIndex + 1) % PLAYBACK_SPEED_STEPS.size
                                            },
                                        )
                                        .testTag("lightbox_video_speed_button"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.White.copy(alpha = 0.16f),
                                    ) {
                                        Text(
                                            text = speedLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        onChromeInteraction()
                                        isMuted = !isMuted
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("lightbox_video_mute_toggle"),
                                ) {
                                    Icon(
                                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = if (isMuted) "Unmute video" else "Mute video",
                                        tint = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // High-res thumbnail + Retry fallback when video stream fails or is unavailable
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = media.thumbnailUrl.ifBlank { media.url },
                    contentDescription = media.altText.ifBlank { "Video preview" },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.Black.copy(alpha = 0.78f),
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .testTag("lightbox_video_error_card"),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    ) {
                        Text(
                            text = if (normalizedVideoUrl.isNotBlank()) {
                                stringResource(R.string.video_error_title)
                            } else {
                                stringResource(R.string.video_unavailable_title)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        if (!errorDetail.isNullOrBlank()) {
                            Text(
                                text = errorDetail!!,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.7f),
                            )
                        }
                        if (normalizedVideoUrl.isNotBlank()) {
                            FilledTonalButton(
                                onClick = {
                                    videoFailed = false
                                    errorDetail = null
                                    isBuffering = true
                                    isPlaying = true
                                    hasCompleted = false
                                    retryNonce++
                                },
                                shape = CircleShape,
                                modifier = Modifier.testTag("lightbox_video_retry_button"),
                            ) {
                                Text(stringResource(R.string.action_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatMediaDuration(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
