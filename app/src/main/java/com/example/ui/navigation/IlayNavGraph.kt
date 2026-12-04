package com.example.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.example.data.local.AccountEntity
import com.example.data.local.AppPreferences
import com.example.data.repository.XRepository
import com.example.domain.model.MediaAttachment
import com.example.domain.model.Tweet
import com.example.domain.model.XArticle
import com.example.domain.model.XUser
import com.example.ui.screens.ActivityScreen
import com.example.ui.screens.ArticleReaderScreen
import com.example.ui.screens.BookmarksScreen
import com.example.ui.screens.ComposerScreen
import com.example.ui.screens.ExploreScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InterestInspectorScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.SettingsCategory
import com.example.ui.screens.SettingsCategoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ThreadDetailScreen
import com.example.ui.viewmodel.ActivityViewModel
import com.example.ui.viewmodel.BookmarksViewModel
import com.example.ui.viewmodel.ComposerViewModel
import com.example.ui.viewmodel.ExploreViewModel
import com.example.ui.viewmodel.FeedViewModel
import com.example.ui.viewmodel.InterestInspectorViewModel
import com.example.ui.viewmodel.ProfileViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.ThreadViewModel
import kotlinx.coroutines.launch

@Composable
internal fun IlayNavHost(
    navController: NavHostController,
    repo: XRepository,
    feedViewModel: FeedViewModel,
    exploreViewModel: ExploreViewModel,
    activityViewModel: ActivityViewModel,
    bookmarksViewModel: BookmarksViewModel,
    settingsViewModel: SettingsViewModel,
    preferences: AppPreferences,
    activeAccount: AccountEntity?,
    allAccounts: List<AccountEntity>,
    snackbarHostState: SnackbarHostState,
    homeScrollToTopNonce: Int,
    onOpenThread: (Tweet) -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenQuote: (Tweet) -> Unit,
    onOpenReply: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
    onOpenAccountSwitcher: () -> Unit,
    onOpenAuthDialog: () -> Unit,
    onOpenExternalLink: (String) -> Unit,
    onOpenUpdateDownload: (String) -> Unit = onOpenExternalLink,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = IlayRoute.Home,
        modifier = modifier,
    ) {
        composable<IlayRoute.Home> {
            val feedState by feedViewModel.uiState.collectAsStateWithLifecycle()
            HomeScreen(
                uiState = feedState,
                activeAccount = activeAccount,
                preferences = preferences,
                onSelectFeed = feedViewModel::selectFeed,
                onRefresh = feedViewModel::refresh,
                onLoadMore = feedViewModel::loadMore,
                onOpenSearch = { navController.navigate(IlayRoute.Explore) },
                onOpenAccountSwitcher = onOpenAccountSwitcher,
                onOpenOwnProfile = { navController.navigate(IlayRoute.ProfileSelf) },
                onOpenSignIn = onOpenAuthDialog,
                onOpenSettings = { navController.navigate(IlayRoute.Settings) },
                onOpenThread = onOpenThread,
                onOpenProfile = onOpenProfile,
                onLike = feedViewModel::toggleLike,
                onRepost = feedViewModel::toggleRepost,
                onQuote = onOpenQuote,
                onReply = onOpenReply,
                onBookmark = feedViewModel::toggleBookmark,
                onVotePoll = { updatedTweet, _ -> feedViewModel.applyPollVotedTweet(updatedTweet) },
                onDeleteTweet = feedViewModel::deleteTweet,
                onOpenMedia = onOpenMedia,
                onNotInterested = feedViewModel::markNotInterested,
                onShowLessFromAuthor = feedViewModel::markShowLessFromAuthor,
                onMarkAsNsfw = feedViewModel::markCreatorAsNsfw,
                onRecordImpressions = feedViewModel::recordViewportImpressions,
                onDismissOnboardingHints = feedViewModel::dismissOnboardingHints,
                onDismissStatusBanner = feedViewModel::dismissStatusBanner,
                onApplyPendingBackgroundPosts = feedViewModel::applyPendingBackgroundPosts,
                onVerifyMirror = feedViewModel::verifyBlockedMirror,
                scrollToTopTrigger = homeScrollToTopNonce,
            )
        }

        composable<IlayRoute.Explore>(
            enterTransition = {
                fadeIn(tween(200)) + slideInVertically(tween(240)) { -it / 16 }
            },
            popExitTransition = {
                fadeOut(tween(180)) + slideOutVertically(tween(200)) { -it / 16 }
            },
        ) {
            val exploreState by exploreViewModel.uiState.collectAsStateWithLifecycle()
            val recents by exploreViewModel.recentSearches.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) {
                exploreViewModel.ensureLoaded()
            }
            LaunchedEffect(exploreViewModel) {
                exploreViewModel.events.collect { snackbarHostState.showSnackbar(it) }
            }
            ExploreScreen(
                uiState = exploreState,
                recentSearches = recents,
                preferences = preferences,
                onBack = { navController.popBackStack() },
                onQueryChange = exploreViewModel::updateQuery,
                onSubmitSearch = { q -> exploreViewModel.submitSearch(q) },
                onSelectTab = exploreViewModel::selectTab,
                onRefresh = exploreViewModel::refresh,
                onDeleteRecent = exploreViewModel::removeRecentSearch,
                onClearRecent = exploreViewModel::clearRecentSearches,
                onOpenThread = onOpenThread,
                onOpenProfile = onOpenProfile,
                onLike = exploreViewModel::toggleLike,
                onRepost = exploreViewModel::toggleRepost,
                onQuote = onOpenQuote,
                onReply = onOpenReply,
                onBookmark = exploreViewModel::toggleBookmark,
                onOpenMedia = onOpenMedia,
                onLoadMore = exploreViewModel::loadMore,
                onVerifyMirror = exploreViewModel::verifyBlockedMirror,
            )
        }

        composable<IlayRoute.Activity> {
            val actState by activityViewModel.uiState.collectAsStateWithLifecycle()
            val actAccount by activityViewModel.activeAccount.collectAsStateWithLifecycle()
            LaunchedEffect(actAccount?.userId) {
                activityViewModel.ensureLoaded()
            }
            ActivityScreen(
                uiState = actState,
                activeAccount = actAccount,
                onSetMentionsOnly = activityViewModel::setFilter,
                onRefresh = { activityViewModel.refresh(forceRefresh = true) },
                onSignIn = onOpenAuthDialog,
                onOpenProfile = onOpenProfile,
                onOpenThread = onOpenThread,
            )
        }

        composable<IlayRoute.Bookmarks> {
            val bookmarks by bookmarksViewModel.bookmarks.collectAsStateWithLifecycle()
            val folders by bookmarksViewModel.folders.collectAsStateWithLifecycle()
            val totalBookmarks by bookmarksViewModel.totalBookmarkCount.collectAsStateWithLifecycle()
            val selectedFolder by bookmarksViewModel.selectedFolder.collectAsStateWithLifecycle()
            val query by bookmarksViewModel.searchQuery.collectAsStateWithLifecycle()
            val isSyncing by bookmarksViewModel.isSyncing.collectAsStateWithLifecycle()
            val isLoadingMore by bookmarksViewModel.isLoadingMore.collectAsStateWithLifecycle()
            val hasMoreRemote by bookmarksViewModel.hasMoreRemote.collectAsStateWithLifecycle()
            BookmarksScreen(
                bookmarks = bookmarks,
                searchQuery = query,
                isSignedIn = activeAccount != null,
                isSyncing = isSyncing,
                isLoadingMore = isLoadingMore,
                hasMoreRemote = hasMoreRemote,
                preferences = preferences,
                onSearchQueryChange = bookmarksViewModel::updateSearch,
                onSyncFromX = bookmarksViewModel::syncFromX,
                onLoadMore = bookmarksViewModel::loadMoreBookmarks,
                onEnsureSync = { bookmarksViewModel.ensureInitialSync(activeAccount != null) },
                onOpenThread = onOpenThread,
                onOpenProfile = onOpenProfile,
                onLike = bookmarksViewModel::toggleLike,
                onRepost = bookmarksViewModel::toggleRepost,
                onQuote = onOpenQuote,
                onReply = onOpenReply,
                onRemoveBookmark = bookmarksViewModel::removeBookmark,
                onOpenMedia = onOpenMedia,
                folders = folders,
                totalBookmarkCount = totalBookmarks,
                selectedFolder = selectedFolder,
                onSelectFolder = bookmarksViewModel::selectFolder,
                onMoveToFolder = bookmarksViewModel::moveToFolder,
            )
        }

        composable<IlayRoute.ProfileSelf>(
            enterTransition = {
                fadeIn(tween(220)) + slideInHorizontally(tween(260)) { it / 12 }
            },
            popExitTransition = {
                fadeOut(tween(180)) + slideOutHorizontally(tween(220)) { it / 12 }
            },
        ) {
            val profileVm: ProfileViewModel = viewModel(
                key = "self_${activeAccount?.userId ?: "guest"}",
                factory = ProfileViewModel.factory(repo),
            )
            LaunchedEffect(activeAccount?.userId, activeAccount?.handle) {
                activeAccount?.let { profileVm.loadSelfProfile(it) }
            }
            ProfileRouteHost(
                profileVm = profileVm,
                activeAccount = activeAccount,
                preferences = preferences,
                isSelfTab = true,
                snackbarHostState = snackbarHostState,
                onBack = { navController.popBackStack() },
                onOpenAccountSwitcher = onOpenAccountSwitcher,
                onOpenAuthDialog = onOpenAuthDialog,
                onOpenSettings = { navController.navigate(IlayRoute.Settings) },
                onOpenThread = onOpenThread,
                onOpenProfile = onOpenProfile,
                onOpenQuote = onOpenQuote,
                onOpenReply = onOpenReply,
                onOpenMedia = onOpenMedia,
                onRetry = { activeAccount?.let { profileVm.loadSelfProfile(it) } },
            )
        }

        composable<IlayRoute.UserProfile> { entry ->
            val args = entry.toRoute<IlayRoute.UserProfile>()
            val handle = args.handle
            val profileVm: ProfileViewModel = viewModel(
                key = "user_$handle",
                factory = ProfileViewModel.factory(repo),
            )
            LaunchedEffect(handle, activeAccount?.handle) {
                if (handle.isNotBlank()) profileVm.loadProfile(handle, activeAccount?.handle)
            }
            ProfileRouteHost(
                profileVm = profileVm,
                activeAccount = activeAccount,
                preferences = preferences,
                isSelfTab = false,
                snackbarHostState = snackbarHostState,
                onBack = { navController.popBackStack() },
                onOpenAccountSwitcher = onOpenAccountSwitcher,
                onOpenAuthDialog = onOpenAuthDialog,
                onOpenSettings = { navController.navigate(IlayRoute.Settings) },
                onOpenThread = onOpenThread,
                onOpenProfile = onOpenProfile,
                onOpenQuote = onOpenQuote,
                onOpenReply = onOpenReply,
                onOpenMedia = onOpenMedia,
                onRetry = { if (handle.isNotBlank()) profileVm.loadProfile(handle, activeAccount?.handle) },
            )
        }

        composable<IlayRoute.Thread>(
            enterTransition = {
                fadeIn(tween(220)) +
                    scaleIn(initialScale = 0.96f, animationSpec = tween(260)) +
                    slideInVertically(tween(260)) { it / 16 }
            },
            exitTransition = {
                fadeOut(tween(180))
            },
            popEnterTransition = {
                fadeIn(tween(200))
            },
            popExitTransition = {
                fadeOut(tween(180)) +
                    scaleOut(targetScale = 0.96f, animationSpec = tween(220)) +
                    slideOutVertically(tween(220)) { it / 16 }
            },
        ) { entry ->
            val args = entry.toRoute<IlayRoute.Thread>()
            val threadVm: ThreadViewModel = viewModel(
                key = "thread_${args.tweetId}",
                factory = ThreadViewModel.factory(repo),
            )
            val threadState by threadVm.uiState.collectAsStateWithLifecycle()
            LaunchedEffect(args.tweetId) {
                if (args.tweetId.isNotBlank()) threadVm.load(args.tweetId, args.handle)
            }
            LaunchedEffect(threadVm) {
                threadVm.events.collect { snackbarHostState.showSnackbar(it) }
            }
            ThreadDetailScreen(
                uiState = threadState,
                preferences = preferences,
                onBack = { navController.popBackStack() },
                onSelectTab = threadVm::selectTab,
                onLoadMoreQuotes = threadVm::loadMoreQuotes,
                onOpenThread = onOpenThread,
                onOpenProfile = onOpenProfile,
                onLike = threadVm::toggleLike,
                onRepost = threadVm::toggleRepost,
                onQuote = onOpenQuote,
                onReplyFull = onOpenReply,
                onBookmark = threadVm::toggleBookmark,
                onOpenMedia = onOpenMedia,
                onVerifyMirror = threadVm::verifyBlockedMirror,
                onRetry = threadVm::retry,
            )
        }

        composable<IlayRoute.Article>(
            enterTransition = {
                fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 14 }
            },
            popExitTransition = {
                fadeOut(tween(180)) + slideOutVertically(tween(220)) { it / 14 }
            },
        ) { entry ->
            val args = entry.toRoute<IlayRoute.Article>()
            ArticleReaderDestination(
                route = args,
                repo = repo,
                snackbarHostState = snackbarHostState,
                onBack = { navController.popBackStack() },
                onOpenProfile = onOpenProfile,
                onOpenThread = onOpenThread,
                onOpenMedia = onOpenMedia,
                onOpenExternalLink = onOpenExternalLink,
            )
        }

        composable<IlayRoute.Composer> { entry ->
            val args = entry.toRoute<IlayRoute.Composer>()
            val composerVm: ComposerViewModel = viewModel(factory = ComposerViewModel.factory(repo))
            val compState by composerVm.uiState.collectAsStateWithLifecycle()
            val drafts by composerVm.drafts.collectAsStateWithLifecycle()
            LaunchedEffect(entry.id) {
                composerVm.configure(
                    replyToId = args.replyId,
                    replyToHandle = args.replyHandle,
                    quoteId = args.quoteId,
                    quoteAuthor = args.quoteAuthor,
                    quoteSnippet = args.quoteSnippet,
                    prefillText = args.prefillText,
                )
            }
            ComposerScreen(
                uiState = compState,
                activeAccount = activeAccount,
                drafts = drafts,
                onTextChange = composerVm::updateText,
                onAddMedia = composerVm::addMediaUris,
                onRemoveMedia = composerVm::removeMediaUri,
                onSaveDraft = {
                    composerVm.saveDraft {
                        navController.popBackStack()
                    }
                },
                onLoadDraft = composerVm::loadDraft,
                onDeleteDraft = composerVm::deleteDraft,
                onPublish = {
                    composerVm.publish { created ->
                        created?.let { feedViewModel.prependCreatedTweet(it) }
                        navController.popBackStack()
                    }
                },
                onClose = { navController.popBackStack() },
            )
        }

        composable<IlayRoute.Settings> {
            val muted by settingsViewModel.mutedRules.collectAsStateWithLifecycle()
            val userModerations by settingsViewModel.userModerations.collectAsStateWithLifecycle()
            val affinities by settingsViewModel.affinities.collectAsStateWithLifecycle()
            val diagnostics by settingsViewModel.endpointDiagnostics.collectAsStateWithLifecycle()
            val availableUpdate by settingsViewModel.availableUpdate.collectAsStateWithLifecycle()
            SettingsScreen(
                preferences = preferences,
                activeAccount = activeAccount,
                accountCount = allAccounts.size,
                mutedRules = muted,
                userModerations = userModerations,
                affinities = affinities,
                endpointDiagnostics = diagnostics,
                onBack = { navController.popBackStack() },
                onOpenCategory = { category ->
                    navController.navigate(settingsCategoryRoute(category)) {
                        launchSingleTop = true
                    }
                },
                onOpenAccountSwitcher = onOpenAccountSwitcher,
                availableUpdateTag = availableUpdate?.tagName,
            )
        }

        composable<IlayRoute.SettingsCategoryRoute>(
            enterTransition = {
                fadeIn(tween(180)) + slideInHorizontally(tween(220)) { it / 8 }
            },
            popExitTransition = {
                fadeOut(tween(150)) + slideOutHorizontally(tween(190)) { it / 8 }
            },
        ) { entry ->
            val args = entry.toRoute<IlayRoute.SettingsCategoryRoute>()
            val category = SettingsCategory.fromRouteArg(args.categoryArg)
            val muted by settingsViewModel.mutedRules.collectAsStateWithLifecycle()
            val userModerations by settingsViewModel.userModerations.collectAsStateWithLifecycle()
            val affinities by settingsViewModel.affinities.collectAsStateWithLifecycle()
            val diagnostics by settingsViewModel.endpointDiagnostics.collectAsStateWithLifecycle()
            val refreshing by settingsViewModel.isRefreshingRegistry.collectAsStateWithLifecycle()
            val activeMirrorUrl by settingsViewModel.activeMirrorUrl.collectAsStateWithLifecycle()
            val cooldownMirrorCount by settingsViewModel.cooldownMirrorCount.collectAsStateWithLifecycle()
            val mirrorCookieCount by settingsViewModel.mirrorCookieCount.collectAsStateWithLifecycle()
            val updateStatus by settingsViewModel.updateStatus.collectAsStateWithLifecycle()
            val availableUpdate by settingsViewModel.availableUpdate.collectAsStateWithLifecycle()
            val lastUpdateCheckedEpochMs by settingsViewModel.lastUpdateCheckedEpochMs.collectAsStateWithLifecycle()
            SettingsCategoryScreen(
                category = category,
                preferences = preferences,
                activeAccount = activeAccount,
                accountCount = allAccounts.size,
                mutedRules = muted,
                userModerations = userModerations,
                affinities = affinities,
                endpointDiagnostics = diagnostics,
                isRefreshingRegistry = refreshing,
                onBack = { navController.popBackStack() },
                onSetThemeMode = settingsViewModel::setThemeMode,
                onSetAmoledDark = settingsViewModel::setAmoledDark,
                onSetDynamicColor = settingsViewModel::setUseDynamicColor,
                onSetAccentPreset = settingsViewModel::setAccentPreset,
                onSetFeedDensity = settingsViewModel::setFeedDensity,
                onSetImageQualityMode = settingsViewModel::setImageQualityMode,
                onSetSwipeRight = settingsViewModel::setSwipeRight,
                onSetSwipeLeft = settingsViewModel::setSwipeLeft,
                onSetRecencyWeight = settingsViewModel::setRecencyWeight,
                onSetAffinityWeight = settingsViewModel::setAffinityWeight,
                onSetBlurSensitive = settingsViewModel::setBlurSensitiveMedia,
                onSetExcludeRiskyAndNsfw = settingsViewModel::setExcludeRiskyAndNsfw,
                onSetShowRankBadges = settingsViewModel::setShowLocalRankBadges,
                onAddMutedRule = settingsViewModel::addMutedRule,
                onRemoveMutedRule = settingsViewModel::removeMutedRule,
                onUnmuteUser = settingsViewModel::unmuteUser,
                onUnblockUser = settingsViewModel::unblockUser,
                onResetForYou = settingsViewModel::resetLocalForYou,
                onSaveProxyUrl = settingsViewModel::setCustomProxyBaseUrl,
                onSavePublicHandles = settingsViewModel::setPublicHandlesCsv,
                onRefreshRegistry = settingsViewModel::refreshEndpointRegistry,
                onOpenAccountSwitcher = onOpenAccountSwitcher,
                onOpenInterestInspector = { navController.navigate(IlayRoute.InterestInspector) },
                activeMirrorUrl = activeMirrorUrl,
                cooldownMirrorCount = cooldownMirrorCount,
                mirrorCookieCount = mirrorCookieCount,
                onSetAutoFallbackMirrors = settingsViewModel::setAutoFallbackNitterMirrors,
                onVerifyActiveMirror = settingsViewModel::verifyActiveMirror,
                onClearMirrorCookies = settingsViewModel::clearNitterCookies,
                installedVersionName = settingsViewModel.installedVersionName,
                updateStatus = updateStatus,
                availableUpdate = availableUpdate,
                lastUpdateCheckedEpochMs = lastUpdateCheckedEpochMs,
                onCheckForUpdates = settingsViewModel::checkForAppUpdates,
                onOpenUpdateDownloadUrl = onOpenUpdateDownload,
            )
        }

        composable<IlayRoute.InterestInspector> {
            val inspectorVm: InterestInspectorViewModel = viewModel(
                factory = InterestInspectorViewModel.factory(repo),
            )
            val inspectorPrefs by inspectorVm.preferences.collectAsStateWithLifecycle()
            val topics by inspectorVm.topics.collectAsStateWithLifecycle()
            val creators by inspectorVm.creators.collectAsStateWithLifecycle()
            val seenCount by inspectorVm.seenCount.collectAsStateWithLifecycle()
            val dismissedCount by inspectorVm.dismissedCount.collectAsStateWithLifecycle()
            val riskySuppressedCount by inspectorVm.riskySuppressedCount.collectAsStateWithLifecycle()
            val suppressedCreators by inspectorVm.suppressedCreators.collectAsStateWithLifecycle()
            LaunchedEffect(inspectorVm) {
                inspectorVm.events.collect { msg -> snackbarHostState.showSnackbar(msg) }
            }
            InterestInspectorScreen(
                preferences = inspectorPrefs,
                topics = topics,
                creators = creators,
                seenCount = seenCount,
                dismissedCount = dismissedCount,
                riskySuppressedCount = riskySuppressedCount,
                onBack = { navController.popBackStack() },
                onAddTopic = inspectorVm::addTopic,
                onToggleBoostTopic = inspectorVm::toggleBoostTopic,
                onToggleDemoteTopic = inspectorVm::toggleDemoteTopic,
                onRemoveTopic = inspectorVm::removeTopic,
                onTogglePinCreator = inspectorVm::togglePinCreator,
                onToggleShowLessCreator = inspectorVm::toggleShowLessCreator,
                onResetCreator = inspectorVm::resetCreator,
                onSetDemoteSeenPosts = inspectorVm::setDemoteSeenPosts,
                onSetBlendMultiSource = inspectorVm::setBlendMultiSourceForYou,
                onSetExcludeRiskyAndNsfw = inspectorVm::setExcludeRiskyAndNsfw,
                onClearSeenHistory = inspectorVm::clearSeenHistory,
                onResetAllSignals = inspectorVm::resetAllSafeSignals,
                suppressedCreators = suppressedCreators,
                onUnflagSuppressedCreator = inspectorVm::unflagRiskyCreator,
            )
        }
    }
}

@Composable
private fun ProfileRouteHost(
    profileVm: ProfileViewModel,
    activeAccount: AccountEntity?,
    preferences: AppPreferences,
    isSelfTab: Boolean,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onOpenAccountSwitcher: () -> Unit,
    onOpenAuthDialog: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenThread: (Tweet) -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenQuote: (Tweet) -> Unit,
    onOpenReply: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
    onRetry: () -> Unit,
) {
    val profileState by profileVm.uiState.collectAsStateWithLifecycle()
    val savedBookmarks by profileVm.savedBookmarks.collectAsStateWithLifecycle()
    val bookmarkFolders by profileVm.bookmarkFolders.collectAsStateWithLifecycle()
    val totalBookmarksCount by profileVm.totalBookmarksCount.collectAsStateWithLifecycle()
    val selectedBookmarkFolder by profileVm.selectedBookmarkFolder.collectAsStateWithLifecycle()
    val bookmarkFilter by profileVm.bookmarkFilter.collectAsStateWithLifecycle()
    val isSyncingBookmarks by profileVm.isSyncingBookmarks.collectAsStateWithLifecycle()
    val isLoadingMoreBookmarks by profileVm.isLoadingMoreBookmarks.collectAsStateWithLifecycle()
    val hasMoreBookmarks by profileVm.hasMoreRemoteBookmarks.collectAsStateWithLifecycle()

    LaunchedEffect(profileVm) {
        profileVm.events.collect { snackbarHostState.showSnackbar(it) }
    }

    ProfileScreen(
        uiState = profileState,
        activeAccount = activeAccount,
        preferences = preferences,
        isSelfTab = isSelfTab,
        onBack = onBack,
        onSelectTab = profileVm::selectTab,
        onRefresh = profileVm::refresh,
        onToggleFollow = profileVm::toggleFollow,
        onTogglePinBoost = profileVm::togglePinBoost,
        onToggleMute = profileVm::toggleMuteUser,
        onSetBlock = profileVm::setBlockUser,
        onOpenAccountSwitcher = onOpenAccountSwitcher,
        onOpenSignIn = onOpenAuthDialog,
        onOpenSettings = onOpenSettings,
        onOpenThread = onOpenThread,
        onOpenProfile = onOpenProfile,
        onLike = profileVm::toggleLike,
        onRepost = profileVm::toggleRepost,
        onQuote = onOpenQuote,
        onReply = onOpenReply,
        onBookmark = profileVm::toggleBookmark,
        onOpenMedia = onOpenMedia,
        onRetry = onRetry,
        savedBookmarks = savedBookmarks,
        bookmarkFolders = bookmarkFolders,
        totalBookmarksCount = totalBookmarksCount,
        selectedBookmarkFolder = selectedBookmarkFolder,
        onSelectBookmarkFolder = profileVm::selectBookmarkFolder,
        onMoveBookmarkToFolder = profileVm::moveBookmarkToFolder,
        bookmarkFilter = bookmarkFilter,
        onBookmarkFilterChange = profileVm::updateBookmarkFilter,
        isSyncingBookmarks = isSyncingBookmarks,
        isLoadingMoreBookmarks = isLoadingMoreBookmarks,
        hasMoreBookmarks = hasMoreBookmarks,
        onSyncBookmarks = profileVm::syncBookmarksFromX,
        onLoadMoreBookmarks = profileVm::loadMoreBookmarks,
        onOpenSearch = profileVm::openSearch,
        onCloseSearch = profileVm::closeSearch,
        onSearchQueryChange = profileVm::updateSearchQuery,
        onSelectSearchTab = profileVm::selectSearchTab,
        onSubmitSearch = profileVm::submitProfileSearch,
        onLoadMoreSearch = profileVm::loadMoreProfileSearch,
        onVerifyMirror = profileVm::verifyBlockedMirror,
    )
}

@Composable
private fun ArticleReaderDestination(
    route: IlayRoute.Article,
    repo: XRepository,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenThread: (Tweet) -> Unit,
    onOpenMedia: (List<MediaAttachment>, Int) -> Unit,
    onOpenExternalLink: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val tweetId = route.tweetId.takeIf { it != "article" }.orEmpty()
    val handle = route.handle.takeIf { it != "i" }.orEmpty()
    val articleId = route.articleId
    val rawUrl = route.url

    val initialPair = remember(tweetId, articleId) {
        repo.peekSeededArticle(tweetId)
            ?: repo.peekSeededArticle(articleId)
    }
    var readerTweet by remember(tweetId, articleId) {
        mutableStateOf(
            initialPair?.first ?: Tweet(
                id = tweetId,
                author = XUser(
                    id = handle.ifBlank { "x" },
                    handle = handle,
                    displayName = handle.ifBlank { "X Article" },
                ),
                text = "",
                createdAtEpochMs = System.currentTimeMillis(),
            )
        )
    }
    var readerArticle by remember(tweetId, articleId) {
        mutableStateOf(
            initialPair?.second ?: XArticle(
                id = articleId.ifBlank { tweetId },
                title = "Loading Article…",
                articleUrl = rawUrl,
            )
        )
    }
    var isHydrating by remember(tweetId, articleId) {
        mutableStateOf(readerArticle.bodyBlocks.size < 2)
    }

    LaunchedEffect(tweetId, handle, articleId, rawUrl) {
        isHydrating = true
        repo.loadFullArticle(
            tweetId = tweetId,
            authorHandle = handle,
            articleId = articleId,
            rawUrl = rawUrl,
            fallbackTweet = initialPair?.first,
        ).onSuccess { (hydratedTweet, hydratedArticle) ->
            readerTweet = hydratedTweet
            readerArticle = hydratedArticle
        }
        isHydrating = false
    }

    ArticleReaderScreen(
        tweet = readerTweet,
        article = readerArticle,
        isHydrating = isHydrating,
        onBack = onBack,
        onOpenProfile = onOpenProfile,
        onOpenThread = onOpenThread,
        onLike = { target ->
            scope.launch {
                repo.toggleLike(target)
                    .onSuccess { readerTweet = it }
                    .onFailure { err -> snackbarHostState.showSnackbar(err.message ?: "Sign in to like") }
            }
        },
        onRepost = { target ->
            scope.launch {
                repo.toggleRepost(target)
                    .onSuccess { readerTweet = it }
                    .onFailure { err -> snackbarHostState.showSnackbar(err.message ?: "Sign in to repost") }
            }
        },
        onBookmark = { target ->
            scope.launch {
                repo.toggleBookmark(target).onSuccess { updated ->
                    readerTweet = updated
                    snackbarHostState.showSnackbar(
                        if (updated.viewerState.isBookmarked) "Bookmarked" else "Bookmark removed"
                    )
                }
            }
        },
        onOpenMedia = onOpenMedia,
        onOpenUrl = onOpenExternalLink,
    )
}
