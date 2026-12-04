package com.example.ui.components

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.remote.XEndpointRegistry

@Stable
class ManagedWebViewState internal constructor(
    initialLoading: Boolean,
    initialSoftwareLayer: Boolean,
) {
    var isWebLoading: Boolean by mutableStateOf(initialLoading)
    var webViewGeneration: Int by mutableIntStateOf(0)
        private set
    var crashCount: Int by mutableIntStateOf(0)
        private set
    var useSoftwareLayer: Boolean by mutableStateOf(initialSoftwareLayer)
        private set
    var hasExceededCrashLimit: Boolean by mutableStateOf(false)
        private set
    private var pendingRecoveryOnResume: Boolean by mutableStateOf(false)

    fun beginLoading() {
        isWebLoading = true
    }

    fun reloadFromCrashLimit() {
        crashCount = 0
        useSoftwareLayer = true
        hasExceededCrashLimit = false
        isWebLoading = true
        webViewGeneration++
    }

    internal fun onResume() {
        if (pendingRecoveryOnResume) {
            pendingRecoveryOnResume = false
            isWebLoading = true
            webViewGeneration++
        }
    }

    fun handleRenderProcessGone(
        view: WebView?,
        lifecycleOwner: LifecycleOwner,
        onAutoRecoverStatus: () -> Unit,
        onCrashLimitStatus: () -> Unit,
    ): Boolean {
        isWebLoading = false
        WebViewLifecycleSupport.destroyWebViewSafely(view)
        val wasSoftware = useSoftwareLayer
        useSoftwareLayer = true
        val nextCrashes = crashCount + 1
        crashCount = nextCrashes
        if (!wasSoftware && nextCrashes == 1) {
            onAutoRecoverStatus()
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                isWebLoading = true
                webViewGeneration++
            } else {
                pendingRecoveryOnResume = true
            }
        } else {
            hasExceededCrashLimit = true
            onCrashLimitStatus()
        }
        return true
    }
}

@Composable
fun rememberManagedWebViewState(
    resetKey: Any? = Unit,
    initialLoading: Boolean,
    isCompatibilityEnvironment: Boolean,
): ManagedWebViewState {
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember(resetKey) {
        ManagedWebViewState(
            initialLoading = initialLoading,
            initialSoftwareLayer = isCompatibilityEnvironment,
        )
    }
    DisposableEffect(lifecycleOwner, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                state.onResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return state
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ManagedWebView(
    state: ManagedWebViewState,
    initialUrl: String,
    resetKey: Any? = Unit,
    modifier: Modifier = Modifier,
    onConfigure: (WebView, CookieManager) -> Unit = { _, _ -> },
    webViewClientFactory: (LifecycleOwner) -> WebViewClient,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    key(resetKey, state.webViewGeneration) {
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
                        useSoftwareLayer = state.useSoftwareLayer,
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
                    webChromeClient = WebChromeClient()
                    onConfigure(this, cm)
                    webViewClient = webViewClientFactory(lifecycleOwner)
                    post {
                        if (!WebViewLifecycleSupport.isWebViewDestroyed(this)) {
                            loadUrl(initialUrl)
                        }
                    }
                }
            },
            onRelease = { view ->
                WebViewLifecycleSupport.destroyWebViewSafely(view)
            },
            modifier = modifier,
        )
    }
}
