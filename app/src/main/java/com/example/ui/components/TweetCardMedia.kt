package com.example.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.example.R
import com.example.data.remote.AdaptiveImageQualitySelector
import com.example.data.remote.IlayImageCache
import com.example.data.remote.LocalImageQualityMode
import com.example.domain.model.MediaAttachment
import com.example.domain.model.MediaType
import com.example.ui.theme.IlayMotion
import java.util.Locale

@Composable
fun UserAvatar(
    url: String,
    displayName: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val initial = displayName.trim().removePrefix("@").firstOrNull()?.uppercaseChar()?.toString() ?: "X"
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        if (url.isNotBlank()) {
            val avatarContext = LocalContext.current
            val imageQualityMode = LocalImageQualityMode.current
            val avatarRequest = remember(url, avatarContext, imageQualityMode) {
                IlayImageCache.avatarRequest(avatarContext, url, mode = imageQualityMode)
            }
            AsyncImage(
                model = avatarRequest,
                contentDescription = "$displayName avatar",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

internal const val TWEET_MEDIA_MIN_ASPECT_RATIO = 1f
internal const val TWEET_MEDIA_MAX_ASPECT_RATIO = 16f / 9f

/**
 * Clamps a media attachment's natural aspect ratio (`width / height`) to `[1:1, 16:9]`:
 * - Tall/vertical content (e.g. 9:16, 4:5, 3:4) clamps to `1:1` so long-form media never
 *   dominates vertical feed space.
 * - Mid-range ratios (e.g. 1:1, 4:3, 3:2) preserve their exact natural framing.
 * - Ultra-wide panoramas (e.g. 21:9) clamp to `16:9`.
 * - Missing or invalid dimensions fall back safely to `16:9`.
 */
internal fun clampedTweetMediaAspectRatio(item: MediaAttachment?): Float {
    if (item == null || item.width <= 0 || item.height <= 0) {
        return TWEET_MEDIA_MAX_ASPECT_RATIO
    }
    val naturalRatio = item.width.toFloat() / item.height.toFloat()
    if (!naturalRatio.isFinite() || naturalRatio <= 0f) {
        return TWEET_MEDIA_MAX_ASPECT_RATIO
    }
    return naturalRatio.coerceIn(TWEET_MEDIA_MIN_ASPECT_RATIO, TWEET_MEDIA_MAX_ASPECT_RATIO)
}

@Composable
internal fun CompactMediaThumbnail(
    media: List<MediaAttachment>,
    hidden: Boolean,
    onRevealSensitive: () -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
) {
    val context = LocalContext.current
    val first = media.first()
    Box(
        modifier = Modifier
            .size(80.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .clickable {
                if (hidden) onRevealSensitive() else onOpenMedia(media, 0)
            },
    ) {
        if (!hidden) {
            val compactThumbUrl = first.thumbnailUrl.ifBlank { first.url }
            val imageQualityMode = LocalImageQualityMode.current
            val compactRequest = remember(compactThumbUrl, context, imageQualityMode) {
                IlayImageCache.cardMediaRequest(
                    context = context,
                    rawUrl = compactThumbUrl,
                    compact = true,
                    mode = imageQualityMode,
                )
            }
            AsyncImage(
                model = compactRequest,
                contentDescription = "Post media thumbnail",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.VisibilityOff,
                    contentDescription = "Sensitive media hidden",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (!hidden && first.type != MediaType.PHOTO) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        } else if (!hidden && media.size > 1) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp),
            ) {
                Text(
                    text = "1/${media.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.SensitiveMediaCover(
    onReveal: () -> Unit,
) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black.copy(alpha = 0.88f))
            .clickable(onClick = onReveal),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.VisibilityOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sensitive media · Tap to view", style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
    }
}

/**
 * Ilay-style Card Media Showcase:
 * - Clamps single-media and multi-media carousel frames to `[1:1, 16:9]` based on the first
 *   attachment's natural aspect ratio, while tapping opens the full uncropped asset in the lightbox.
 * - Multi-media (2-4 items): inline swipeable HorizontalPager gallery carousel with top-right
 *   "1 / N" pill counter and bottom-center morphing page dots.
 */
@Composable
fun TweetMediaGrid(
    media: List<MediaAttachment>,
    blurred: Boolean,
    onMediaClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val frameShape = RoundedCornerShape(18.dp)
    val frameBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val firstMedia = media.firstOrNull()
    val mediaAspectRatio = remember(firstMedia?.width, firstMedia?.height) {
        clampedTweetMediaAspectRatio(firstMedia)
    }

    if (media.size == 1) {
        MediaTile(
            item = media.first(),
            blurred = blurred,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(mediaAspectRatio)
                .clip(frameShape)
                .clipToBounds()
                .border(1.dp, frameBorderColor, frameShape),
            onClick = { onMediaClick(0) },
        )
    } else if (media.size > 1) {
        val pagerState = rememberPagerState(pageCount = { media.size })

        Box(
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(mediaAspectRatio)
                .clip(frameShape)
                .clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, frameBorderColor, frameShape),
        ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                MediaTile(
                    item = media[page],
                    blurred = blurred,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { onMediaClick(page) },
                )
            }

            if (!blurred) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(44.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f))
                            )
                        )
                )

                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.68f),
                    border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.22f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${media.size}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.48f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(media.size) { index ->
                            val selected = pagerState.currentPage == index
                            val dotWidth by animateDpAsState(
                                targetValue = if (selected) 18.dp else 6.dp,
                                animationSpec = IlayMotion.spatialBouncy(),
                                label = "galleryDotWidth",
                            )
                            Box(
                                modifier = Modifier
                                    .width(dotWidth)
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) Color.White else Color.White.copy(alpha = 0.45f)
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaTile(
    item: MediaAttachment,
    blurred: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val tileContext = LocalContext.current
    val imageQualityMode = LocalImageQualityMode.current
    val inlineGifCoordinator = LocalInlineGifCoordinator.current
    val mediaUrl = item.thumbnailUrl.ifBlank { item.url }
    val mediaRequest = remember(mediaUrl, tileContext, imageQualityMode) {
        IlayImageCache.cardMediaRequest(
            context = tileContext,
            rawUrl = mediaUrl,
            compact = false,
            mode = imageQualityMode,
        )
    }
    val (gifStreamUrl, _) = remember(
        item.id,
        item.type,
        item.videoUrl,
        item.dataSaverVideoUrl,
        tileContext,
        imageQualityMode,
    ) {
        if (item.type == MediaType.GIF && !item.videoUrl.isNullOrBlank()) {
            val networkTier = AdaptiveImageQualitySelector.detectNetworkTier(tileContext)
            AdaptiveImageQualitySelector.selectVideoUrl(
                media = item,
                mode = imageQualityMode,
                networkTier = networkTier,
                forceOriginal = false,
            )
        } else {
            "" to false
        }
    }
    val canPlayGifInline = item.type == MediaType.GIF && !blurred && gifStreamUrl.isNotBlank()
    val gifKey = remember(item.id, gifStreamUrl) { "${item.id}|$gifStreamUrl" }
    var inlineGifFailed by remember(gifKey) { mutableStateOf(false) }
    val isInlineGifActive = canPlayGifInline && !inlineGifFailed && inlineGifCoordinator.activeGifKey == gifKey

    DisposableEffect(gifKey) {
        onDispose {
            inlineGifCoordinator.stop(gifKey)
        }
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(
                onClickLabel = when {
                    isInlineGifActive -> stringResource(R.string.cd_pause_gif)
                    canPlayGifInline && !inlineGifFailed -> stringResource(R.string.cd_play_gif)
                    else -> null
                },
                onClick = {
                    if (canPlayGifInline && !inlineGifFailed) {
                        inlineGifCoordinator.toggle(gifKey)
                    } else {
                        onClick()
                    }
                },
            )
            .let { base ->
                if (item.type == MediaType.GIF) base.testTag("media_gif_tile_${item.id}") else base
            },
    ) {
        if (isInlineGifActive) {
            IlayInlineGifPlayer(
                gifKey = gifKey,
                mediaId = item.id,
                streamUrl = gifStreamUrl,
                thumbnailRequest = mediaRequest,
                contentDescription = item.altText.ifBlank { stringResource(R.string.gif_badge) },
                onPlaybackFailed = { inlineGifFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AsyncImage(
                model = mediaRequest,
                contentDescription = item.altText.ifBlank { "Attached media" },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!blurred && item.altText.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.68f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            ) {
                Text(
                    text = "ALT",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (item.type == MediaType.VIDEO || (item.type == MediaType.GIF && !isInlineGifActive)) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = if (item.type == MediaType.GIF) {
                        stringResource(R.string.cd_play_gif)
                    } else {
                        "Play video"
                    },
                    tint = Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        if (item.type == MediaType.VIDEO || item.type == MediaType.GIF) {
            val badge = when {
                item.type == MediaType.GIF && isInlineGifActive -> stringResource(R.string.gif_badge)
                item.type == MediaType.GIF && canPlayGifInline && !inlineGifFailed -> stringResource(R.string.gif_tap_to_play)
                item.type == MediaType.GIF -> stringResource(R.string.gif_badge)
                else -> formatDuration(item.durationMs)
            }
            if (badge.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
        }
        if (item.type == MediaType.GIF && !blurred) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        onClickLabel = stringResource(R.string.cd_expand_media),
                        onClick = {
                            inlineGifCoordinator.stop(gifKey)
                            onClick()
                        },
                    )
                    .testTag("gif_expand_button_${item.id}"),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.70f),
                    border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.28f)),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInFull,
                        contentDescription = stringResource(R.string.cd_expand_media),
                        tint = Color.White,
                        modifier = Modifier
                            .padding(7.dp)
                            .size(16.dp),
                    )
                }
            }
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "VIDEO"
    val totalSec = durationMs / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}
