package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.AppContainer
import com.example.R
import com.example.data.remote.AdaptiveImageQualitySelector
import com.example.data.remote.LocalImageQualityMode
import com.example.domain.model.MediaAttachment
import com.example.domain.model.Tweet
import com.example.domain.model.XArticle
import com.example.ui.components.AppUpdateBrowserLauncher
import com.example.ui.components.FloatingNavItem
import com.example.ui.components.IlayFloatingBottomBar
import com.example.ui.components.IlayLinkRouter
import com.example.ui.components.InAppCustomTabsLauncher
import com.example.ui.components.InAppLinkDestination
import com.example.ui.components.InlineGifCoordinator
import com.example.ui.components.LocalIlayChromeState
import com.example.ui.components.LocalInlineGifCoordinator
import com.example.ui.components.LocalMediaOkHttpClient
import com.example.ui.components.LocalTweetCardHost
import com.example.ui.components.PendingDeepLink
import com.example.ui.components.ScreenshotCaptureAction
import com.example.ui.components.ScreenshotCaptureRequest
import com.example.ui.components.TweetCardHost
import com.example.ui.components.TweetMediaSaver
import com.example.ui.components.rememberIlayChromeState
import com.example.ui.navigation.IlayNavHost
import com.example.ui.navigation.IlayRoute
import com.example.ui.navigation.TopDestination
import com.example.ui.navigation.articleRoute
import com.example.ui.navigation.composerRoute
import com.example.ui.navigation.threadRoute
import com.example.ui.navigation.userProfileRoute
import com.example.ui.theme.IlayForXTheme
import com.example.ui.theme.IlayMotion
import com.example.ui.viewmodel.ActivityViewModel
import com.example.ui.viewmodel.BookmarksViewModel
import com.example.ui.viewmodel.ExploreViewModel
import com.example.ui.viewmodel.FeedViewModel
import com.example.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
fun IlayAppRoot(
    container: AppContainer,
    pendingDeepLinkFlow: StateFlow<PendingDeepLink?> = remember { MutableStateFlow(null) },
    onConsumeDeepLink: (Long) -> Unit = {},
) {
    val repo = container.repository
    val feedViewModel: FeedViewModel = viewModel(factory = FeedViewModel.factory(repo))
    val exploreViewModel: ExploreViewModel = viewModel(factory = ExploreViewModel.factory(repo))
    val activityViewModel: ActivityViewModel = viewModel(factory = ActivityViewModel.factory(repo))
    val bookmarksViewModel: BookmarksViewModel = viewModel(factory = BookmarksViewModel.factory(repo))
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(repo, container.appUpdateCoordinator),
    )

    val preferences by feedViewModel.preferences.collectAsStateWithLifecycle()
    val activeAccount by feedViewModel.activeAccount.collectAsStateWithLifecycle()
    val allAccounts by feedViewModel.allAccounts.collectAsStateWithLifecycle()
    val activeVerificationRequest by container.nitterVerificationCoordinator.activeRequest.collectAsStateWithLifecycle()
    val showUpdateDialog by container.appUpdateCoordinator.showLaunchPrompt.collectAsStateWithLifecycle()
    val availableUpdateRelease by container.appUpdateCoordinator.availableRelease.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val currentTopDestination = TopDestination.entries.firstOrNull { dest ->
        currentDestination?.hasRoute(dest.routeClass) == true
    }
    val isTopLevel = currentTopDestination != null
    val showComposeFab = currentDestination?.hasRoute<IlayRoute.Home>() == true ||
        currentDestination?.hasRoute<IlayRoute.ProfileSelf>() == true

    var showAccountSwitcher by remember { mutableStateOf(false) }
    var showAuthDialog by remember { mutableStateOf(false) }
    var quoteTargetTweet by remember { mutableStateOf<Tweet?>(null) }
    var lightboxMedia by remember { mutableStateOf<Pair<List<MediaAttachment>, Int>?>(null) }
    var pendingScreenshotRequest by remember { mutableStateOf<ScreenshotCaptureRequest?>(null) }
    var screenshotPrepareJob by remember { mutableStateOf<Job?>(null) }
    var homeScrollToTopNonce by remember { mutableIntStateOf(0) }
    var customTabsToolbarArgb by remember { mutableIntStateOf(0xFF0E1117.toInt()) }
    var customTabsDarkTheme by remember { mutableStateOf(true) }

    val appContext = LocalContext.current
    val browserNoAppMsg = stringResource(R.string.browser_no_app_available)
    val screenshotPreparingMsg = stringResource(R.string.screenshot_preparing)
    val rootScope = rememberCoroutineScope()
    val chromeState = rememberIlayChromeState()
    val inlineGifCoordinator = remember { InlineGifCoordinator() }

    LaunchedEffect(lightboxMedia) {
        if (lightboxMedia != null) {
            inlineGifCoordinator.stop()
        }
    }

    LaunchedEffect(container.appUpdateCoordinator) {
        container.appUpdateCoordinator.checkOnLaunchIfDue()
    }

    IlayRootSnackbarEffects(
        feedViewModel = feedViewModel,
        bookmarksViewModel = bookmarksViewModel,
        settingsViewModel = settingsViewModel,
        snackbarHostState = snackbarHostState,
    )

    // Freeze shared top-level chrome state whenever a detail screen is active.
    SideEffect {
        chromeState.isScrollTrackingEnabled = isTopLevel
        AdaptiveImageQualitySelector.currentMode = preferences.imageQualityMode
    }

    fun navigateTop(dest: TopDestination) {
        val activeDest = navController.currentBackStackEntry?.destination
        if (dest == TopDestination.HOME && activeDest?.hasRoute<IlayRoute.Home>() == true) {
            homeScrollToTopNonce++
            chromeState.expand()
            return
        }
        if (activeDest?.hasRoute(dest.routeClass) == true) {
            chromeState.expand()
            return
        }
        chromeState.expand()
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openThread(tweet: Tweet) {
        repo.seedThreadFocalTweet(tweet)
        repo.recordThreadOpen(tweet)
        navController.navigate(threadRoute(tweet.id, tweet.author.handle))
    }

    fun openArticle(tweet: Tweet, article: XArticle) {
        repo.seedArticle(tweet, article)
        navController.navigate(
            articleRoute(
                tweetId = tweet.id,
                handle = tweet.author.handle,
                articleId = article.id,
                rawUrl = article.articleUrl,
            )
        )
    }

    fun openProfile(handle: String) {
        val clean = handle.trim().removePrefix("@")
        if (clean.isNotBlank()) {
            navController.navigate(userProfileRoute(clean))
        }
    }

    fun openHashtag(hashtag: String) {
        val query = hashtag.trim()
        if (query.isBlank()) return
        exploreViewModel.submitSearch(query)
        if (navController.currentBackStackEntry?.destination?.hasRoute<IlayRoute.Explore>() != true) {
            navController.navigate(IlayRoute.Explore) {
                launchSingleTop = true
            }
        }
    }

    fun openInAppDestination(dest: InAppLinkDestination) {
        when (dest) {
            is InAppLinkDestination.Home -> navigateTop(TopDestination.HOME)
            is InAppLinkDestination.Activity -> navigateTop(TopDestination.ACTIVITY)
            is InAppLinkDestination.Bookmarks -> navigateTop(TopDestination.BOOKMARKS)
            is InAppLinkDestination.Profile -> openProfile(dest.handle)
            is InAppLinkDestination.HashtagSearch -> openHashtag(dest.query)
            is InAppLinkDestination.Thread -> {
                navController.navigate(threadRoute(dest.tweetId, dest.authorHandle)) {
                    launchSingleTop = true
                }
            }
            is InAppLinkDestination.Article -> {
                navController.navigate(
                    articleRoute(
                        tweetId = "",
                        handle = dest.authorHandle,
                        articleId = dest.articleId,
                        rawUrl = dest.rawUrl,
                    )
                ) {
                    launchSingleTop = true
                }
            }
            is InAppLinkDestination.Compose -> {
                navController.navigate(
                    composerRoute(
                        replyId = dest.replyToTweetId,
                        prefillText = dest.prefillText.takeIf { it.isNotBlank() },
                    )
                )
            }
            is InAppLinkDestination.WebPage -> {
                if (dest.url.isNotBlank()) {
                    val opened = InAppCustomTabsLauncher.openUrl(
                        context = appContext,
                        rawUrl = dest.url,
                        toolbarColorArgb = customTabsToolbarArgb,
                        isDarkTheme = customTabsDarkTheme,
                    )
                    if (!opened) {
                        rootScope.launch { snackbarHostState.showSnackbar(browserNoAppMsg) }
                    }
                }
            }
        }
    }

    fun openExternalLink(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return
        openInAppDestination(IlayLinkRouter.resolveUrl(trimmed))
    }

    fun openUpdateDownloadInBrowser(rawUrl: String) {
        if (!AppUpdateBrowserLauncher.openUrl(appContext, rawUrl)) {
            rootScope.launch { snackbarHostState.showSnackbar(browserNoAppMsg) }
        }
    }

    val pendingDeepLink by pendingDeepLinkFlow.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDeepLink?.id) {
        val link = pendingDeepLink ?: return@LaunchedEffect
        openInAppDestination(IlayLinkRouter.resolveUrl(link.url))
        onConsumeDeepLink(link.id)
    }

    fun startPostScreenshotCapture(
        tweet: Tweet,
        knownParent: Tweet?,
        action: ScreenshotCaptureAction = ScreenshotCaptureAction.OPEN_MARKUP_EDITOR,
    ) {
        if (pendingScreenshotRequest != null) return
        screenshotPrepareJob?.cancel()
        if (knownParent != null || tweet.replyToTweetId.isNullOrBlank()) {
            pendingScreenshotRequest = ScreenshotCaptureRequest(
                tweet = tweet,
                parentTweet = knownParent,
                parentMissingNotice = false,
                action = action,
            )
            return
        }
        val parentId = tweet.replyToTweetId
        screenshotPrepareJob = rootScope.launch {
            val noticeJob = launch { snackbarHostState.showSnackbar(screenshotPreparingMsg) }
            val resolvedParent = repo.resolveParentTweetForScreenshot(
                parentTweetId = parentId,
                parentHandle = tweet.replyToHandle,
            )
            noticeJob.cancel()
            pendingScreenshotRequest = ScreenshotCaptureRequest(
                tweet = tweet,
                parentTweet = resolvedParent,
                parentMissingNotice = resolvedParent == null,
                action = action,
            )
        }
    }

    fun openReply(tweet: Tweet) {
        navController.navigate(composerRoute(replyId = tweet.id, replyHandle = tweet.author.handle))
    }

    val tweetCardHost = remember(repo, container.okHttpClient, container.linkPreviewResolver, appContext) {
        TweetCardHost(
            translateTweet = { tweet -> repo.translateTweet(tweet) },
            downloadMedia = { tweet -> TweetMediaSaver.downloadTweetMedia(appContext, container.okHttpClient, tweet) },
            resolveLinkPreview = { lp -> container.linkPreviewResolver.enrich(lp) },
            votePoll = { tweet, idx -> repo.votePoll(tweet, idx) },
            openProfile = ::openProfile,
            openHashtag = ::openHashtag,
            openUrl = ::openExternalLink,
            openArticle = ::openArticle,
            capturePostScreenshot = ::startPostScreenshotCapture,
            showMessage = { msg -> rootScope.launch { snackbarHostState.showSnackbar(msg) } },
        )
    }

    val floatingNavItems = TopDestination.entries.map { dest ->
        FloatingNavItem(
            route = dest,
            label = stringResource(dest.labelRes),
            selectedIcon = dest.selectedIcon,
            unselectedIcon = dest.unselectedIcon,
            testTag = "nav_${dest.name.lowercase()}",
        )
    }

    IlayForXTheme(
        themeMode = preferences.themeMode,
        amoledDark = preferences.amoledDark,
        useDynamicColor = preferences.useDynamicColor,
        accentPreset = preferences.accentPreset,
    ) {
        val resolvedToolbarArgb = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
        val resolvedIsDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        SideEffect {
            customTabsToolbarArgb = resolvedToolbarArgb
            customTabsDarkTheme = resolvedIsDark
        }
        CompositionLocalProvider(
            LocalTweetCardHost provides tweetCardHost,
            LocalIlayChromeState provides chromeState,
            LocalImageQualityMode provides preferences.imageQualityMode,
            LocalInlineGifCoordinator provides inlineGifCoordinator,
            LocalMediaOkHttpClient provides container.okHttpClient,
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavigationRail = maxWidth >= 600.dp

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (isTopLevel && useNavigationRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                TopDestination.entries.forEach { dest ->
                                    val selected = currentTopDestination == dest
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { navigateTop(dest) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes),
                                            )
                                        },
                                        label = { Text(stringResource(dest.labelRes)) },
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .nestedScroll(chromeState.nestedScrollConnection),
                        ) {
                            IlayNavHost(
                                navController = navController,
                                repo = repo,
                                feedViewModel = feedViewModel,
                                exploreViewModel = exploreViewModel,
                                activityViewModel = activityViewModel,
                                bookmarksViewModel = bookmarksViewModel,
                                settingsViewModel = settingsViewModel,
                                preferences = preferences,
                                activeAccount = activeAccount,
                                allAccounts = allAccounts,
                                snackbarHostState = snackbarHostState,
                                homeScrollToTopNonce = homeScrollToTopNonce,
                                onOpenThread = ::openThread,
                                onOpenProfile = ::openProfile,
                                onOpenQuote = { quoteTargetTweet = it },
                                onOpenReply = ::openReply,
                                onOpenMedia = { list, idx -> lightboxMedia = list to idx },
                                onOpenAccountSwitcher = { showAccountSwitcher = true },
                                onOpenAuthDialog = { showAuthDialog = true },
                                onOpenExternalLink = ::openExternalLink,
                                onOpenUpdateDownload = ::openUpdateDownloadInBrowser,
                                modifier = Modifier.fillMaxSize(),
                            )

                            if (showComposeFab) {
                                val fabBottomPadding by animateDpAsState(
                                    targetValue = if (isTopLevel && !useNavigationRail) {
                                        lerp(90.dp, 20.dp, chromeState.collapseProgress)
                                    } else {
                                        20.dp
                                    },
                                    animationSpec = IlayMotion.spatialDefault(),
                                    label = "fabBottomPad",
                                )
                                FloatingActionButton(
                                    onClick = { navController.navigate(composerRoute()) },
                                    shape = RoundedCornerShape(20.dp),
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .navigationBarsPadding()
                                        .padding(end = 18.dp, bottom = fabBottomPadding)
                                        .testTag("compose_fab"),
                                ) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = stringResource(R.string.cd_compose_post),
                                    )
                                }
                            }

                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(bottom = if (isTopLevel && !useNavigationRail) 84.dp else 16.dp),
                            )

                            androidx.compose.animation.AnimatedVisibility(
                                visible = isTopLevel && !useNavigationRail,
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(140)),
                                modifier = Modifier.align(Alignment.BottomCenter),
                            ) {
                                IlayFloatingBottomBar(
                                    items = floatingNavItems,
                                    currentDestination = currentTopDestination,
                                    collapseProgress = chromeState.collapseProgress,
                                    onSelect = ::navigateTop,
                                )
                            }
                        }
                    }
                }

                IlayAppOverlays(
                    container = container,
                    appContext = appContext,
                    preferences = preferences,
                    activeAccount = activeAccount,
                    allAccounts = allAccounts,
                    feedViewModel = feedViewModel,
                    activityViewModel = activityViewModel,
                    exploreViewModel = exploreViewModel,
                    snackbarHostState = snackbarHostState,
                    showAccountSwitcher = showAccountSwitcher,
                    onDismissAccountSwitcher = { showAccountSwitcher = false },
                    showAuthDialog = showAuthDialog,
                    onOpenAuthDialog = { showAuthDialog = true },
                    onDismissAuthDialog = { showAuthDialog = false },
                    quoteTargetTweet = quoteTargetTweet,
                    onDismissQuote = { quoteTargetTweet = null },
                    activeVerificationRequest = activeVerificationRequest,
                    lightboxMedia = lightboxMedia,
                    onDismissLightbox = { lightboxMedia = null },
                    pendingScreenshotRequest = pendingScreenshotRequest,
                    onDismissScreenshot = { pendingScreenshotRequest = null },
                    showUpdateDialog = showUpdateDialog,
                    availableUpdateRelease = availableUpdateRelease,
                    onOpenUpdateDownload = ::openUpdateDownloadInBrowser,
                )
            }
        }
    }
}
