package com.example.ui.components

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.remote.NitterCookieStore
import com.example.data.remote.NitterMirrorCoordinator
import com.example.data.remote.NitterVerificationRequest
import com.example.data.remote.XEndpointRegistry
import org.json.JSONObject

/**
 * Full-screen edge-to-edge verification browser overlay for interactive Cloudflare Turnstile,
 * hCaptcha, reCAPTCHA, or escalated Anubis checks on a Nitter mirror.
 *
 * Uses [XEndpointRegistry.WEB_USER_AGENT] identically to [com.example.data.remote.PublicFallbackClient]
 * so clearance cookies (`cf_clearance`, `techaro.lol-anubis-auth`, etc.) transfer cleanly.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NitterChallengeDialog(
    request: NitterVerificationRequest,
    cookieStore: NitterCookieStore,
    mirrorCoordinator: NitterMirrorCoordinator,
    onVerified: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val toolbarArgb = MaterialTheme.colorScheme.surface.toArgb()
    val statusPrompt = stringResource(R.string.nitter_verify_status_prompt, request.host)
    val statusReady = stringResource(R.string.nitter_verify_status_ready, request.host)
    val statusWaiting = stringResource(R.string.nitter_verify_status_waiting)

    val isCompatibilityEnvironment = remember { WebViewLifecycleSupport.shouldPreferSoftwareWebViewLayer() }
    var hasLaunchedWebView by remember(request.mirrorBaseUrl) { mutableStateOf(!isCompatibilityEnvironment) }
    var manualCookieInput by remember(request.mirrorBaseUrl) { mutableStateOf("") }
    var isWebLoading by remember(request.mirrorBaseUrl) { mutableStateOf(!isCompatibilityEnvironment) }
    var statusText by remember(request.mirrorBaseUrl) {
        mutableStateOf(
            if (isCompatibilityEnvironment) {
                "Choose how to verify or bypass ${request.host}."
            } else {
                statusPrompt
            }
        )
    }
    var currentPageUrl by remember(request.mirrorBaseUrl) { mutableStateOf(request.targetUrl) }
    var completedOnce by remember(request.mirrorBaseUrl) { mutableStateOf(false) }

    var webViewGeneration by remember(request.mirrorBaseUrl) { mutableIntStateOf(0) }
    var crashCount by remember(request.mirrorBaseUrl) { mutableIntStateOf(0) }
    var useSoftwareLayer by remember(request.mirrorBaseUrl) { mutableStateOf(isCompatibilityEnvironment) }
    var hasExceededCrashLimit by remember(request.mirrorBaseUrl) { mutableStateOf(false) }
    var pendingRecoveryOnResume by remember(request.mirrorBaseUrl) { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, request.mirrorBaseUrl) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingRecoveryOnResume) {
                pendingRecoveryOnResume = false
                isWebLoading = true
                webViewGeneration++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun syncAndCompleteIfCleared(
        urlHint: String?,
        forceUserDone: Boolean,
        domIndicatesNitter: Boolean = false,
    ): Boolean {
        if (completedOnce) return true
        val urlToCheck = urlHint?.takeIf { it.isNotBlank() } ?: request.targetUrl
        val imported = cookieStore.importFromWebViewCookieManager(urlToCheck) +
            cookieStore.importFromWebViewCookieManager(request.mirrorBaseUrl)
        val hasClearance = cookieStore.hasClearanceCookieForUrl(request.mirrorBaseUrl) ||
            cookieStore.hasClearanceCookieForUrl(urlToCheck)
        val totalHostCookies = cookieStore.cookieCountForHost(request.host)

        val shouldComplete = domIndicatesNitter ||
            (forceUserDone && (imported > 0 || totalHostCookies > 0 || hasClearance))

        return if (shouldComplete) {
            completedOnce = true
            statusText = statusReady
            mirrorCoordinator.clearHostState(request.mirrorBaseUrl)
            mirrorCoordinator.markHealthy(request.mirrorBaseUrl)
            WebViewLifecycleSupport.postOnMain {
                onVerified(request.mirrorBaseUrl)
            }
            true
        } else {
            false
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .testTag("nitter_verify_dialog"),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_nitter_verify_dialog"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.nitter_verify_close_cd),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.nitter_verify_sheet_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = request.host,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (hasLaunchedWebView) {
                    Spacer(Modifier.width(8.dp))

                    FilledTonalButton(
                        onClick = {
                            if (!syncAndCompleteIfCleared(currentPageUrl, forceUserDone = true)) {
                                statusText = statusWaiting
                            }
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("nitter_verify_done_button"),
                    ) {
                        Text(stringResource(R.string.nitter_verify_done_cta))
                    }
                }
            }

            if (hasLaunchedWebView && isWebLoading && !hasExceededCrashLimit) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (!hasLaunchedWebView) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Verification compatibility mode",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Embedded WebView CAPTCHA challenges can terminate on virtualized GPUs. Rotate to a healthy backup mirror, verify in your system browser and paste clearance cookies, or launch the embedded WebView manually.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                mirrorCoordinator.markInteractiveRequired(
                                    baseUrl = request.mirrorBaseUrl,
                                    reason = request.reason,
                                )
                                WebViewLifecycleSupport.postOnMain {
                                    onVerified(request.mirrorBaseUrl)
                                }
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("nitter_rotate_backup_mirror_button"),
                        ) {
                            Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Switch to Backup Mirror")
                        }
                        FilledTonalButton(
                            onClick = {
                                InAppCustomTabsLauncher.openUrl(
                                    context = context,
                                    rawUrl = request.targetUrl,
                                    toolbarColorArgb = toolbarArgb,
                                    isDarkTheme = true,
                                )
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("nitter_open_custom_tab_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open ${request.host} in Browser")
                        }
                        FilledTonalButton(
                            onClick = {
                                isWebLoading = true
                                statusText = statusPrompt
                                hasLaunchedWebView = true
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("nitter_launch_embedded_webview_button"),
                        ) {
                            Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Launch In-App WebView")
                        }

                        Spacer(Modifier.height(4.dp))
                        OutlinedTextField(
                            value = manualCookieInput,
                            onValueChange = { manualCookieInput = it },
                            label = { Text("Clearance Cookie (optional)") },
                            placeholder = { Text("cf_clearance=...; techaro.lol-anubis-auth=...") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("nitter_manual_cookie_input"),
                        )
                        FilledTonalButton(
                            onClick = {
                                val count = cookieStore.importRawCookieHeader(
                                    url = request.mirrorBaseUrl,
                                    cookieHeader = manualCookieInput,
                                )
                                if (count > 0) {
                                    completedOnce = true
                                    mirrorCoordinator.clearHostState(request.mirrorBaseUrl)
                                    mirrorCoordinator.markHealthy(request.mirrorBaseUrl)
                                    WebViewLifecycleSupport.postOnMain {
                                        onVerified(request.mirrorBaseUrl)
                                    }
                                } else {
                                    statusText = "Paste a valid cookie header (name=value) first."
                                }
                            },
                            enabled = manualCookieInput.isNotBlank(),
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("nitter_apply_manual_cookie_button"),
                        ) {
                            Icon(Icons.Outlined.Cookie, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Apply Cookie & Retry")
                        }
                    }
                } else if (hasExceededCrashLimit) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Verification browser stopped unexpectedly.",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Tap Reload Browser to recreate it cleanly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                crashCount = 0
                                useSoftwareLayer = true
                                hasExceededCrashLimit = false
                                isWebLoading = true
                                statusText = statusPrompt
                                webViewGeneration++
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("nitter_verify_reload_webview_button"),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Reload Browser")
                        }
                    }
                } else {
                    key(request.mirrorBaseUrl, webViewGeneration) {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    isFocusable = true
                                    isFocusableInTouchMode = true
                                    WebViewLifecycleSupport.configureStability(
                                        webView = this,
                                        useSoftwareLayer = useSoftwareLayer,
                                    )
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.useWideViewPort = true
                                    settings.loadWithOverviewMode = true
                                    settings.javaScriptCanOpenWindowsAutomatically = true
                                    settings.setSupportMultipleWindows(false)
                                    settings.userAgentString = XEndpointRegistry.WEB_USER_AGENT

                                    val cm = CookieManager.getInstance()
                                    cm.setAcceptCookie(true)
                                    cm.setAcceptThirdPartyCookies(this, true)
                                    cookieStore.exportToWebViewCookieManager(request.mirrorBaseUrl)

                                    webChromeClient = WebChromeClient()
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            req: WebResourceRequest?,
                                        ): Boolean {
                                            req?.url?.toString()?.let { nextUrl ->
                                                currentPageUrl = nextUrl
                                                cookieStore.importFromWebViewCookieManager(nextUrl)
                                            }
                                            return false
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            if (WebViewLifecycleSupport.isWebViewDestroyed(view)) return
                                            isWebLoading = false
                                            if (!url.isNullOrBlank()) {
                                                currentPageUrl = url
                                            }
                                            cookieStore.importFromWebViewCookieManager(url ?: request.targetUrl)
                                            cookieStore.importFromWebViewCookieManager(request.mirrorBaseUrl)

                                            view?.evaluateJavascript(
                                                """
                                                (function() {
                                                  try {
                                                    var hasNitter = !!document.querySelector('.timeline-item, .profile-card, .main-tweet');
                                                    return JSON.stringify({ nitter: hasNitter });
                                                  } catch (e) {
                                                    return '{"nitter":false}';
                                                  }
                                                })();
                                                """.trimIndent()
                                            ) { rawResult ->
                                                if (WebViewLifecycleSupport.isWebViewDestroyed(view) || completedOnce) {
                                                    return@evaluateJavascript
                                                }
                                                val cleaned = rawResult?.trim()
                                                    ?.removeSurrounding("\"")
                                                    ?.replace("\\\"", "\"")
                                                    .orEmpty()
                                                val hasNitter = runCatching {
                                                    JSONObject(cleaned).optBoolean("nitter", false)
                                                }.getOrDefault(false)
                                                if (hasNitter) {
                                                    syncAndCompleteIfCleared(
                                                        urlHint = url,
                                                        forceUserDone = true,
                                                        domIndicatesNitter = true,
                                                    )
                                                }
                                            }
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            req: WebResourceRequest?,
                                            error: WebResourceError?,
                                        ) {
                                            if (req?.isForMainFrame == true) {
                                                isWebLoading = false
                                                statusText = "Could not load ${request.host} (${error?.description ?: "network error"})."
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: android.webkit.RenderProcessGoneDetail?,
                                        ): Boolean {
                                            isWebLoading = false
                                            WebViewLifecycleSupport.destroyWebViewSafely(view)
                                            val wasSoftware = useSoftwareLayer
                                            useSoftwareLayer = true
                                            val nextCrashes = crashCount + 1
                                            crashCount = nextCrashes
                                            if (!wasSoftware && nextCrashes == 1) {
                                                statusText = "Browser renderer restarted — reloading in compatibility mode…"
                                                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                                    isWebLoading = true
                                                    webViewGeneration++
                                                } else {
                                                    pendingRecoveryOnResume = true
                                                }
                                            } else {
                                                hasExceededCrashLimit = true
                                                statusText = "Browser renderer stopped on this page. Tap Reload Browser to try again."
                                            }
                                            return true
                                        }
                                    }

                                    post {
                                        if (!WebViewLifecycleSupport.isWebViewDestroyed(this)) {
                                            loadUrl(request.targetUrl)
                                        }
                                    }
                                }
                            },
                            onRelease = { view ->
                                WebViewLifecycleSupport.destroyWebViewSafely(view)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact Material 3 Expressive inline prompt surfaced when Nitter mirrors require human verification.
 */
@Composable
fun NitterChallengeInlineCard(
    mirrorHost: String,
    reason: String?,
    onVerifyMirror: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.nitter_verify_banner_title, mirrorHost),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = reason?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.nitter_verify_banner_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onVerifyMirror,
                    shape = CircleShape,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("nitter_verify_mirror_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Security,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.nitter_verify_mirror_cta))
                }
                FilledTonalButton(
                    onClick = onRetry,
                    shape = CircleShape,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("nitter_retry_mirror_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_retry))
                }
            }
        }
    }
}
