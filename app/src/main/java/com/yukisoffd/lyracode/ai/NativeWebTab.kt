package com.yukisoffd.lyracode.ai

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.yukisoffd.lyracode.data.AppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.coroutines.resume

internal fun webUrl(value: String): HttpUrl? = value.trim().toHttpUrlOrNull()
    ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }

internal fun HttpUrl.webOrigin(): String = newBuilder().encodedPath("/")
    .query(null).fragment(null).build().toString().removeSuffix("/")

internal fun AppSettings.blockedWebHost(host: String): String? {
    val normalized = host.trimEnd('.').removeSurrounding("[", "]")
    return webSearchBlockedHosts().firstOrNull { rule ->
        if (rule.startsWith("*.")) normalized.endsWith(rule.removePrefix("*"))
        else normalized == rule.removeSurrounding("[", "]")
    }
}

internal fun supportsWebLogin(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

private fun loginProfile(origin: String) = "lyra_web_" + origin.encodeUtf8().sha256().hex()

internal val webRequestDeniedCodes = setOf(401, 403, 429, 451, 503)
internal const val WEB_AD_ELEMENTS =
    ".ad, .ads, .advertisement, .adsbygoogle, [data-ad-slot], [data-ad-client], [data-ad-unit], [data-ad], " +
        "iframe[src*='doubleclick.net'], iframe[src*='googlesyndication.com']"
private val adHosts = setOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adnxs.com",
    "adsrvr.org", "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
)

internal fun HttpUrl.isWebAd(): Boolean = host.trimEnd('.').let { name ->
    adHosts.any { name == it || name.endsWith(".$it") } ||
        (name in setOf("www.google.com", "google.com") && encodedPath == "/aclk") ||
        (name in setOf("www.bing.com", "cn.bing.com") && encodedPath.startsWith("/aclick"))
}

internal class WebNavigationFailure(val status: String, message: String) : IOException(message)

/** A main-thread WebView with a fixed browsing profile and navigation policy. */
internal class NativeWebTab @SuppressLint("SetJavaScriptEnabled") constructor(
    context: Context,
    private val settings: AppSettings,
    private val loginOrigin: String? = null,
    private val manualLogin: Boolean = false,
    private val onLocation: (String) -> Unit = {},
    private val onFailure: (String) -> Unit = {},
) {
    val view = WebView(context)
    var closed = false
        private set
    private var generation = 0
    private var ready = false
    private var backTarget: String? = null
    private var failure: WebNavigationFailure? = null
    val currentUrl: String get() = if (closed) "" else view.url.orEmpty()

    init {
        try {
            val cookies = when {
                supportsWebLogin() -> {
                    WebViewCompat.setProfile(view, loginOrigin?.let(::loginProfile) ?: "lyra_web_public")
                    WebViewCompat.getProfile(view).cookieManager
                }
                loginOrigin == null -> CookieManager.getInstance()
                else -> error("Update Android System WebView to use isolated sign-in.")
            }
            cookies.setAcceptThirdPartyCookies(view, false)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = false
            }
            view.webViewClient = client()
            if (!manualLogin) {
                val width = context.resources.displayMetrics.widthPixels.coerceAtLeast(480)
                val height = context.resources.displayMetrics.heightPixels.coerceAtLeast(720)
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                view.layout(0, 0, width, height)
            }
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    fun navigate(url: String) {
        navigationFailure(url)?.let { throw it }
        backTarget = null
        startNavigation()
        view.loadUrl(checkNotNull(webUrl(url)).toString())
    }

    fun back(url: String) {
        check(!closed) { "Browser tab closed." }
        navigationFailure(url)?.let { throw it }
        val history = view.copyBackForwardList()
        if (view.canGoBack() && history.currentIndex > 0 &&
            history.getItemAtIndex(history.currentIndex - 1).url == url) {
            startNavigation()
            backTarget = url
            view.goBackOrForward(-1)
        } else {
            // Chromium can omit a scripted navigation from its Back action.
            navigate(url)
        }
    }

    private fun startNavigation() {
        check(!closed) { "Browser tab closed." }
        generation++
        ready = false
        failure = null
    }

    private fun navigationFailure(url: String): WebNavigationFailure? {
        val target = webUrl(url)
            ?: return WebNavigationFailure("invalid_url", "Only HTTP and HTTPS web URLs are supported.")
        settings.blockedWebHost(target.host)?.let {
            return WebNavigationFailure("blocked_by_user", "The user blocked domain $it.")
        }
        if (loginOrigin != null && (!target.isHttps || (!manualLogin &&
                (target.webOrigin() != loginOrigin || settings.nativeWebLoginOrigin != loginOrigin)))) {
            return WebNavigationFailure("login_required", "Sign-in is scoped to the HTTPS origin authorized in Web search settings.")
        }
        return null
    }

    private fun client() = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return webUrl(request.url.toString()) == null
            val denied = navigationFailure(request.url.toString()) ?: return false
            fail(denied)
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = webUrl(request.url.toString()) ?: return null
            if ((request.isForMainFrame && navigationFailure(url.toString()) != null) ||
                settings.blockedWebHost(url.host) != null ||
                (!request.isForMainFrame && settings.nativeWebAdBlocking && url.isWebAd())) {
                return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(byteArrayOf()))
            }
            return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            if (closed) return
            startNavigation()
            navigationFailure(url)?.let {
                view.stopLoading()
                fail(it)
            }
            onLocation(url)
        }

        override fun onPageCommitVisible(view: WebView, url: String) = markReady(url)

        override fun onPageFinished(view: WebView, url: String) = markReady(url)

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            // A same-document history change does not invoke onPageFinished.
            if (url == backTarget) markReady(url)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (closed || !request.isForMainFrame) return
            val status = if (response.statusCode in webRequestDeniedCodes) "blocked_or_dynamic" else "http_error"
            fail(navigationFailure(request.url.toString()) ?: WebNavigationFailure(status, "HTTP ${response.statusCode}."))
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!closed && request.isForMainFrame && failure == null) {
                fail(WebNavigationFailure("network_error", error.description.toString()))
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            fail(WebNavigationFailure("renderer_error", "The WebView renderer stopped. Open the page again."))
            close()
            return true
        }
    }

    private fun fail(error: WebNavigationFailure) {
        failure = error
        onFailure(error.message.orEmpty())
    }

    private fun markReady(url: String) {
        if (url == currentUrl && failure == null) {
            backTarget = null
            if (!ready && manualLogin && settings.nativeWebAdBlocking) {
                view.evaluateJavascript(
                    """(() => { const style = document.createElement('style');
                        style.textContent = ${JSONObject.quote("$WEB_AD_ELEMENTS { display: none !important; }")};
                        document.head?.append(style); })()""",
                    null,
                )
            }
            ready = true
            onLocation(url)
        }
    }

    suspend fun evaluateWhenReady(script: String, retryIfNavigated: Boolean = true): String {
        while (true) {
            failure?.let { throw it }
            check(!closed) { "Browser tab closed." }
            if (ready) {
                navigationFailure(currentUrl)?.let { throw it }
                val document = generation
                val result = suspendCancellableCoroutine<String> { continuation ->
                    view.evaluateJavascript(script) { value ->
                        if (continuation.isActive) continuation.resume(value.orEmpty())
                    }
                }
                failure?.let { throw it }
                if (!retryIfNavigated) return result
                if (generation == document && ready) {
                    navigationFailure(currentUrl)?.let { throw it }
                    return result
                }
            }
            delay(120)
        }
    }

    /** Keep polling on delayed JS output and stop once a useful sample has stabilized. */
    suspend fun <T> sample(
        script: String,
        maxWaitMs: Long,
        parse: (String) -> T,
        useful: (T) -> Boolean,
    ): T {
        var started = 0L
        var previous: T? = null
        var document = -1
        while (true) {
            val result = parse(evaluateWhenReady(script))
            val now = SystemClock.elapsedRealtime()
            if (started == 0L || generation != document) started = now
            val waited = now - started
            if (waited >= maxWaitMs || (waited >= 1_350 && document == generation && result == previous && useful(result))) {
                return result
            }
            previous = result
            document = generation
            delay(350)
        }
    }

    fun close() {
        if (closed) return
        closed = true
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }
}
