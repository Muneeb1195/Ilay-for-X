package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AccountEntity
import com.example.data.local.AppPreferences
import com.example.data.local.BookmarkEntity
import com.example.data.remote.AdaptiveImageQualitySelector
import com.example.data.remote.ImageUsage
import com.example.data.remote.NetworkTier
import com.example.domain.model.ImageQualityMode
import com.example.domain.model.MediaAttachment
import com.example.domain.model.MediaType
import com.example.domain.model.ProfileTab
import com.example.domain.model.SearchTab
import com.example.domain.model.Tweet
import com.example.domain.model.XUser
import com.example.ui.components.IlayContainedLoadingIndicator
import com.example.ui.components.IlayLoadingIndicator
import com.example.ui.components.IlayPullToRefreshIndicator
import com.example.ui.components.LocalTweetCardHost
import com.example.ui.components.NitterChallengeInlineCard
import com.example.ui.components.ProfileArticleCard
import com.example.ui.components.SwipeableTweetCard
import com.example.ui.components.UserAvatar
import com.example.ui.components.ilayVerticalScrollIndicator
import com.example.ui.theme.VerifiedBlue
import com.example.ui.viewmodel.ProfileUiState
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    uiState: ProfileUiState,
    activeAccount: AccountEntity?,
    preferences: AppPreferences,
    isSelfTab: Boolean,
    onBack: (() -> Unit)?,
    onSelectTab: (ProfileTab) -> Unit,
    onRefresh: () -> Unit = {},
    onToggleFollow: () -> Unit,
    onTogglePinBoost: () -> Unit,
    onToggleMute: () -> Unit,
    onSetBlock: (Boolean) -> Unit,
    onOpenAccountSwitcher: () -> Unit,
    onOpenSignIn: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenThread: (Tweet) -> Unit,
    onOpenProfile: (String) -> Unit,
    onLike: (Tweet) -> Unit,
    onRepost: (Tweet) -> Unit,
    onQuote: (Tweet) -> Unit,
    onReply: (Tweet) -> Unit,
    onBookmark: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
    onRetry: () -> Unit = {},
    savedBookmarks: List<Pair<BookmarkEntity, Tweet>> = emptyList(),
    bookmarkFolders: List<Pair<String, Int>> = emptyList(),
    totalBookmarksCount: Int = savedBookmarks.size,
    selectedBookmarkFolder: String? = null,
    onSelectBookmarkFolder: (String?) -> Unit = {},
    onMoveBookmarkToFolder: (tweetId: String, folderTag: String) -> Unit = { _, _ -> },
    bookmarkFilter: String = "",
    onBookmarkFilterChange: (String) -> Unit = {},
    isSyncingBookmarks: Boolean = false,
    isLoadingMoreBookmarks: Boolean = false,
    hasMoreBookmarks: Boolean = false,
    onSyncBookmarks: () -> Unit = {},
    onLoadMoreBookmarks: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onCloseSearch: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit = {},
    onSelectSearchTab: (SearchTab) -> Unit = {},
    onSubmitSearch: () -> Unit = {},
    onLoadMoreSearch: () -> Unit = {},
    onVerifyMirror: () -> Unit = {},
) {
    var showOverflow by remember { mutableStateOf(false) }
    var showBlockConfirmDialog by remember { mutableStateOf(false) }
    var revealBlockedPosts by remember(uiState.user?.handle, uiState.isBlocked) { mutableStateOf(false) }
    var organizingBookmark by remember { mutableStateOf<BookmarkEntity?>(null) }
    val host = LocalTweetCardHost.current
    val haptic = LocalHapticFeedback.current
    val pullRefreshState = rememberPullToRefreshState()

    BackHandler(enabled = uiState.isSearchOpen) {
        onCloseSearch()
    }

    if (isSelfTab && activeAccount == null) {
        GuestProfileView(
            preferences = preferences,
            savedBookmarks = savedBookmarks,
            bookmarkFolders = bookmarkFolders,
            totalBookmarksCount = totalBookmarksCount,
            selectedBookmarkFolder = selectedBookmarkFolder,
            bookmarkFilter = bookmarkFilter,
            onBack = onBack,
            onOpenSignIn = onOpenSignIn,
            onOpenSettings = onOpenSettings,
            onSelectBookmarkFolder = onSelectBookmarkFolder,
            onBookmarkFilterChange = onBookmarkFilterChange,
            onOrganizeBookmark = { organizingBookmark = it },
            onOpenThread = onOpenThread,
            onOpenProfile = onOpenProfile,
            onLike = onLike,
            onRepost = onRepost,
            onQuote = onQuote,
            onReply = onReply,
            onBookmark = onBookmark,
            onOpenMedia = onOpenMedia,
        )
        organizingBookmark?.let { entity ->
            BookmarkFolderPickerDialog(
                currentFolder = entity.folderTag.ifBlank { "Saved" },
                existingFolders = bookmarkFolders.map { it.first },
                onSelectFolder = { newFolder ->
                    onMoveBookmarkToFolder(entity.tweetId, newFolder)
                    organizingBookmark = null
                },
                onDismiss = { organizingBookmark = null },
            )
        }
        return
    }

    if (uiState.isSearchOpen && uiState.user != null) {
        ProfileSearchView(
            userHandle = uiState.user.handle,
            userDisplayName = uiState.user.displayName,
            uiState = uiState,
            preferences = preferences,
            onClose = onCloseSearch,
            onQueryChange = onSearchQueryChange,
            onSelectTab = onSelectSearchTab,
            onSubmit = onSubmitSearch,
            onLoadMore = onLoadMoreSearch,
            onOpenThread = onOpenThread,
            onOpenProfile = onOpenProfile,
            onLike = onLike,
            onRepost = onRepost,
            onQuote = onQuote,
            onReply = onReply,
            onBookmark = onBookmark,
            onOpenMedia = onOpenMedia,
        )
        return
    }

    PullToRefreshBox(
        isRefreshing = uiState.isUserRefreshing,
        onRefresh = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onRefresh()
        },
        state = pullRefreshState,
        indicator = {
            IlayPullToRefreshIndicator(
                state = pullRefreshState,
                isRefreshing = uiState.isUserRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
            )
        },
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .testTag("profile_pull_to_refresh"),
    ) {
        if (uiState.isLoading && uiState.user == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                IlayContainedLoadingIndicator()
            }
        } else if (uiState.user == null) {
            ProfileUnavailableView(
                uiState = uiState,
                isSelfTab = isSelfTab,
                onBack = onBack,
                onOpenAccountSwitcher = onOpenAccountSwitcher,
                onOpenSettings = onOpenSettings,
                onVerifyMirror = onVerifyMirror,
                onRetry = onRetry,
            )
        } else {
            val user = uiState.user
            val isOwnProfile = activeAccount != null && activeAccount.handle.equals(user.handle, ignoreCase = true)
            val visibleTabs = remember(isSelfTab, isOwnProfile) {
                if (isSelfTab || isOwnProfile) {
                    ProfileTab.entries
                } else {
                    ProfileTab.entries.filterNot { it == ProfileTab.BOOKMARKS || it == ProfileTab.LIKES }
                }
            }
            val listState = rememberLazyListState()
            val showStickyHeader by remember(listState) {
                derivedStateOf {
                    listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 140
                }
            }
            val previewAvatarCd = stringResource(R.string.profile_avatar_preview_cd)
            val previewBannerCd = stringResource(R.string.profile_banner_preview_cd)
            val openAvatarPreview: () -> Unit = {
                if (user.avatarUrl.isNotBlank()) {
                    onOpenMedia(
                        listOf(
                            MediaAttachment(
                                id = "avatar_${user.id}",
                                type = MediaType.PHOTO,
                                url = fullResProfileImageUrl(user.avatarUrl),
                                thumbnailUrl = user.avatarUrl,
                                altText = "${user.displayName.ifBlank { "@${user.handle}" }} profile picture",
                            )
                        ),
                        0,
                    )
                }
            }
            val openBannerPreview: () -> Unit = {
                if (user.bannerUrl.isNotBlank()) {
                    val resolvedBannerUrl = AdaptiveImageQualitySelector.selectVariant(
                        rawUrl = user.bannerUrl,
                        usage = ImageUsage.PROFILE_BANNER,
                        mode = ImageQualityMode.HIGH,
                        networkTier = NetworkTier.UNMETERED_FAST,
                    ).url
                    onOpenMedia(
                        listOf(
                            MediaAttachment(
                                id = "banner_${user.id}",
                                type = MediaType.PHOTO,
                                url = resolvedBannerUrl,
                                thumbnailUrl = resolvedBannerUrl,
                                altText = "${user.displayName.ifBlank { "@${user.handle}" }} banner",
                            )
                        ),
                        0,
                    )
                }
            }

            LaunchedEffect(
                listState,
                uiState.selectedTab,
                savedBookmarks.size,
                hasMoreBookmarks,
                isLoadingMoreBookmarks,
                bookmarkFilter,
            ) {
                if (uiState.selectedTab != ProfileTab.BOOKMARKS ||
                    !hasMoreBookmarks ||
                    isLoadingMoreBookmarks ||
                    bookmarkFilter.isNotBlank() ||
                    savedBookmarks.isEmpty()
                ) {
                    return@LaunchedEffect
                }
                snapshotFlow {
                    val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                    val total = listState.layoutInfo.totalItemsCount
                    total > 0 && last >= total - 4
                }
                    .distinctUntilChanged()
                    .collect { nearEnd ->
                        if (nearEnd) onLoadMoreBookmarks()
                    }
            }

            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 640.dp)
                        .ilayVerticalScrollIndicator(state = listState),
                    contentPadding = PaddingValues(bottom = 36.dp),
                ) {
                    item(key = "profile_header") {
                        ProfileHeaderSection(
                            user = user,
                            uiState = uiState,
                            isSelfTab = isSelfTab,
                            isOwnProfile = isOwnProfile,
                            visibleTabs = visibleTabs,
                            totalBookmarksCount = totalBookmarksCount,
                            previewAvatarCd = previewAvatarCd,
                            previewBannerCd = previewBannerCd,
                            showOverflow = showOverflow,
                            onShowOverflowChange = { showOverflow = it },
                            onRequestBlockConfirm = { showBlockConfirmDialog = true },
                            onBack = onBack,
                            onOpenAvatarPreview = openAvatarPreview,
                            onOpenBannerPreview = openBannerPreview,
                            onOpenSearch = onOpenSearch,
                            onOpenAccountSwitcher = onOpenAccountSwitcher,
                            onOpenSettings = onOpenSettings,
                            onOpenProfile = onOpenProfile,
                            onSelectTab = onSelectTab,
                            onToggleFollow = onToggleFollow,
                            onTogglePinBoost = onTogglePinBoost,
                            onToggleMute = onToggleMute,
                            onSetBlock = onSetBlock,
                        )
                    }

                    if (!isOwnProfile && uiState.isBlocked && !revealBlockedPosts) {
                        item(key = "profile_blocked_notice") {
                            ProfileBlockedNoticeCard(
                                handle = user.handle,
                                onUnblock = { onSetBlock(false) },
                                onRevealPosts = { revealBlockedPosts = true },
                            )
                        }
                    } else when (uiState.selectedTab) {
                        ProfileTab.BOOKMARKS -> {
                            item(key = "profile_offline_bookmarks_header") {
                                OfflineBookmarksHeader(
                                    count = totalBookmarksCount,
                                    filterQuery = bookmarkFilter,
                                    onFilterChange = onBookmarkFilterChange,
                                    folders = bookmarkFolders,
                                    selectedFolder = selectedBookmarkFolder,
                                    onSelectFolder = onSelectBookmarkFolder,
                                    isSyncing = isSyncingBookmarks,
                                    onSync = if (activeAccount != null) onSyncBookmarks else null,
                                )
                            }
                            if (savedBookmarks.isEmpty()) {
                                item(key = "profile_offline_bookmarks_empty") {
                                    OfflineBookmarksEmptyCard(
                                        isFiltered = bookmarkFilter.isNotBlank() || !selectedBookmarkFolder.isNullOrBlank()
                                    )
                                }
                            } else {
                                items(savedBookmarks, key = { "profile_bm_${it.first.tweetId}" }) { (entity, tweet) ->
                                    OfflineBookmarkItem(
                                        entity = entity,
                                        tweet = tweet,
                                        preferences = preferences,
                                        onOrganizeFolder = { organizingBookmark = entity },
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
                                val allowsPaging = selectedBookmarkFolder == null ||
                                    selectedBookmarkFolder.equals("Synced from X", ignoreCase = true)
                                if (activeAccount != null && bookmarkFilter.isBlank() && allowsPaging && (isLoadingMoreBookmarks || hasMoreBookmarks)) {
                                    item(key = "profile_bookmarks_load_more") {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (isLoadingMoreBookmarks) {
                                                IlayLoadingIndicator(size = 24.dp)
                                            } else {
                                                FilledTonalButton(onClick = onLoadMoreBookmarks, shape = CircleShape) {
                                                    Text("Load older bookmarks")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        ProfileTab.ARTICLES -> {
                            if (uiState.isTabLoading && uiState.articles.isEmpty()) {
                                item(key = "articles_loading") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        IlayLoadingIndicator(size = 34.dp)
                                    }
                                }
                            } else if (uiState.articles.isEmpty()) {
                                item(key = "articles_empty") {
                                    ProfileArticlesEmptyCard(handle = user.handle)
                                }
                            } else {
                                items(uiState.articles, key = { "art_${it.id}" }) { articleTweet ->
                                    ProfileArticleCard(
                                        tweet = articleTweet,
                                        onOpenArticle = { t, a -> host.openArticle(t, a) },
                                        onOpenThread = onOpenThread,
                                        onOpenProfile = onOpenProfile,
                                        onLike = onLike,
                                        onRepost = onRepost,
                                        onBookmark = onBookmark,
                                    )
                                }
                            }
                        }

                        else -> {
                            if (uiState.isTabLoading && uiState.tweets.isEmpty()) {
                                item(key = "profile_tab_loading") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        IlayLoadingIndicator(size = 34.dp)
                                    }
                                }
                            } else if (uiState.tweets.isEmpty()) {
                                item(key = "profile_tab_empty_${uiState.selectedTab.name}") {
                                    ProfileTabEmptyCard(
                                        handle = user.handle,
                                        uiState = uiState,
                                        onVerifyMirror = onVerifyMirror,
                                        onRetry = onRetry,
                                    )
                                }
                            } else {
                                items(uiState.tweets, key = { it.id }) { tweet ->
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
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showStickyHeader,
                    enter = fadeIn() + slideInVertically { -it / 2 },
                    exit = fadeOut() + slideOutVertically { -it / 2 },
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    ProfileStickyHeader(
                        user = user,
                        isSelfTab = isSelfTab,
                        isOwnProfile = isOwnProfile,
                        previewAvatarCd = previewAvatarCd,
                        onBack = onBack,
                        onOpenAvatarPreview = openAvatarPreview,
                        onOpenSearch = onOpenSearch,
                        onOpenAccountSwitcher = onOpenAccountSwitcher,
                        onOpenSettings = onOpenSettings,
                        onOpenOverflow = { showOverflow = true },
                    )
                }
            }
        }
    }

    organizingBookmark?.let { entity ->
        BookmarkFolderPickerDialog(
            currentFolder = entity.folderTag.ifBlank { "Saved" },
            existingFolders = bookmarkFolders.map { it.first },
            onSelectFolder = { newFolder ->
                onMoveBookmarkToFolder(entity.tweetId, newFolder)
                organizingBookmark = null
            },
            onDismiss = { organizingBookmark = null },
        )
    }

    if (showBlockConfirmDialog) {
        val targetHandle = uiState.user?.handle.orEmpty()
        if (targetHandle.isNotBlank()) {
            ProfileBlockConfirmDialog(
                targetHandle = targetHandle,
                onConfirm = {
                    showBlockConfirmDialog = false
                    onSetBlock(true)
                },
                onDismiss = { showBlockConfirmDialog = false },
            )
        }
    }
}

@Composable
private fun ProfileUnavailableView(
    uiState: ProfileUiState,
    isSelfTab: Boolean,
    onBack: (() -> Unit)?,
    onOpenAccountSwitcher: () -> Unit,
    onOpenSettings: () -> Unit,
    onVerifyMirror: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val challenge = uiState.challengeRequest
        if (challenge != null) {
            NitterChallengeInlineCard(
                mirrorHost = challenge.host,
                reason = uiState.errorMessage,
                onVerifyMirror = onVerifyMirror,
                onRetry = onRetry,
            )
            Spacer(Modifier.height(14.dp))
        } else {
            Text(
                text = uiState.errorMessage ?: "Profile unavailable",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (challenge == null) {
                Button(onClick = onRetry, shape = CircleShape) { Text("Retry") }
            }
            if (isSelfTab) {
                FilledTonalButton(onClick = onOpenAccountSwitcher, shape = CircleShape) { Text("Accounts") }
                FilledTonalButton(onClick = onOpenSettings, shape = CircleShape) { Text("Settings") }
            } else if (onBack != null) {
                FilledTonalButton(onClick = onBack, shape = CircleShape) { Text("Go back") }
            }
        }
    }
}

@Composable
private fun ProfileStickyHeader(
    user: XUser,
    isSelfTab: Boolean,
    isOwnProfile: Boolean,
    previewAvatarCd: String,
    onBack: (() -> Unit)?,
    onOpenAvatarPreview: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAccountSwitcher: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenOverflow: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f),
        tonalElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("profile_sticky_back_button"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                } else {
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(
                            enabled = user.avatarUrl.isNotBlank(),
                            onClickLabel = previewAvatarCd,
                            onClick = onOpenAvatarPreview,
                        )
                        .testTag("profile_sticky_avatar"),
                ) {
                    UserAvatar(user.avatarUrl, user.displayName, size = 34.dp)
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = user.displayName.ifBlank { "@${user.handle}" },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (user.isVerified) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Filled.Verified,
                                contentDescription = null,
                                tint = VerifiedBlue,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                    Text(
                        text = "@${user.handle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier.testTag("profile_sticky_search_button"),
                ) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = stringResource(R.string.cd_profile_search),
                    )
                }
                if (isSelfTab) {
                    IconButton(onClick = onOpenAccountSwitcher) {
                        Icon(Icons.Outlined.SwitchAccount, contentDescription = "Switch account")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                } else if (!isOwnProfile) {
                    IconButton(onClick = onOpenOverflow) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More user options")
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun ProfileBlockConfirmDialog(
    targetHandle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Outlined.Block,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text("Block @$targetHandle?") },
        text = {
            Text(
                "Posts, reposts, quotes, and replies from @$targetHandle will be immediately excluded from your For You and Following feeds, and synced with X when signed in."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.testTag("profile_confirm_block_btn"),
            ) {
                Text("Block")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        modifier = Modifier.testTag("profile_confirm_block_dialog"),
    )
}
