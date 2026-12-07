package com.yukisoffd.lyracode

import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import com.yukisoffd.lyracode.ai.DeepSeekWebClient
import com.yukisoffd.lyracode.ai.NativeWebBrowser
import com.yukisoffd.lyracode.ai.NativeWebTab
import com.yukisoffd.lyracode.ai.WebViewWebAgent
import com.yukisoffd.lyracode.ai.supportsWebLogin
import com.yukisoffd.lyracode.ai.webUrl
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.DeepSeekWebConfig
import com.yukisoffd.lyracode.webaccess.WebAccessHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.coroutines.resume

class NativeWebInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var settings: AppSettings
    private lateinit var restore: () -> Unit

    @Before fun setUp() {
        settings = AppSettings(context)
        val search = settings.deepSeekSearchConfig
        val fetch = settings.deepSeekFetchConfig
        val blacklist = settings.webSearchBlacklistText
        val ads = settings.nativeWebAdBlocking
        val origin = settings.nativeWebLoginOrigin
        restore = {
            settings.deepSeekSearchConfig = search
            settings.deepSeekFetchConfig = fetch
            settings.webSearchBlacklistText = blacklist
            settings.nativeWebAdBlocking = ads
            settings.nativeWebLoginOrigin = origin
        }
        settings.deepSeekSearchConfig = DeepSeekWebConfig()
        settings.deepSeekFetchConfig = DeepSeekWebConfig()
        settings.webSearchBlacklistText = ""
        settings.nativeWebAdBlocking = true
        settings.nativeWebLoginOrigin = ""
    }

    @After fun tearDown() = restore()

    @Test fun searchKeepsOrganicResultsAndCanonicalizesWithoutBreakingUrls() = runBlocking {
        settings.webSearchBlacklistText = "*.blocked.test"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.host) {
                "html.duckduckgo.com" -> """
                    <div class="result result--ad"><a class="result__a" href="https://paid.test/">Lyra Search Guide</a></div>
                    <div class="result"><a class="result__a" href="https://news.blocked.test/">Lyra Search Guide</a></div>
                    <div class="result"><a class="result__a" href="https://docs.example.test:8443/docs/a%2Fb?x=1&amp;x=2&amp;utm_source=example#/guide">Lyra Search Guide</a>
                    <span class="result__snippet">Lyra search guide for native browser settings.</span></div>
                """
                "www.bing.com" -> """
                    <rss><channel><item><title>Lyra Search Reference</title><link>https://reference.example.test/docs/</link>
                    <description>Lyra search reference and documentation.</description></item></channel></rss>
                """
                else -> ""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val result = WebViewWebAgent(context, settings, DeepSeekWebClient(), http).search("Lyra Search", 2)
        assertTrue(result, result.contains("https://docs.example.test:8443/docs/a%2Fb?x=1&x=2#/guide"))
        assertTrue(result, result.contains("source: Bing"))
        assertTrue(result, result.contains("source: DuckDuckGo"))
        assertFalse(result, result.contains("utm_source"))
        assertFalse(result, result.contains("https://paid.test/"))
        assertFalse(result, result.contains("https://news.blocked.test/"))
    }

    @Test fun fetchWaitsForDelayedJsAndRespectsAdsBlacklistAndRateLimit() = runBlocking {
        Fixture().use { site ->
            val agent = WebViewWebAgent(context, settings)
            val page = agent.readPage(site.url("/dynamic"))
            assertTrue(page, page.contains("DYNAMIC_ARTICLE_READY"))
            assertTrue(page, page.contains("webview_visible_dom"))
            assertFalse(page, page.contains("AD_PLACEHOLDER"))
            assertFalse(page, page.contains("HIDDEN_CONTENT"))
            settings.webSearchBlacklistText = "127.0.0.1"
            val blocked = agent.readPage(site.url("/redirect", "localhost"))
            assertTrue(blocked, blocked.contains("status: blocked_by_user"))
            assertFalse(site.requests.contains("/blocked"))
            settings.webSearchBlacklistText = ""
            val limited = agent.readPage(site.url("/rate-limit"))
            assertTrue(limited, limited.contains("status: blocked_or_dynamic"))
            assertEquals(1, site.requests.count { it == "/rate-limit" })
        }
    }

    @Test fun browserUsesSnapshotElementsAcrossActionsAndPages() = runBlocking {
        Fixture().use { site ->
            val agent = WebViewWebAgent(context, settings)
            suspend fun call(action: String, arguments: JSONObject = JSONObject()) =
                JSONObject(agent.operateBrowser(12, arguments.put("action", action)))
            fun target(page: JSONObject, label: String): JSONObject {
                val controls = page.getJSONArray("controls")
                val id = (0 until controls.length()).map(controls::getJSONObject)
                    .first { it.getString("label") == label }.getInt("id")
                return JSONObject().put("snapshot", page.getString("snapshot")).put("element", id)
            }
            try {
                val start = call("open", JSONObject().put("url", site.url("/browser")))
                assertEquals(start.toString(), "ready", start.getString("status"))
                assertFalse(start.toString().contains("Secret password"))
                val field = target(start, "Name").put("text", "Lyra")
                assertEquals(site.url("") to "Name", agent.browserActionTarget(12, field))
                val typed = call("type", field)
                assertTrue(typed.toString(), typed.getString("text").contains("typed Lyra"))
                assertTrue(runCatching { call("type", field) }.isFailure)
                val option = call("select", target(typed, "Choice").put("option", 1))
                assertTrue(option.toString(), option.getString("text").contains("selected second"))
                val scrolled = call("scroll", JSONObject().put("pixels", 900))
                assertTrue(scrolled.toString(), scrolled.getString("text").contains("scrolled page"))
                val next = call("click", target(scrolled, "Next page"))
                assertEquals(next.toString(), site.url("/next"), next.getString("url"))
                val previous = call("back")
                assertEquals(previous.toString(), site.url("/browser"), previous.optString("url"))
                assertTrue(runCatching { agent.operateBrowser(13, JSONObject().put("action", "snapshot")) }.isFailure)
            } finally {
                call("close")
            }
            Unit
        }
    }

    @Test fun accountProfileIsOptInAndIsolatesCookies() = runBlocking {
        withContext(Dispatchers.Main) {
            val origin = "https://native-web-fixture.test"
            val browser = NativeWebBrowser(context, settings)
            val url = checkNotNull(webUrl(origin))
            assertTrue(runCatching { browser.loginOrigin(url) }.isFailure)
            settings.nativeWebLoginOrigin = origin
            if (!supportsWebLogin()) {
                assertTrue(runCatching { browser.loginOrigin(url) }.isFailure)
                return@withContext
            }
            assertEquals(origin, browser.loginOrigin(url))
            assertTrue(runCatching { browser.loginOrigin(checkNotNull(webUrl("$origin:8443"))) }.isFailure)
            val login = NativeWebTab(context, settings, origin, manualLogin = true)
            val public = NativeWebTab(context, settings)
            val reuse = NativeWebTab(context, settings, origin)
            try {
                val jar = WebViewCompat.getProfile(login.view).cookieManager
                val key = "session_" + UUID.randomUUID().toString().replace("-", "")
                val stored = suspendCancellableCoroutine { continuation ->
                    jar.setCookie(origin, "$key=signed-in; Secure") {
                        if (continuation.isActive) continuation.resume(it)
                    }
                }
                assertTrue(stored)
                assertTrue(WebViewCompat.getProfile(reuse.view).cookieManager.getCookie(origin).orEmpty().contains(key))
                assertFalse(WebViewCompat.getProfile(public.view).cookieManager.getCookie(origin).orEmpty().contains(key))
                jar.setCookie(origin, "$key=; Max-Age=0; Secure")
            } finally {
                reuse.close()
                public.close()
                login.close()
            }
        }
    }

    private class Fixture : AutoCloseable {
        private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<String>()
        fun url(path: String, host: String = "127.0.0.1") = "http://$host:" + server.localPort + path

        private val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val connection = try { server.accept() } catch (_: IOException) { break }
                runCatching {
                    connection.use { socket ->
                        socket.soTimeout = 3_000
                        val path = WebAccessHttp.readRequest(socket.getInputStream().buffered()).path
                        requests.add(path)
                        val (status, headers, html) = when (path) {
                            "/dynamic" -> Triple("200 OK", "", """
                                <article>Loading…</article><script>setTimeout(() => {
                                    document.querySelector('article').innerHTML =
                                        '<h1>DYNAMIC_ARTICLE_READY</h1><p>' + 'Rendered content. '.repeat(30) +
                                        '</p><div class="ads">AD_PLACEHOLDER</div><p style="display:none">HIDDEN_CONTENT</p>';
                                }, 1700);</script>
                            """)
                            "/redirect" -> Triple("302 Found", "Location: ${url("/blocked")}\r\n", "")
                            "/rate-limit" -> Triple("429 Too Many Requests", "Retry-After: 60\r\n", "Please wait")
                            "/browser" -> Triple("200 OK", "", """
                                <h1>Fixture browser</h1><p id="log">Waiting</p>
                                <input aria-label="Name" oninput="document.querySelector('#log').textContent='typed '+this.value">
                                <input type="password" placeholder="Secret password">
                                <select aria-label="Choice" onchange="document.querySelector('#log').textContent='selected '+this.value">
                                <option value="first">First</option><option value="second">Second</option></select>
                                <a href="/next">Next page</a>
                                <div style="height: 4500px"></div>
                                <script>addEventListener('scroll', () => {
                                    if (scrollY > 0) document.querySelector('#log').textContent='scrolled page';
                                });</script>
                            """)
                            else -> Triple("200 OK", "", "<h1>Second document</h1><a href=\"/browser\">Back link</a>")
                        }
                        val bytes = "<!doctype html><html><body>$html</body></html>".toByteArray()
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 $status\r\n${headers}Content-Type: text/html; charset=utf-8\r\n" +
                                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }

        override fun close() {
            server.close()
            worker.join(2_000)
        }
    }
}
