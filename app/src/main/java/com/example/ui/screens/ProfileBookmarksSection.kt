package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AppPreferences
import com.example.data.local.BookmarkEntity
import com.example.domain.model.MediaAttachment
import com.example.domain.model.ProfileTab
import com.example.domain.model.Tweet
import com.example.ui.components.FormatUtils
import com.example.ui.components.IlayLoadingIndicator
import com.example.ui.components.LowPolyBannerArt
import com.example.ui.components.LowPolyEmptyStateArt
import com.example.ui.components.LowPolyScene
import com.example.ui.components.SwipeableTweetCard
import com.example.ui.theme.BookmarkAmber
import com.example.ui.viewmodel.ProfileUiState

@Composable
internal fun GuestProfileView(
    preferences: AppPreferences,
    savedBookmarks: List<Pair<BookmarkEntity, Tweet>>,
    bookmarkFolders: List<Pair<String, Int>>,
    totalBookmarksCount: Int,
    selectedBookmarkFolder: String?,
    bookmarkFilter: String,
    onBack: (() -> Unit)?,
    onOpenSignIn: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectBookmarkFolder: (String?) -> Unit,
    onBookmarkFilterChange: (String) -> Unit,
    onOrganizeBookmark: (BookmarkEntity) -> Unit,
    onOpenThread: (Tweet) -> Unit,
    onOpenProfile: (String) -> Unit,
    onLike: (Tweet) -> Unit,
    onRepost: (Tweet) -> Unit,
    onQuote: (Tweet) -> Unit,
    onReply: (Tweet) -> Unit,
    onBookmark: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(bottom = 36.dp),
        ) {
            if (onBack != null) {
                item(key = "guest_profile_back_row") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("profile_guest_back_button"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                            )
                        }
                        Text("Profile", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
            item(key = "guest_profile_card") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LowPolyBannerArt(
                            contentDescriptionText = "Ilay for X low-poly geometric profile backdrop",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(110.dp)
                                .clip(RoundedCornerShape(18.dp)),
                        )
                        Spacer(Modifier.height(14.dp))
                        Text("Your X Profile & Offline Archive", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Sign in to manage multiple X accounts and sync your timeline, or browse your saved offline bookmarks below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onOpenSignIn,
                                shape = CircleShape,
                                modifier = Modifier.testTag("profile_signin_button"),
                            ) {
                                Text("Sign in to X")
                            }
                            FilledTonalButton(
                                onClick = onOpenSettings,
                                shape = CircleShape,
                                modifier = Modifier.testTag("profile_settings_button"),
                            ) {
                                Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Settings")
                            }
                        }
                    }
                }
            }

            item(key = "guest_bookmarks_header") {
                OfflineBookmarksHeader(
                    count = totalBookmarksCount,
                    filterQuery = bookmarkFilter,
                    onFilterChange = onBookmarkFilterChange,
                    folders = bookmarkFolders,
                    selectedFolder = selectedBookmarkFolder,
                    onSelectFolder = onSelectBookmarkFolder,
                )
            }

            if (savedBookmarks.isEmpty()) {
                item(key = "guest_bookmarks_empty") {
                    OfflineBookmarksEmptyCard(isFiltered = bookmarkFilter.isNotBlank() || !selectedBookmarkFolder.isNullOrBlank())
                }
            } else {
                items(savedBookmarks, key = { "guest_bm_${it.first.tweetId}" }) { (entity, tweet) ->
                    OfflineBookmarkItem(
                        entity = entity,
                        tweet = tweet,
                        preferences = preferences,
                        onOrganizeFolder = { onOrganizeBookmark(entity) },
                        onOpenThread = onOpenThread,
                        onOpenProfile = onOpenProfile,
                        onLike = onLike,
                        onRepost = onRepost,
                        onQuote = onQuote,
                        onReply = onReply,
                        onBookmark = onBookmark,
                        onOpenMedia = onOpenMedia,
                    )
                }
            }
        }
    }
}

@Composable
internal fun OfflineBookmarksHeader(
    count: Int,
    filterQuery: String,
    onFilterChange: (String) -> Unit,
    folders: List<Pair<String, Int>> = emptyList(),
    selectedFolder: String? = null,
    onSelectFolder: (String?) -> Unit = {},
    isSyncing: Boolean = false,
    onSync: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.CloudOff,
                    contentDescription = null,
                    tint = BookmarkAmber,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Bookmarks ($count) · Newest first",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (onSync != null) {
                FilledTonalButton(
                    onClick = onSync,
                    enabled = !isSyncing,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    if (isSyncing) {
                        IlayLoadingIndicator(size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Sync X", style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Text(
                    text = "Saved locally",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (count > 0 || filterQuery.isNotBlank()) {
            OutlinedTextField(
                value = filterQuery,
                onValueChange = onFilterChange,
                placeholder = { Text("Filter saved posts offline…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (filterQuery.isNotEmpty()) {
                        IconButton(onClick = { onFilterChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear filter")
                        }
                    }
                },
                singleLine = true,
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .testTag("profile_bookmarks_filter_input"),
            )
        }
        if (count > 0) {
            BookmarkFolderTabsRow(
                folders = folders,
                totalCount = count,
                selectedFolder = selectedFolder,
                onSelectFolder = onSelectFolder,
            )
        }
    }
}

@Composable
internal fun OfflineBookmarksEmptyCard(isFiltered: Boolean) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LowPolyEmptyStateArt(
                scene = LowPolyScene.ARCHIVE,
                contentDescriptionText = "Offline bookmarks low-poly geometric archive artwork",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(118.dp)
                    .clip(RoundedCornerShape(16.dp)),
            )
            Text(
                text = if (isFiltered) "No Matching Bookmarks" else "No Offline Bookmarks Yet",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (isFiltered) {
                    "Try a different keyword to search your saved tweets."
                } else {
                    "Tap the bookmark icon on any post to save it locally in Room for instant offline reading right here in your profile."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun OfflineBookmarkItem(
    entity: BookmarkEntity,
    tweet: Tweet,
    preferences: AppPreferences,
    onOrganizeFolder: () -> Unit,
    onOpenThread: (Tweet) -> Unit,
    onOpenProfile: (String) -> Unit,
    onLike: (Tweet) -> Unit,
    onRepost: (Tweet) -> Unit,
    onQuote: (Tweet) -> Unit,
    onReply: (Tweet) -> Unit,
    onBookmark: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
) {
    val context = LocalContext.current
    val savedTime = remember(entity.savedAtEpochMs, context) {
        FormatUtils.formatDeviceTime(context, entity.savedAtEpochMs)
    }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = entity.folderTag.ifBlank { "Saved" },
                style = MaterialTheme.typography.labelSmall,
                color = BookmarkAmber,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onOrganizeFolder)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Text(
                text = if (savedTime.isNotBlank()) "Saved $savedTime" else "Available offline",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SwipeableTweetCard(
            tweet = tweet,
            density = preferences.feedDensity,
            swipeRightAction = preferences.swipeRightAction,
            swipeLeftAction = preferences.swipeLeftAction,
            showRankBadge = false,
            blurSensitiveMedia = preferences.blurSensitiveMedia,
            onOpenThread = onOpenThread,
            onOpenProfile = onOpenProfile,
            onLike = onLike,
            onRepost = onRepost,
            onQuote = onQuote,
            onReply = onReply,
            onBookmark = onBookmark,
            onOpenMedia = onOpenMedia,
        )
    }
}

@Composable
internal fun ProfileBlockedNoticeCard(
    handle: String,
    onUnblock: () -> Unit,
    onRevealPosts: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .testTag("profile_blocked_card"),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.Block,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Text(
                text = "@$handle is blocked",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Their posts, reposts, quoted posts, and replies are hidden from your For You and Following feeds.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Button(
                    onClick = onUnblock,
                    shape = CircleShape,
                    modifier = Modifier.testTag("profile_unblock_button"),
                ) {
                    Text("Unblock")
                }
                OutlinedButton(
                    onClick = onRevealPosts,
                    shape = CircleShape,
                    modifier = Modifier.testTag("profile_view_blocked_posts_button"),
                ) {
                    Text("View posts")
                }
            }
        }
    }
}

@Composable
internal fun ProfileArticlesEmptyCard(handle: String) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LowPolyEmptyStateArt(
                scene = LowPolyScene.ARCHIVE,
                contentDescriptionText = "No articles published low-poly artwork",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .clip(RoundedCornerShape(16.dp)),
            )
            Text(
                text = "No Articles Yet",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Long-form X Articles published by @$handle will appear here for native in-app reading.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun ProfileTabEmptyCard(
    handle: String,
    uiState: ProfileUiState,
    onVerifyMirror: () -> Unit,
    onRetry: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .testTag("profile_tab_empty_card"),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val emptyTitle = when (uiState.selectedTab) {
                ProfileTab.POSTS -> "No posts yet"
                ProfileTab.REPLIES -> "No replies yet"
                ProfileTab.MEDIA -> "No media yet"
                ProfileTab.LIKES -> "No likes yet"
                ProfileTab.ARTICLES -> "No articles yet"
                ProfileTab.BOOKMARKS -> "No bookmarks yet"
            }
            Text(
                text = emptyTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = uiState.errorMessage ?: "Pull down to refresh @$handle's ${uiState.selectedTab.label.lowercase()}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (uiState.challengeRequest != null || uiState.errorMessage != null) {
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (uiState.challengeRequest != null) {
                        Button(
                            onClick = onVerifyMirror,
                            shape = CircleShape,
                            modifier = Modifier.testTag("nitter_verify_mirror_button"),
                        ) {
                            Text(stringResource(R.string.nitter_verify_mirror_cta))
                        }
                    }
                    FilledTonalButton(
                        onClick = onRetry,
                        shape = CircleShape,
                        modifier = Modifier.testTag("profile_tab_retry_button"),
                    ) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            }
        }
    }
}
