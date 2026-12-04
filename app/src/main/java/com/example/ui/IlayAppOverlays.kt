package com.example.ui

import android.content.Context
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import com.example.AppContainer
import com.example.R
import com.example.data.local.AccountEntity
import com.example.data.local.AppPreferences
import com.example.data.local.DraftTweetEntity
import com.example.data.remote.NitterVerificationRequest
import com.example.domain.model.AppReleaseInfo
import com.example.domain.model.MediaAttachment
import com.example.domain.model.QuotedTweet
import com.example.domain.model.Tweet
import com.example.ui.components.AppUpdateLaunchDialog
import com.example.ui.components.MediaLightboxDialog
import com.example.ui.components.NitterChallengeDialog
import com.example.ui.components.QuotePostDialog
import com.example.ui.components.ScreenshotCaptureRequest
import com.example.ui.components.TweetMediaSaver
import com.example.ui.components.TweetScreenshotCaptureHost
import com.example.ui.components.buildQuoteTweetUrl
import com.example.ui.screens.AccountSwitcherSheet
import com.example.ui.screens.XAuthDialog
import com.example.ui.viewmodel.ActivityViewModel
import com.example.ui.viewmodel.BookmarksViewModel
import com.example.ui.viewmodel.ExploreViewModel
import com.example.ui.viewmodel.FeedViewModel
import com.example.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.launch

@Composable
internal fun IlayRootSnackbarEffects(
    feedViewModel: FeedViewModel,
    bookmarksViewModel: BookmarksViewModel,
    settingsViewModel: SettingsViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val undoLabel = stringResource(R.string.snackbar_undo)
    LaunchedEffect(Unit) {
        feedViewModel.snackbarEvents.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }
    LaunchedEffect(undoLabel) {
        feedViewModel.feedbackSnackbars.collect { feedback ->
            val result = snackbarHostState.showSnackbar(
                message = feedback.message,
                actionLabel = if (feedback.undoToken != null) undoLabel else null,
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed && feedback.undoToken != null) {
                feedViewModel.undoFeedback(feedback.undoToken)
            }
        }
    }
    LaunchedEffect(Unit) {
        bookmarksViewModel.events.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }
    LaunchedEffect(Unit) {
        settingsViewModel.events.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }
}

@Composable
internal fun IlayAppOverlays(
    container: AppContainer,
    appContext: Context,
    preferences: AppPreferences,
    activeAccount: AccountEntity?,
    allAccounts: List<AccountEntity>,
    feedViewModel: FeedViewModel,
    activityViewModel: ActivityViewModel,
    exploreViewModel: ExploreViewModel,
    snackbarHostState: SnackbarHostState,
    showAccountSwitcher: Boolean,
    onDismissAccountSwitcher: () -> Unit,
    showAuthDialog: Boolean,
    onOpenAuthDialog: () -> Unit,
    onDismissAuthDialog: () -> Unit,
    quoteTargetTweet: Tweet?,
    onDismissQuote: () -> Unit,
    activeVerificationRequest: NitterVerificationRequest?,
    lightboxMedia: Pair<List<MediaAttachment>, Int>?,
    onDismissLightbox: () -> Unit,
    pendingScreenshotRequest: ScreenshotCaptureRequest?,
    onDismissScreenshot: () -> Unit,
    showUpdateDialog: Boolean = false,
    availableUpdateRelease: AppReleaseInfo? = null,
    onOpenUpdateDownload: (String) -> Unit = {},
) {
    val repo = container.repository
    val scope = rememberCoroutineScope()

    if (showAccountSwitcher) {
        AccountSwitcherSheet(
            accounts = allAccounts,
            onSwitchAccount = feedViewModel::switchAccount,
            onRemoveAccount = feedViewModel::removeAccount,
            onAddAccountClick = onOpenAuthDialog,
            onDismiss = onDismissAccountSwitcher,
        )
    }

    quoteTargetTweet?.let { targetTweet ->
        val quotePublishedText = stringResource(R.string.quote_post_published)
        val quoteDraftSavedText = stringResource(R.string.quote_post_draft_saved)
        QuotePostDialog(
            parentTweet = targetTweet,
            activeAccount = activeAccount,
            blurSensitiveMedia = preferences.blurSensitiveMedia,
            onDismiss = onDismissQuote,
            onRequestSignIn = onOpenAuthDialog,
            onPublish = { comment, mediaUris ->
                val quoteUrl = buildQuoteTweetUrl(targetTweet)
                repo.publishTweet(
                    text = comment,
                    quoteTweetUrl = quoteUrl,
                    quotedTweetFallback = QuotedTweet.fromTweet(targetTweet),
                    mediaUris = mediaUris,
                ).onSuccess { created ->
                    created?.let { feedViewModel.prependCreatedTweet(it) }
                    onDismissQuote()
                    scope.launch { snackbarHostState.showSnackbar(quotePublishedText) }
                }
            },
            onSaveDraft = { comment, mediaUris ->
                repo.saveDraft(
                    DraftTweetEntity(
                        text = comment,
                        quoteTweetId = targetTweet.id,
                        quoteTweetUrl = buildQuoteTweetUrl(targetTweet),
                        mediaUrisCsv = mediaUris.joinToString(",") { it.toString() },
                    )
                )
                onDismissQuote()
                scope.launch { snackbarHostState.showSnackbar(quoteDraftSavedText) }
            },
        )
    }

    if (showAuthDialog) {
        XAuthDialog(
            onCookiesCaptured = { auth, ct0, twidUserId ->
                feedViewModel.signInWithCookies(auth, ct0, twidUserId) {
                    onDismissAuthDialog()
                    activityViewModel.refresh()
                    exploreViewModel.loadTrends(forceRefresh = true)
                }
            },
            onDismiss = onDismissAuthDialog,
        )
    }

    activeVerificationRequest?.let { verifyReq ->
        NitterChallengeDialog(
            request = verifyReq,
            cookieStore = container.nitterCookieStore,
            mirrorCoordinator = container.nitterMirrorCoordinator,
            onVerified = { mirrorUrl ->
                container.nitterVerificationCoordinator.markVerified(mirrorUrl)
            },
            onDismiss = {
                container.nitterVerificationCoordinator.dismiss()
            },
        )
    }

    lightboxMedia?.let { (mediaList, initialIdx) ->
        MediaLightboxDialog(
            mediaList = mediaList,
            initialIndex = initialIdx,
            onDismiss = onDismissLightbox,
            onSaveMedia = { item ->
                TweetMediaSaver.downloadSingleMediaAttachment(appContext, container.okHttpClient, item)
            },
            onShowMessage = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            },
        )
    }

    TweetScreenshotCaptureHost(
        request = pendingScreenshotRequest,
        onFinished = { statusMessage ->
            onDismissScreenshot()
            scope.launch {
                snackbarHostState.showSnackbar(statusMessage)
            }
        },
    )

    if (showUpdateDialog && availableUpdateRelease != null) {
        AppUpdateLaunchDialog(
            release = availableUpdateRelease,
            installedVersionName = container.appUpdateCoordinator.installedVersionName,
            onUpdateClick = {
                container.appUpdateCoordinator.dismissLaunchPromptForSession()
                onOpenUpdateDownload(availableUpdateRelease.preferredDownloadUrl)
            },
            onLaterClick = {
                container.appUpdateCoordinator.dismissLaunchPromptForSession()
            },
            onSkipVersionClick = {
                scope.launch {
                    container.appUpdateCoordinator.skipVersionFromPrompt(availableUpdateRelease.tagName)
                }
            },
        )
    }
}
