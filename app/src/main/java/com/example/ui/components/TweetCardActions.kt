package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.ThumbDownOffAlt
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.remote.TranslationResult
import com.example.domain.model.Tweet
import com.example.ui.theme.BookmarkAmber
import com.example.ui.theme.LikeRose
import com.example.ui.theme.RepostEmerald
import com.example.ui.theme.VerifiedBlue

@Composable
internal fun TweetCardHeader(
    tweet: Tweet,
    displayName: String,
    displayHandle: String,
    formattedTimestamp: String,
    isCompact: Boolean,
    showRankBadge: Boolean,
    onOpenProfile: (String) -> Unit,
    onQuote: (Tweet) -> Unit,
    onOpenShareSheet: () -> Unit,
    onDelete: ((Tweet) -> Unit)?,
    onNotInterested: ((Tweet) -> Unit)?,
    onShowLessFromAuthor: ((Tweet) -> Unit)?,
    onMarkAsNsfw: ((Tweet) -> Unit)?,
) {
    var showMoreMenu by remember { mutableStateOf(false) }

    if (tweet.repostedBy != null || (showRankBadge && tweet.localRankReason.isNotBlank())) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (tweet.repostedBy != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Repeat,
                        contentDescription = null,
                        tint = RepostEmerald,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Reposted by ${tweet.repostedBy}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Spacer(Modifier.width(1.dp))
            }

            if (showRankBadge && tweet.localRankReason.isNotBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.80f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(11.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = tweet.localRankReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserAvatar(
            url = tweet.author.avatarUrl,
            displayName = displayName,
            size = if (isCompact) 36.dp else 44.dp,
            modifier = Modifier
                .clickable { onOpenProfile(displayHandle) }
                .testTag("tweet_avatar_$displayHandle"),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable { onOpenProfile(displayHandle) },
                )
                if (tweet.author.isVerified) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        Icons.Filled.Verified,
                        contentDescription = "Verified account",
                        tint = VerifiedBlue,
                        modifier = Modifier.size(15.dp),
                    )
                }
                if (formattedTimestamp.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = formattedTimestamp,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Text(
                text = "@$displayHandle",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { onOpenProfile(displayHandle) },
            )
        }

        Box {
            IconButton(
                onClick = { showMoreMenu = true },
                modifier = Modifier
                    .size(36.dp)
                    .testTag("tweet_more_btn_${tweet.id}"),
            ) {
                Icon(
                    Icons.Outlined.MoreHoriz,
                    contentDescription = "Post options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            DropdownMenu(
                expanded = showMoreMenu,
                onDismissRequest = { showMoreMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Open @$displayHandle") },
                    leadingIcon = { Icon(Icons.Outlined.Person, contentDescription = null) },
                    onClick = {
                        showMoreMenu = false
                        onOpenProfile(displayHandle)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.quote_post_action)) },
                    leadingIcon = { Icon(Icons.Filled.FormatQuote, contentDescription = null) },
                    onClick = {
                        showMoreMenu = false
                        onQuote(tweet)
                    },
                    modifier = Modifier.testTag("more_quote_btn_${tweet.id}"),
                )
                DropdownMenuItem(
                    text = { Text("Share & Save options") },
                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    onClick = {
                        showMoreMenu = false
                        onOpenShareSheet()
                    },
                )
                if (onNotInterested != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.tweet_not_interested_action)) },
                        leadingIcon = { Icon(Icons.Outlined.VisibilityOff, contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            onNotInterested(tweet)
                        },
                        modifier = Modifier.testTag("more_not_interested_btn_${tweet.id}"),
                    )
                }
                if (onShowLessFromAuthor != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.tweet_show_less_author_action, displayHandle)) },
                        leadingIcon = { Icon(Icons.Outlined.ThumbDownOffAlt, contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            onShowLessFromAuthor(tweet)
                        },
                        modifier = Modifier.testTag("more_show_less_btn_${tweet.id}"),
                    )
                }
                if (onMarkAsNsfw != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.tweet_mark_nsfw_action, displayHandle)) },
                        leadingIcon = { Icon(Icons.Outlined.Shield, contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            onMarkAsNsfw(tweet)
                        },
                        modifier = Modifier.testTag("more_mark_nsfw_btn_${tweet.id}"),
                    )
                }
                if (onDelete != null) {
                    DropdownMenuItem(
                        text = { Text("Delete post", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            showMoreMenu = false
                            onDelete(tweet)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TweetCardActionBar(
    tweet: Tweet,
    onReply: (Tweet) -> Unit,
    onRepost: (Tweet) -> Unit,
    onQuote: (Tweet) -> Unit,
    onLike: (Tweet) -> Unit,
    onBookmark: (Tweet) -> Unit,
    onOpenShareSheet: () -> Unit,
) {
    var showRepostMenu by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetricActionButton(
            icon = Icons.Outlined.ChatBubbleOutline,
            count = tweet.metrics.replies,
            active = false,
            activeColor = MaterialTheme.colorScheme.primary,
            contentDescription = "Reply",
            testTag = "reply_btn_${tweet.id}",
            onClick = { onReply(tweet) },
        )

        Box {
            MetricActionButton(
                icon = if (tweet.viewerState.isReposted) Icons.Filled.Repeat else Icons.Outlined.Repeat,
                count = tweet.metrics.reposts,
                active = tweet.viewerState.isReposted,
                activeColor = RepostEmerald,
                contentDescription = "Repost or Quote",
                testTag = "repost_btn_${tweet.id}",
                onClick = { showRepostMenu = true },
            )
            DropdownMenu(
                expanded = showRepostMenu,
                onDismissRequest = { showRepostMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text(if (tweet.viewerState.isReposted) "Undo Repost" else "Repost") },
                    leadingIcon = { Icon(Icons.Filled.Repeat, contentDescription = null, tint = RepostEmerald) },
                    onClick = {
                        showRepostMenu = false
                        onRepost(tweet)
                    },
                    modifier = Modifier.testTag("repost_menu_repost_btn_${tweet.id}"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.quote_post_action)) },
                    leadingIcon = { Icon(Icons.Filled.FormatQuote, contentDescription = null) },
                    onClick = {
                        showRepostMenu = false
                        onQuote(tweet)
                    },
                    modifier = Modifier.testTag("repost_menu_quote_btn_${tweet.id}"),
                )
            }
        }

        MetricActionButton(
            icon = if (tweet.viewerState.isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            count = tweet.metrics.likes,
            active = tweet.viewerState.isLiked,
            activeColor = LikeRose,
            contentDescription = "Like",
            testTag = "like_btn_${tweet.id}",
            onClick = { onLike(tweet) },
        )

        MetricActionButton(
            icon = if (tweet.viewerState.isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
            count = tweet.metrics.bookmarks,
            active = tweet.viewerState.isBookmarked,
            activeColor = BookmarkAmber,
            contentDescription = "Bookmark",
            testTag = "bookmark_btn_${tweet.id}",
            onClick = { onBookmark(tweet) },
        )

        IconButton(
            onClick = onOpenShareSheet,
            modifier = Modifier
                .size(44.dp)
                .testTag("share_btn_${tweet.id}"),
        ) {
            Icon(
                Icons.Outlined.Share,
                contentDescription = "Share or save post",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun MetricActionButton(
    icon: ImageVector,
    count: Long,
    active: Boolean,
    activeColor: Color,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (active) 1.15f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "actionScale",
    )
    val tint by animateColorAsState(
        targetValue = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "actionTint",
    )

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier
                .size(19.dp)
                .scale(scale),
        )
        val formatted = FormatUtils.compactCount(count)
        if (formatted.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(
                text = formatted,
                style = MaterialTheme.typography.labelMedium,
                color = tint,
            )
        }
    }
}

@Composable
internal fun TweetTranslationBlock(
    isTranslating: Boolean,
    result: TranslationResult?,
    accentColor: Color,
    onRequestTranslate: () -> Unit,
    onDismissTranslation: () -> Unit,
    testTag: String,
) {
    Spacer(Modifier.height(6.dp))
    when {
        isTranslating -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                IlayLoadingIndicator(size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Translating post…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        result != null -> {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Translate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Translated from ${result.sourceLanguage} · ${result.provider}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "Hide",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onDismissTranslation)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    val translationHost = LocalTweetCardHost.current
                    IlayLinkMovementText(
                        text = result.translatedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        accentColor = accentColor,
                        onMentionClick = translationHost.openProfile,
                        onHashtagClick = translationHost.openHashtag,
                        onUrlClick = translationHost.openUrl,
                    )
                }
            }
        }
        else -> {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onRequestTranslate)
                    .padding(vertical = 4.dp, horizontal = 2.dp)
                    .testTag(testTag),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Translate,
                    contentDescription = "Translate post",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Translate post",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TweetShareActionSheet(
    tweet: Tweet,
    onCaptureScreenshot: () -> Unit,
    onShareScreenshotImage: () -> Unit,
    onDownloadMedia: () -> Unit,
    onShareLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Share & Save Post",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "@${tweet.author.handle.ifBlank { "x_user" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))

            ShareOptionCard(
                icon = Icons.Outlined.PhotoCamera,
                title = "Save Post as Image",
                subtitle = stringResource(R.string.share_option_screenshot_subtitle),
                testTag = "share_option_screenshot",
                onClick = onCaptureScreenshot,
            )

            ShareOptionCard(
                icon = Icons.Outlined.Image,
                title = stringResource(R.string.share_option_share_image_title),
                subtitle = stringResource(R.string.share_option_share_image_subtitle),
                testTag = "share_option_share_image",
                onClick = onShareScreenshotImage,
            )

            if (tweet.media.isNotEmpty()) {
                val mediaLabel = if (tweet.media.size == 1) {
                    "Download Media"
                } else {
                    "Download All Media (${tweet.media.size})"
                }
                ShareOptionCard(
                    icon = Icons.Outlined.Download,
                    title = mediaLabel,
                    subtitle = "Save attached photos or video directly to your device",
                    testTag = "share_option_download_media",
                    onClick = onDownloadMedia,
                )
            }

            ShareOptionCard(
                icon = Icons.Outlined.Share,
                title = "Share Post Link",
                subtitle = "Send this post's link to another app",
                testTag = "share_option_link",
                onClick = onShareLink,
            )
        }
    }
}

@Composable
private fun ShareOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
