package com.example.ui.components

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap

/**
 * Shared safety helpers for embedded Chromium [WebView] instances hosted inside Compose [AndroidView]:
 * - Detaches dead/closing WebViews cleanly and defers `destroy()` to the main looper so destruction
 *   never runs synchronously inside a `WebViewClient` callback, `evaluateJavascript`, or Compose layout pass.
 * - Elevates foreground renderer priority (`RENDERER_PRIORITY_IMPORTANT`) on API 26+ to reduce OS kills.
 * - Enables software-layer compatibility in emulated/cloud environments lacking `/dev/dri/renderD*`
 *   GPU render nodes and minimizes unused WebView subsystems (`allowFileAccess`, `databaseEnabled`, etc.).
 */
object WebViewLifecycleSupport {
    private val mainHandler by lazy(LazyThreadSafetyMode.NONE) {
        Handler(Looper.getMainLooper())
    }

    private val destroyedViews: MutableSet<WebView> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    internal fun isEmulatorDeviceProperties(
        fingerprint: String,
        hardware: String,
        product: String,
        model: String,
        brand: String,
        device: String,
    ): Boolean {
        val fp = fingerprint.lowercase(Locale.US)
        val hw = hardware.lowercase(Locale.US)
        val pr = product.lowercase(Locale.US)
        val md = model.lowercase(Locale.US)
        val br = brand.lowercase(Locale.US)
        val dv = device.lowercase(Locale.US)

        return fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            hw.contains("goldfish") ||
            hw.contains("ranchu") ||
            hw.contains("cutf") ||
            hw.contains("vsoc") ||
            hw.contains("qemu") ||
            hw.contains("virtio") ||
            pr.startsWith("cf_") ||
            pr.contains("sdk_gphone") ||
            pr.contains("emulator") ||
            pr.contains("simulator") ||
            pr.contains("vbox") ||
            pr.contains("aosp_cf") ||
            pr.contains("cuttlefish") ||
            pr.contains("gce") ||
            dv.startsWith("cf_") ||
            dv.contains("emu64") ||
            dv.contains("vsoc") ||
            dv.contains("cuttlefish") ||
            md.contains("emulator") ||
            md.contains("cuttlefish") ||
            md.contains("android sdk built for") ||
            (br.startsWith("generic") && dv.startsWith("generic"))
    }

    fun shouldPreferSoftwareWebViewLayer(): Boolean = isEmulatorDeviceProperties(
        fingerprint = Build.FINGERPRINT.orEmpty(),
        hardware = Build.HARDWARE.orEmpty(),
        product = Build.PRODUCT.orEmpty(),
        model = Build.MODEL.orEmpty(),
        brand = Build.BRAND.orEmpty(),
        device = Build.DEVICE.orEmpty(),
    )

    fun configureStability(webView: WebView, useSoftwareLayer: Boolean) {
        if (useSoftwareLayer) {
            webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            }
        }
        @Suppress("DEPRECATION")
        webView.settings.apply {
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            databaseEnabled = false
            setGeolocationEnabled(false)
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                offscreenPreRaster = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = false
            }
        }
    }

    fun postOnMain(action: () -> Unit) {
        mainHandler.post(action)
    }

    fun isWebViewDestroyed(webView: WebView?): Boolean =
        webView == null || destroyedViews.contains(webView)

    fun destroyWebViewSafely(webView: WebView?) {
        if (webView == null) return
        if (!destroyedViews.add(webView)) return
        runCatching {
            webView.stopLoading()
            webView.onPause()
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.removeAllViews()
        }
        mainHandler.post {
            runCatching {
                webView.destroy()
            }
        }
    }
}
