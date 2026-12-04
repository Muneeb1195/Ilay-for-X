package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.data.remote.TranslationResult
import com.example.domain.model.FeedDensity
import com.example.domain.model.MediaAttachment
import com.example.domain.model.SwipeAction
import com.example.domain.model.Tweet
import com.example.ui.theme.BookmarkAmber
import com.example.ui.theme.IlayMotion
import com.example.ui.theme.LikeRose
import com.example.ui.theme.RepostEmerald
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val COLLAPSE_CHAR_THRESHOLD = 280

/**
 * Deliberate horizontal swipe wrapper for tweet cards.
 * - Enforces a strict horizontal intent lock (26dp dead-zone and >= 2.4x horizontal-to-vertical ratio)
 *   so vertical feed scrolling never accidentally triggers swipe actions.
 * - Applies damped pull resistance (0.58x) and requires dragging past a firm distance threshold
 *   (>= 116dp or 34% of card width) with no accidental velocity-flick triggers.
 * - Respects inner horizontal gestures (such as multi-photo carousels) by ignoring consumed events.
 */
@Composable
fun SwipeableTweetCard(
    tweet: Tweet,
    density: FeedDensity,
    swipeRightAction: SwipeAction,
    swipeLeftAction: SwipeAction,
    showRankBadge: Boolean,
    blurSensitiveMedia: Boolean,
    onOpenThread: (Tweet) -> Unit,
    onOpenProfile: (String) -> Unit,
    onLike: (Tweet) -> Unit,
    onRepost: (Tweet) -> Unit,
    onQuote: (Tweet) -> Unit,
    onReply: (Tweet) -> Unit,
    onBookmark: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
    modifier: Modifier = Modifier,
    onVotePoll: (Tweet, Int) -> Unit = { _, _ -> },
    onDelete: ((Tweet) -> Unit)? = null,
    onNotInterested: ((Tweet) -> Unit)? = null,
    onShowLessFromAuthor: ((Tweet) -> Unit)? = null,
    onMarkAsNsfw: ((Tweet) -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val densityLocal = LocalDensity.current
    val scope = rememberCoroutineScope()

    val canSwipeRight = swipeRightAction != SwipeAction.NONE
    val canSwipeLeft = swipeLeftAction != SwipeAction.NONE

    if (!canSwipeRight && !canSwipeLeft) {
        TweetCardContent(
            tweet = tweet,
            density = density,
            showRankBadge = showRankBadge,
            blurSensitiveMedia = blurSensitiveMedia,
            onOpenThread = onOpenThread,
            onOpenProfile = onOpenProfile,
            onLike = onLike,
            onRepost = onRepost,
            onQuote = onQuote,
            onReply = onReply,
            onBookmark = onBookmark,
            onOpenMedia = onOpenMedia,
            modifier = modifier,
            onVotePoll = onVotePoll,
            onDelete = onDelete,
            onNotInterested = onNotInterested,
            onShowLessFromAuthor = onShowLessFromAuthor,
            onMarkAsNsfw = onMarkAsNsfw,
        )
        return
    }

    val lockHorizontalSlopPx = with(densityLocal) { 26.dp.toPx() }
    val verticalBailSlopPx = with(densityLocal) { 10.dp.toPx() }
    val minTriggerPx = with(densityLocal) { 116.dp.toPx() }
    val maxDragPx = with(densityLocal) { 156.dp.toPx() }

    val offsetX = remember(tweet.id) { Animatable(0f) }
    var cardWidthPx by remember { mutableFloatStateOf(0f) }

    val triggerDistancePx = max(minTriggerPx, cardWidthPx * 0.34f).coerceAtMost(maxDragPx - 8f)
    val currentOffset = offsetX.value
    val activeAction = when {
        currentOffset > 4f && canSwipeRight -> swipeRightAction
        currentOffset < -4f && canSwipeLeft -> swipeLeftAction
        else -> SwipeAction.NONE
    }
    val pullFraction = (abs(currentOffset) / triggerDistancePx.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val isArmed = abs(currentOffset) >= triggerDistancePx && activeAction != SwipeAction.NONE

    val actionTint = when (activeAction) {
        SwipeAction.LIKE -> LikeRose
        SwipeAction.REPOST -> RepostEmerald
        SwipeAction.BOOKMARK -> BookmarkAmber
        SwipeAction.REPLY -> MaterialTheme.colorScheme.primary
        SwipeAction.NONE -> Color.Transparent
    }
    val actionIcon = when (activeAction) {
        SwipeAction.LIKE -> Icons.Filled.Favorite
        SwipeAction.REPOST -> Icons.Filled.Repeat
        SwipeAction.BOOKMARK -> Icons.Filled.Bookmark
        SwipeAction.REPLY -> Icons.AutoMirrored.Outlined.Reply
        SwipeAction.NONE -> Icons.Outlined.FavoriteBorder
    }
    val bgColor by animateColorAsState(
        targetValue = when {
            activeAction == SwipeAction.NONE -> Color.Transparent
            isArmed -> actionTint.copy(alpha = 0.30f)
            else -> actionTint.copy(alpha = 0.08f + pullFraction * 0.12f)
        },
        animationSpec = IlayMotion.effectsDefault(),
        label = "swipeBg",
    )
    val badgeScale by animateFloatAsState(
        targetValue = if (isArmed) 1.12f else 0.88f + (pullFraction * 0.14f),
        animationSpec = IlayMotion.spatialBouncy(),
        label = "swipeBadgeScale",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { cardWidthPx = it.width.toFloat() }
            .pointerInput(tweet.id, canSwipeRight, canSwipeLeft, triggerDistancePx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDx = 0f
                    var totalDy = 0f
                    var lockedHorizontal = false
                    var lastArmed: Int? = null
                    val pointerId = down.id

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) {
                            val finalOffset = offsetX.value
                            val firedDir = when {
                                lockedHorizontal && finalOffset >= triggerDistancePx && canSwipeRight -> 1
                                lockedHorizontal && finalOffset <= -triggerDistancePx && canSwipeLeft -> -1
                                else -> 0
                            }
                            if (firedDir == 1) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                dispatchSwipeAction(swipeRightAction, tweet, onLike, onRepost, onBookmark, onReply)
                            } else if (firedDir == -1) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                dispatchSwipeAction(swipeLeftAction, tweet, onLike, onRepost, onBookmark, onReply)
                            }
                            if (offsetX.value != 0f) {
                                scope.launch {
                                    offsetX.animateTo(0f, animationSpec = IlayMotion.spatialDefault())
                                }
                            }
                            break
                        }

                        if (change.isConsumed && !lockedHorizontal) break

                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y

                        if (!lockedHorizontal) {
                            if (abs(totalDy) > verticalBailSlopPx && abs(totalDy) > abs(totalDx) * 0.55f) break
                            val wantsRight = totalDx > 0f && canSwipeRight
                            val wantsLeft = totalDx < 0f && canSwipeLeft
                            if ((wantsRight || wantsLeft) &&
                                abs(totalDx) >= lockHorizontalSlopPx &&
                                abs(totalDx) >= abs(totalDy) * 2.4f
                            ) {
                                lockedHorizontal = true
                                change.consume()
                            }
                        } else {
                            change.consume()
                            val rawTravel = if (totalDx > 0f) {
                                (totalDx - lockHorizontalSlopPx).coerceAtLeast(0f)
                            } else {
                                (totalDx + lockHorizontalSlopPx).coerceAtMost(0f)
                            }
                            val damped = (rawTravel * 0.58f).coerceIn(
                                if (canSwipeLeft) -maxDragPx else 0f,
                                if (canSwipeRight) maxDragPx else 0f,
                            )
                            scope.launch { offsetX.snapTo(damped) }

                            val nowArmed = when {
                                damped >= triggerDistancePx && canSwipeRight -> 1
                                damped <= -triggerDistancePx && canSwipeLeft -> -1
                                else -> null
                            }
                            if (nowArmed != lastArmed) {
                                if (nowArmed != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                lastArmed = nowArmed
                            }
                        }
                    }

                    if (offsetX.value != 0f && !offsetX.isRunning) {
                        scope.launch {
                            offsetX.animateTo(0f, animationSpec = IlayMotion.spatialDefault())
                        }
                    }
                }
            },
    ) {
        if (abs(currentOffset) > 2f && activeAction != SwipeAction.NONE) {
            val alignment = if (currentOffset < 0f) Alignment.CenterEnd else Alignment.CenterStart
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(horizontal = if (density == FeedDensity.COMPACT) 10.dp else 12.dp, vertical = if (density == FeedDensity.COMPACT) 3.dp else 6.dp)
                    .clip(RoundedCornerShape(if (density == FeedDensity.COMPACT) 16.dp else 22.dp))
                    .background(bgColor)
                    .padding(horizontal = 22.dp),
                contentAlignment = alignment,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.scale(badgeScale),
                ) {
                    Icon(
                        imageVector = actionIcon,
                        contentDescription = activeAction.label,
                        tint = if (isArmed) actionTint else actionTint.copy(alpha = 0.72f),
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isArmed) activeAction.label else "Pull · ${activeAction.label}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isArmed) FontWeight.Bold else FontWeight.Medium,
                        color = if (isArmed) actionTint else actionTint.copy(alpha = 0.78f),
                    )
                }
            }
        }

        TweetCardContent(
            tweet = tweet,
            density = density,
            showRankBadge = showRankBadge,
            blurSensitiveMedia = blurSensitiveMedia,
            onOpenThread = onOpenThread,
            onOpenProfile = onOpenProfile,
            onLike = onLike,
            onRepost = onRepost,
            onQuote = onQuote,
            onReply = onReply,
            onBookmark = onBookmark,
            onOpenMedia = onOpenMedia,
            modifier = Modifier.offset { IntOffset(x = offsetX.value.roundToInt(), y = 0) },
            onVotePoll = onVotePoll,
            onDelete = onDelete,
            onNotInterested = onNotInterested,
            onShowLessFromAuthor = onShowLessFromAuthor,
            onMarkAsNsfw = onMarkAsNsfw,
        )
    }
}

private fun dispatchSwipeAction(
    action: SwipeAction,
    tweet: Tweet,
    onLike: (Tweet) -> Unit,
    onRepost: (Tweet) -> Unit,
    onBookmark: (Tweet) -> Unit,
    onReply: (Tweet) -> Unit,
) {
    when (action) {
        SwipeAction.LIKE -> onLike(tweet)
        SwipeAction.REPOST -> onRepost(tweet)
        SwipeAction.BOOKMARK -> onBookmark(tweet)
        SwipeAction.REPLY -> onReply(tweet)
        SwipeAction.NONE -> Unit
    }
}

@Composable
fun TweetCardContent(
    tweet: Tweet,
    density: FeedDensity,
    showRankBadge: Boolean,
    blurSensitiveMedia: Boolean,
    onOpenThread: (Tweet) -> Unit,
    onOpenProfile: (String) -> Unit,
    onLike: (Tweet) -> Unit,
    onRepost: (Tweet) -> Unit,
    onQuote: (Tweet) -> Unit,
    onReply: (Tweet) -> Unit,
    onBookmark: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
    modifier: Modifier = Modifier,
    onVotePoll: (Tweet, Int) -> Unit = { _, _ -> },
    onDelete: ((Tweet) -> Unit)? = null,
    onNotInterested: ((Tweet) -> Unit)? = null,
    onShowLessFromAuthor: ((Tweet) -> Unit)? = null,
    onMarkAsNsfw: ((Tweet) -> Unit)? = null,
) {
    val context = LocalContext.current
    val host = LocalTweetCardHost.current
    val scope = rememberCoroutineScope()

    val isCompact = density == FeedDensity.COMPACT
    var showShareSheet by remember { mutableStateOf(false) }
    var revealSensitive by remember(tweet.id) { mutableStateOf(false) }
    var isTextExpanded by remember(tweet.id) { mutableStateOf(false) }
    var isTranslating by remember(tweet.id) { mutableStateOf(false) }
    var translationResult by remember(tweet.id) { mutableStateOf<TranslationResult?>(null) }

    val cardHorizontalPadding = if (isCompact) 10.dp else 12.dp
    val cardVerticalPadding = if (isCompact) 3.dp else 6.dp
    val contentHorizontalPadding = if (isCompact) 12.dp else 16.dp
    val cardCorner = if (isCompact) 16.dp else 22.dp

    val displayHandle = tweet.author.handle.ifBlank { "x_user" }
    val displayName = tweet.author.displayName.ifBlank { "@$displayHandle" }
    val isLongTweet = remember(tweet.id, tweet.text) { tweet.text.length > COLLAPSE_CHAR_THRESHOLD }
    val canTranslate = remember(tweet.id, tweet.lang, tweet.text) { shouldOfferTranslation(tweet) }
    val formattedTimestamp = remember(tweet.id, tweet.createdAtEpochMs, context) {
        val t = FormatUtils.formatDeviceTime(context, tweet.createdAtEpochMs)
        if (t.isNotBlank()) "· $t" else ""
    }
    val shouldHideMedia = blurSensitiveMedia && tweet.isSensitive && !revealSensitive

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = cardHorizontalPadding, vertical = cardVerticalPadding)
            .clip(RoundedCornerShape(cardCorner))
            .clickable { onOpenThread(tweet) }
            .testTag("tweet_card_${tweet.id}"),
        shape = RoundedCornerShape(cardCorner),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = contentHorizontalPadding,
                        end = contentHorizontalPadding,
                        top = if (isCompact) 12.dp else 15.dp,
                    ),
            ) {
                TweetCardHeader(
                    tweet = tweet,
                    displayName = displayName,
                    displayHandle = displayHandle,
                    formattedTimestamp = formattedTimestamp,
                    isCompact = isCompact,
                    showRankBadge = showRankBadge,
                    onOpenProfile = onOpenProfile,
                    onQuote = onQuote,
                    onOpenShareSheet = { showShareSheet = true },
                    onDelete = onDelete,
                    onNotInterested = onNotInterested,
                    onShowLessFromAuthor = onShowLessFromAuthor,
                    onMarkAsNsfw = onMarkAsNsfw,
                )

                val entityAccent = MaterialTheme.colorScheme.primary
                if (!tweet.replyToHandle.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    val cleanHandle = remember(tweet.replyToHandle) { tweet.replyToHandle.removePrefix("@") }
                    IlayLinkMovementText(
                        text = "Replying to @$cleanHandle",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        accentColor = entityAccent,
                        onMentionClick = onOpenProfile,
                        onHashtagClick = host.openHashtag,
                        onUrlClick = host.openUrl,
                        modifier = Modifier.testTag("tweet_reply_to_${tweet.id}"),
                    )
                }

                Spacer(Modifier.height(if (isCompact) 6.dp else 10.dp))
                TweetCardBodySection(
                    tweet = tweet,
                    isCompact = isCompact,
                    isLongTweet = isLongTweet,
                    isTextExpanded = isTextExpanded,
                    hideCompactThumb = shouldHideMedia,
                    accentColor = entityAccent,
                    onToggleExpand = { isTextExpanded = !isTextExpanded },
                    onRevealSensitive = { revealSensitive = true },
                    onOpenProfile = onOpenProfile,
                    onOpenHashtag = host.openHashtag,
                    onOpenUrl = host.openUrl,
                    onOpenMedia = onOpenMedia,
                )

                if (canTranslate) {
                    TweetTranslationBlock(
                        isTranslating = isTranslating,
                        result = translationResult,
                        accentColor = entityAccent,
                        onRequestTranslate = {
                            if (!isTranslating) {
                                scope.launch {
                                    isTranslating = true
                                    host.translateTweet(tweet)
                                        .onSuccess { res -> translationResult = res }
                                        .onFailure { err -> host.showMessage(err.message ?: "Translation unavailable") }
                                    isTranslating = false
                                }
                            }
                        },
                        onDismissTranslation = { translationResult = null },
                        testTag = "translate_btn_${tweet.id}",
                    )
                }
            }

            if (!isCompact && tweet.media.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = contentHorizontalPadding),
                ) {
                    TweetMediaGrid(
                        media = tweet.media,
                        blurred = shouldHideMedia,
                        onMediaClick = { index ->
                            if (shouldHideMedia) revealSensitive = true else onOpenMedia(tweet.media, index)
                        },
                    )
                    if (shouldHideMedia) {
                        SensitiveMediaCover(onReveal = { revealSensitive = true })
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = contentHorizontalPadding,
                        end = contentHorizontalPadding,
                        bottom = if (isCompact) 8.dp else 10.dp,
                    ),
            ) {
                tweet.poll?.let { poll ->
                    Spacer(Modifier.height(10.dp))
                    PollCard(
                        tweet = tweet,
                        poll = poll,
                        onVoteSubmitted = { updated ->
                            onVotePoll(updated, updated.poll?.votedChoiceIndex ?: -1)
                        },
                    )
                }

                val hasArticle = remember(tweet.id, tweet.article, tweet.linkPreview) { tweet.hasReadableArticle() }
                if (hasArticle) {
                    val resolvedArticle = remember(tweet.id, tweet.article, tweet.linkPreview) {
                        tweet.resolveArticleOrFallback()
                    }
                    Spacer(Modifier.height(10.dp))
                    EmbeddedArticlePreviewCard(
                        article = resolvedArticle,
                        compact = isCompact,
                        onClick = { host.openArticle(tweet, resolvedArticle) },
                    )
                }

                tweet.linkPreview?.takeUnless {
                    hasArticle && it.url.contains("/article/", ignoreCase = true)
                }?.let { linkPreview ->
                    Spacer(Modifier.height(10.dp))
                    LinkPreviewCard(
                        preview = linkPreview,
                        compact = isCompact,
                        showImage = tweet.media.isEmpty(),
                    )
                }

                tweet.quotedTweet?.let { qt ->
                    Spacer(Modifier.height(10.dp))
                    EmbeddedQuotePostCard(
                        quoted = qt,
                        compact = isCompact,
                        blurSensitiveMedia = blurSensitiveMedia,
                        onOpenParent = onOpenThread,
                        onOpenProfile = onOpenProfile,
                        onOpenMedia = onOpenMedia,
                    )
                }

                Spacer(Modifier.height(if (isCompact) 4.dp else 8.dp))
                TweetCardActionBar(
                    tweet = tweet,
                    onReply = onReply,
                    onRepost = onRepost,
                    onQuote = onQuote,
                    onLike = onLike,
                    onBookmark = onBookmark,
                    onOpenShareSheet = { showShareSheet = true },
                )
            }
        }
    }

    if (showShareSheet) {
        TweetShareActionSheet(
            tweet = tweet,
            onCaptureScreenshot = {
                showShareSheet = false
                host.capturePostScreenshot(tweet, null, ScreenshotCaptureAction.OPEN_MARKUP_EDITOR)
            },
            onShareScreenshotImage = {
                showShareSheet = false
                host.capturePostScreenshot(tweet, null, ScreenshotCaptureAction.SHARE_IMAGE)
            },
            onDownloadMedia = {
                showShareSheet = false
                scope.launch {
                    host.showMessage("Downloading media…")
                    host.downloadMedia(tweet)
                        .onSuccess { count ->
                            host.showMessage(
                                if (count == 1) "Media saved to Gallery" else "$count media items saved to Gallery"
                            )
                        }
                        .onFailure { err ->
                            host.showMessage(err.message ?: "Failed to download media")
                        }
                }
            },
            onShareLink = {
                showShareSheet = false
                shareTweetLink(context, tweet)
            },
            onDismiss = { showShareSheet = false },
        )
    }
}

@Composable
private fun TweetCardBodySection(
    tweet: Tweet,
    isCompact: Boolean,
    isLongTweet: Boolean,
    isTextExpanded: Boolean,
    hideCompactThumb: Boolean,
    accentColor: Color,
    onToggleExpand: () -> Unit,
    onRevealSensitive: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenHashtag: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
) {
    val displayBodyText = remember(tweet.text, isLongTweet, isTextExpanded) {
        if (isLongTweet && !isTextExpanded) {
            tweet.text.take(COLLAPSE_CHAR_THRESHOLD).trimEnd() + "…"
        } else {
            tweet.text
        }
    }

    if (isCompact && tweet.media.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (tweet.text.isNotBlank()) {
                    IlayLinkMovementText(
                        text = displayBodyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        accentColor = accentColor,
                        maxLines = if (isTextExpanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        onMentionClick = onOpenProfile,
                        onHashtagClick = onOpenHashtag,
                        onUrlClick = onOpenUrl,
                        modifier = Modifier.testTag("tweet_body_${tweet.id}"),
                    )
                }
                if (isLongTweet) {
                    SeeMoreToggleRow(
                        expanded = isTextExpanded,
                        onToggle = onToggleExpand,
                        testTag = "see_more_btn_${tweet.id}",
                    )
                }
            }
            CompactMediaThumbnail(
                media = tweet.media,
                hidden = hideCompactThumb,
                onRevealSensitive = onRevealSensitive,
                onOpenMedia = onOpenMedia,
            )
        }
    } else if (tweet.text.isNotBlank()) {
        IlayLinkMovementText(
            text = displayBodyText,
            style = if (isCompact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            accentColor = accentColor,
            onMentionClick = onOpenProfile,
            onHashtagClick = onOpenHashtag,
            onUrlClick = onOpenUrl,
            modifier = Modifier.testTag("tweet_body_${tweet.id}"),
        )
        if (isLongTweet) {
            SeeMoreToggleRow(
                expanded = isTextExpanded,
                onToggle = onToggleExpand,
                testTag = "see_more_btn_${tweet.id}",
            )
        }
    }
}

@Composable
private fun SeeMoreToggleRow(
    expanded: Boolean,
    onToggle: () -> Unit,
    testTag: String,
) {
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp, horizontal = 2.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (expanded) "Show less" else "See more",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.width(2.dp))
        Icon(
            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = if (expanded) "Collapse post" else "Expand full post",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
    }
}
