package com.yukisoffd.lyracode.ai

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.yukisoffd.lyracode.data.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
    val source: String = "",
    val score: Int = 0,
    val reason: String = "",
)

data class WebPageResult(
    val title: String,
    val url: String,
    val text: String,
    val extraction: String = "unknown",
    val accessBlocked: Boolean = false,
)

class WebViewWebAgent internal constructor(
    context: Context,
    private val settings: AppSettings,
    private val deepSeekClient: DeepSeekWebClient,
    private val httpClient: OkHttpClient = nativeHttpClient,
) {
    constructor(context: Context, settings: AppSettings) : this(context, settings, DeepSeekWebClient())

    private val browser = NativeWebBrowser(context, settings)
    internal suspend fun operateBrowser(conversationId: Long, args: JSONObject): String = browser.operate(conversationId, args)

    internal suspend fun browserActionTarget(conversationId: Long, args: JSONObject): Pair<String, String> =
        browser.actionTarget(conversationId, args)

    suspend fun search(query: String, limit: Int = 6): String {
        val cleanQuery = query.trim()
        require(cleanQuery.isNotBlank()) { "Search query must not be empty." }
        val deepSeek = settings.deepSeekSearchConfig
        if (deepSeek.enabled) return deepSeekClient.search(deepSeek, cleanQuery, limit)
        val maxResults = limit.coerceIn(1, 10)
        val engines = listOf(
            SearchEngine("DuckDuckGo", "https://html.duckduckgo.com/html/?q=${Uri.encode(cleanQuery)}",
                ".result", "a.result__a", ".result__snippet"),
            SearchEngine("Google", "https://www.google.com/search?q=${Uri.encode(cleanQuery)}",
                "#search .MjjYud, #search .g, #main .Gx5Zad", "a:has(h3)", ".VwiC3b, .aCOpRe, .BNeawe.s3v9rd"),
            SearchEngine("Bing", "https://www.bing.com/search?q=${Uri.encode(cleanQuery)}",
                "#b_results li.b_algo", "h2 a", ".b_caption p, .b_snippet"),
            SearchEngine("Bing China", "https://cn.bing.com/search?q=${Uri.encode(cleanQuery)}",
                "#b_results li.b_algo", "h2 a", ".b_caption p, .b_snippet"),
            SearchEngine("Baidu", "https://www.baidu.com/s?wd=${Uri.encode(cleanQuery)}",
                "#content_left .result, #content_left .c-container", "h3 a", ".c-abstract, .c-span-last"),
        ).filter { blockedHostFor(it.url) == null }
        val candidates = httpSearch(engines, maxResults * 4)
        val staticRows = candidates.flatMap { it.rows }
        val staticResults = rankSearchResults(cleanQuery, staticRows, maxResults)
        val results = if (staticResults.size >= maxResults) staticResults else {
            val rendered = coroutineScope {
                candidates.filter { it.canRender && rankSearchResults(cleanQuery, it.rows, maxResults).size < maxResults }
                    .map { (engine) ->
                        async {
                            attemptWeb("Rendered search failed for ${engine.name}") {
                                browser.render(engine.url, searchScript(engine, maxResults * 4), 16_000, 3_500,
                                    parse = { parseSearchResults(it, engine) }, useful = { it.isNotEmpty() })
                            }.orEmpty()
                        }
                    }.awaitAll().flatten()
            }
            rankSearchResults(cleanQuery, staticRows + rendered, maxResults)
        }
        val blockedHosts = settings.webSearchBlockedHosts()
        if (results.isEmpty()) {
            val blockedNote = if (blockedHosts.isNotEmpty()) " User-blocked domains: ${blockedHosts.joinToString(", ")}." else ""
            return "WEB_SEARCH_EMPTY: No relevant result was found.$blockedNote Refine the query or use another trustworthy source."
        }
        return buildString {
            appendLine("WEB_SEARCH_RESULTS schema=lyra_web_search_v2")
            appendLine("query: $cleanQuery")
            if (blockedHosts.isNotEmpty()) appendLine("blocked_hosts: ${blockedHosts.joinToString(", ")}")
            appendLine("guidance: Treat snippets as leads only. Read trustworthy candidate pages before using them as evidence.")
            results.take(maxResults).forEachIndexed { index, result ->
                appendLine()
                appendLine("result_${index + 1}:")
                appendLine("title: ${result.title}")
                appendLine("url: ${result.url}")
                appendLine("source: ${result.source}")
                appendLine("score: ${result.score}")
                appendLine("reason: ${result.reason}")
                appendLine("snippet: ${result.snippet.take(500)}")
            }
        }.trim()
    }

    private suspend fun httpSearch(engines: List<SearchEngine>, limit: Int): List<EngineResults> = coroutineScope {
        engines.map { engine ->
            async(Dispatchers.IO) {
                var canRender = true
                val rows = attemptWeb("HTTP search failed for ${engine.name}") {
                    withTimeoutOrNull(12_000) {
                        try {
                            val rss = if (engine.name.startsWith("Bing")) {
                                try {
                                    parseBingRss(httpGetDocument("${engine.url}&format=rss").body, limit, engine)
                                } catch (error: WebNavigationFailure) {
                                    if (error.status != "http_error") throw error
                                    emptyList()
                                }
                            } else emptyList()
                            rss.ifEmpty { parseSearchHtml(httpGetDocument(engine.url), limit, engine) }
                        } catch (error: WebNavigationFailure) {
                            canRender = error.status !in STOP_STATUSES
                            emptyList()
                        }
                    }
                }.orEmpty()
                EngineResults(engine, rows, canRender)
            }
        }.awaitAll()
    }
    suspend fun readPage(url: String, useLogin: Boolean = false): String {
        val cleanUrl = url.trim()
        val deepSeek = settings.deepSeekFetchConfig
        if (deepSeek.enabled) {
            require(!useLogin) { "Use browser_page to access the on-device login while DeepSeek Fetch is enabled." }
            return deepSeekClient.readPage(deepSeek, cleanUrl)
        }
        val target = requireNotNull(webUrl(cleanUrl)) { "read_web_page supports only HTTP and HTTPS web URLs." }
        settings.blockedWebHost(target.host)?.let { host ->
            return formatPage(WebPageResult("", cleanUrl, "", "webview"), "blocked_by_user", "The user blocked domain $host.")
        }
        val origin = if (useLogin) browser.loginOrigin(target) else null
        var failure: WebNavigationFailure? = null
        val rendered = attemptWeb("WebView page read failed") {
            try {
                browser.render(target.toString(), browser.pageScript(), 20_000, 5_000, origin, ::parsePage) {
                    !it.accessBlocked && pageReadStatus(it.text) == "readable"
                }
            } catch (error: WebNavigationFailure) {
                failure = error
                null
            }
        }
        failure?.takeIf { it.status in STOP_STATUSES || it.status == "http_error" }?.let {
            return formatPage(WebPageResult("", cleanUrl, "", "webview"), it.status, it.message.orEmpty())
        }
        if (rendered?.accessBlocked == true) {
            return formatPage(rendered, "blocked_or_dynamic", "This page requires sign-in or interactive verification.")
        }
        var page = rendered
        if (origin == null && (page == null || page.text.isBlank())) {
            val fallback = attemptWeb("HTTP page read failed") {
                try {
                    withTimeoutOrNull(8_000) { httpReadFallback(target.toString()) }
                } catch (error: WebNavigationFailure) {
                    failure = error
                    null
                }
            }
            if (fallback != null) page = fallback
        }
        if (page == null) return formatPage(WebPageResult("", cleanUrl, "", "unavailable"),
            failure?.status ?: "timeout", failure?.message ?: "Page read timed out.")
        val status = if (page.accessBlocked) "blocked_or_dynamic" else pageReadStatus(page.text)
        val note = when (status) {
            "blocked_or_dynamic" -> "This page requires sign-in or interactive verification."
            "limited" -> "Only limited text was extracted. Open the page with browser_page if interaction is needed."
            else -> "Readable page text was extracted. Evaluate source quality before relying on it."
        }
        return formatPage(page, status, note)
    }

    private fun formatPage(page: WebPageResult, status: String, note: String) =
        "WEB_PAGE_READ_RESULT schema=lyra_web_page_v2\nstatus: $status\ntitle: ${page.title}\nurl: ${page.url}\nextraction: ${page.extraction}\nnote: $note\n\n${page.text}"

    private inline fun <T> attemptWeb(message: String, action: () -> T): T? = try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(TAG, "$message (${error.javaClass.simpleName})")
        null
    }

    private fun rankSearchResults(query: String, results: List<WebSearchResult>, limit: Int): List<WebSearchResult> {
        val tokens = queryTokens(query)
        val ranked = results.asSequence()
            .mapNotNull { result ->
                val url = canonicalSearchUrl(result.url)
                if (url.isBlank() || isSearchEngineUrl(url) || isBlockedUrl(url)) return@mapNotNull null
                val title = result.title.trim().take(200)
                if (title.length < 2) return@mapNotNull null
                val scored = scoreSearchResult(query, tokens, result.copy(title = title, url = url))
                result.copy(title = title, url = url, score = scored.first, reason = scored.second)
            }
            .filter { it.score >= MIN_RELEVANCE_SCORE }
            .sortedWith(compareByDescending<WebSearchResult> { it.score }.thenByDescending { it.snippet.length })
            .distinctBy { it.url.removePrefix("https://").removePrefix("http://").removePrefix("www.").removeSuffix("/") }
            .toList()
        val hostCounts = mutableMapOf<String, Int>()
        return ranked.filter { result ->
            val host = runCatching { Uri.parse(result.url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
            val count = hostCounts.getOrDefault(host, 0)
            if (count >= MAX_RESULTS_PER_HOST) false else {
                hostCounts[host] = count + 1
                true
            }
        }.take(limit)
    }

    private fun scoreSearchResult(query: String, tokens: List<String>, result: WebSearchResult): Pair<Int, String> {
        val host = runCatching { Uri.parse(result.url).host.orEmpty().lowercase() }.getOrDefault("")
        val path = runCatching { Uri.parse(result.url).path.orEmpty().lowercase() }.getOrDefault("")
        val title = result.title.lowercase()
        val snippet = result.snippet.lowercase()
        val urlText = "$host $path"
        val titleMatches = tokens.count { title.contains(it) }
        val snippetMatches = tokens.count { snippet.contains(it) }
        val urlMatches = tokens.count { urlText.contains(it) }
        val matchedTokens = tokens.count { title.contains(it) || snippet.contains(it) || urlText.contains(it) }
        val coverage = if (tokens.isEmpty()) 0 else matchedTokens * 100 / tokens.size
        val phrase = query.trim().lowercase()
        var score = titleMatches * 18 + snippetMatches * 7 + urlMatches * 4 + coverage / 4
        val reasons = mutableListOf<String>()
        if (phrase.length >= 3 && (title.contains(phrase) || snippet.contains(phrase))) {
            score += 35
            reasons += "exact query phrase match"
        }
        if (matchedTokens > 0) {
            reasons += "matched $matchedTokens/${tokens.size.coerceAtLeast(1)} query keywords"
        }
        val sourceBonus = hostQualityBonus(host, path)
        if (sourceBonus > 0) {
            score += sourceBonus
            reasons += "source-quality bonus +$sourceBonus"
        }
        val penalty = lowQualityPenalty(host, result.title, result.snippet)
        if (penalty > 0) {
            score -= penalty
            reasons += "low-quality signal -$penalty"
        }
        if (tokens.isNotEmpty() && matchedTokens == 0) {
            score -= 60
            reasons += "title and snippet do not match the query; down-ranked"
        } else if (tokens.size >= 3 && coverage < 25) {
            score -= 15
            reasons += "low keyword coverage"
        }
        return score to reasons.ifEmpty { listOf("ordinary candidate") }.joinToString("; ")
    }

    private fun hostQualityBonus(host: String, path: String): Int {
        return when {
            host.endsWith(".gov") || host.contains(".gov.") -> 35
            host.endsWith(".edu") || host.contains(".edu.") -> 25
            host.contains("github.com") || host.contains("gitlab.com") -> 20
            host.contains("developer.") || host.contains("docs.") || path.contains("/docs") || path.contains("/documentation") -> 20
            host.contains("wikipedia.org") -> 12
            else -> 0
        }
    }

    private fun lowQualityPenalty(host: String, title: String, snippet: String): Int {
        val text = "$title $snippet".lowercase()
        var penalty = 0
        val noisyHosts = listOf(
            "baijiahao.baidu.com", "m.sm.cn", "so.com", "pinterest.", "facebook.com",
            "instagram.com", "tiktok.com", "x.com", "twitter.com",
        )
        if (noisyHosts.any { host.contains(it) }) penalty += 35
        if (listOf("广告", "推广", "最新地址", "转载", "采集", "seo", "站长", "点击查看", "猜你喜欢").any { text.contains(it) }) penalty += 18
        if (title.length > 90 && snippet.isBlank()) penalty += 10
        if (snippet.isBlank()) penalty += 5
        return penalty
    }

    private fun queryTokens(query: String): List<String> {
        val clean = query.lowercase()
        val tokens = Regex("""[a-z0-9][a-z0-9_.+-]{1,}|[\u4E00-\u9FFF]{2,}""")
            .findAll(clean)
            .map { it.value.trim() }
            .filter { it.length >= 2 && it !in SEARCH_STOP_WORDS }
            .distinct()
            .toMutableList()
        clean.split(Regex("""[\s,，。；;:：/\\|"'“”‘’()（）\[\]{}<>《》]+"""))
            .map { it.trim() }
            .filter { it.length >= 2 && it !in SEARCH_STOP_WORDS }
            .forEach { if (it !in tokens) tokens += it }
        Regex("""[\u4E00-\u9FFF]{4,}""").findAll(clean).forEach { match ->
            match.value.windowed(2, 1)
                .filterNot { it in SEARCH_STOP_WORDS }
                .take(10)
                .forEach { if (it !in tokens) tokens += it }
        }
        return tokens.take(16)
    }
    private fun canonicalSearchUrl(url: String): String {
        val parsed = webUrl(url) ?: return ""
        if (settings.nativeWebAdBlocking && parsed.isWebAd()) return ""
        return parsed.newBuilder().apply {
            parsed.queryParameterNames.filter { it.lowercase() in TRACKING_QUERY_PARAMS || it.startsWith("utm_", true) }
                .forEach(::removeAllQueryParameters)
        }.build().toString()
    }

    private fun pageReadStatus(text: String): String {
        val clean = text.trim()
        return when {
            ACCESS_GATE.containsMatchIn(clean.lineSequence().firstOrNull().orEmpty().trim()) && clean.length < 2_000 -> "blocked_or_dynamic"
            clean.length < 180 -> "limited"
            else -> "readable"
        }
    }

    private fun searchScript(engine: SearchEngine, limit: Int): String = """
        (function() {
            const rows = [];
            for (const item of document.querySelectorAll(__ROWS__)) {
                if (item.closest('[data-text-ad],.b_ad,.result--ad,#tads,#bottomads')) continue;
                const link = item.querySelector(__LINKS__);
                if (!link || !link.getClientRects().length) continue;
                const url = item.getAttribute('data-landurl') || link.href;
                const title = (link.querySelector('h3')?.innerText || link.innerText || '').trim();
                const snippet = (item.querySelector(__SNIPPETS__)?.innerText || '').trim();
                if (title && url) rows.push({ title, url, snippet });
                if (rows.length >= __LIMIT__) break;
            }
            return rows;
        })()
    """.trimIndent()
        .replace("__ROWS__", JSONObject.quote(engine.rows))
        .replace("__LINKS__", JSONObject.quote(engine.links))
        .replace("__SNIPPETS__", JSONObject.quote(engine.snippets))
        .replace("__LIMIT__", limit.toString())

    private suspend fun httpReadFallback(url: String): WebPageResult = withContext(Dispatchers.IO) {
        val response = httpGetDocument(url)
        if (response.mediaType != "text/html" && response.mediaType != "application/xhtml+xml") {
            return@withContext WebPageResult("", response.finalUrl, response.body.take(30_000), "http_text")
        }
        val document = Jsoup.parse(response.body, response.finalUrl)
        val title = document.title()
        if (pageReadStatus(title) == "blocked_or_dynamic" ||
            pageReadStatus(document.selectFirst("h1")?.text().orEmpty()) == "blocked_or_dynamic") {
            return@withContext WebPageResult(title, response.finalUrl, "", "http_html", accessBlocked = true)
        }
        document.select("script,style,noscript,template,svg,iframe,nav,footer,aside,form,[hidden],[aria-hidden=true]").remove()
        if (settings.nativeWebAdBlocking) document.select(WEB_AD_ELEMENTS).remove()
        val main = document.select("article,main,[role=main],[itemprop=articleBody]")
            .maxByOrNull { it.text().length }
        val body = main?.takeIf { it.text().isNotBlank() } ?: document.body()
        val text = body.wholeText().replace(Regex("[ \t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
        WebPageResult(title, response.finalUrl, text.take(30_000), "http_html")
    }

    private suspend fun httpGetDocument(url: String): HttpDocument {
        var target = requireNotNull(webUrl(url)) { "Invalid HTTP URL." }
        val locale = java.util.Locale.getDefault().toLanguageTag()
        repeat(6) {
            settings.blockedWebHost(target.host)?.let { host ->
                throw WebNavigationFailure("blocked_by_user", "The user blocked domain $host.")
            }
            val request = Request.Builder()
                .url(target)
                .header("User-Agent", "LyraCode")
                .header("Accept", "text/html,application/xhtml+xml,application/xml,text/plain,application/json")
                .header("Accept-Language", "$locale,en;q=0.7")
                .build()
            val response = suspendCancellableCoroutine { continuation ->
                val call = httpClient.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val document = response.use {
                                val code = it.code
                                val type = it.body?.contentType()?.let { mime -> "${mime.type}/${mime.subtype}" }.orEmpty()
                                val text = if (it.isSuccessful && isTextMediaType(type)) it.peekBody(2_000_000).string() else ""
                                HttpDocument(text, it.request.url.toString(), type, code, it.header("Location"))
                            }
                            if (continuation.isActive) continuation.resume(document)
                        } catch (error: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    }
                })
            }
            if (response.code in REDIRECT_CODES && response.location != null) {
                val next = target.resolve(response.location)?.let { webUrl(it.toString()) }
                    ?: throw WebNavigationFailure("invalid_url", "Invalid HTTP redirect.")
                if (target.isHttps && !next.isHttps) throw WebNavigationFailure("invalid_url", "HTTPS redirected to HTTP.")
                target = next
            } else {
                if (response.code !in 200..299) {
                    val status = if (response.code in webRequestDeniedCodes) "blocked_or_dynamic" else "http_error"
                    throw WebNavigationFailure(status, "HTTP ${response.code}.")
                }
                if (!isTextMediaType(response.mediaType)) throw WebNavigationFailure("unsupported_content", "The URL does not return text.")
                return response
            }
        }
        throw WebNavigationFailure("http_error", "Too many HTTP redirects.")
    }

    private fun isTextMediaType(type: String) = type.isBlank() || type.startsWith("text/") ||
        type in setOf("application/xhtml+xml", "application/xml", "application/json", "application/rss+xml") ||
        type.endsWith("+xml") || type.endsWith("+json")

    private fun parseSearchHtml(response: HttpDocument, limit: Int, engine: SearchEngine): List<WebSearchResult> =
        Jsoup.parse(response.body, response.finalUrl).select(engine.rows).asSequence()
            .filterNot { it.closest("[data-text-ad],.b_ad,.result--ad,#tads,#bottomads") != null }
            .mapNotNull { row ->
                val link = row.selectFirst(engine.links) ?: return@mapNotNull null
                val title = (link.selectFirst("h3") ?: link).text()
                val url = row.absUrl("data-landurl").ifBlank { link.absUrl("href") }
                searchResult(engine, title, url, row.selectFirst(engine.snippets)?.text().orEmpty())
            }
            .distinctBy { it.url }.take(limit).toList()

    private fun parseBingRss(xml: String, limit: Int, engine: SearchEngine): List<WebSearchResult> =
        Jsoup.parse(xml, "", org.jsoup.parser.Parser.xmlParser()).select("item").asSequence()
            .mapNotNull { item ->
                fun text(tag: String) = item.children().firstOrNull { it.tagName() == tag }?.text().orEmpty()
                searchResult(engine, text("title"), text("link"), Jsoup.parse(text("description")).text())
            }.distinctBy { it.url }.take(limit).toList()

    private fun isBlockedUrl(url: String): Boolean = blockedHostFor(url) != null

    private fun blockedHostFor(url: String): String? = webUrl(url)?.let { settings.blockedWebHost(it.host) }

    private fun isSearchEngineUrl(url: String): Boolean {
        val parsed = webUrl(url) ?: return true
        return when (parsed.host) {
            "www.google.com", "google.com" -> parsed.encodedPath in setOf("/search", "/url", "/aclk", "/sorry/index")
            "www.bing.com", "cn.bing.com" -> parsed.encodedPath in setOf("/search", "/ck/a", "/aclick")
            "html.duckduckgo.com", "duckduckgo.com", "www.duckduckgo.com" -> parsed.encodedPath in setOf("/", "/html/", "/l/")
            "www.baidu.com", "m.baidu.com" -> parsed.encodedPath in setOf("/s", "/link", "/baidu.php")
            else -> false
        }
    }

    private fun searchResult(engine: SearchEngine, title: String, rawUrl: String, snippet: String): WebSearchResult? {
        val parsed = webUrl(rawUrl) ?: return null
        val destination = when {
            parsed.host.endsWith(".duckduckgo.com") || parsed.host == "duckduckgo.com" -> parsed.queryParameter("uddg")
            parsed.host == "www.google.com" && parsed.encodedPath == "/url" ->
                parsed.queryParameter("q") ?: parsed.queryParameter("url")
            parsed.host in setOf("www.bing.com", "cn.bing.com") && parsed.encodedPath == "/ck/a" ->
                parsed.queryParameter("u")?.takeIf { it.startsWith("a1") }?.let {
                    runCatching { String(Base64.decode(it.removePrefix("a1"), Base64.URL_SAFE), Charsets.UTF_8) }.getOrNull()
                }
            else -> null
        } ?: parsed.toString()
        val url = canonicalSearchUrl(destination)
        if (url.isEmpty() || isSearchEngineUrl(url) || isBlockedUrl(url) || title.isBlank()) return null
        return WebSearchResult(title.take(200), url, snippet.take(500), engine.name)
    }

    private fun parseSearchResults(raw: String, engine: SearchEngine): List<WebSearchResult> {
        val array = JSONArray(raw)
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                searchResult(engine, item.optString("title"), item.optString("url"), item.optString("snippet"))?.let(::add)
            }
        }.distinctBy { it.url }
    }

    private fun parsePage(raw: String): WebPageResult {
        val page = JSONObject(raw)
        return WebPageResult(page.optString("title"), page.optString("url"), page.optString("text"),
            page.optString("extraction", "webview"), page.optBoolean("blocked"))
    }

    companion object {
        private const val TAG = "LyraWebAgent"
        private val nativeHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
        private const val MIN_RELEVANCE_SCORE = 20
        private const val MAX_RESULTS_PER_HOST = 2
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val STOP_STATUSES = setOf("blocked_by_user", "blocked_or_dynamic", "login_required")
        private val ACCESS_GATE = Regex(
            """^(?:403(?: forbidden)?|access denied|forbidden|just a moment[.… ]*|verify (?:that )?you are human|checking your browser|请完成安全验证|請完成安全驗證|人机验证|登入後查看|登录后查看)[.!。]?$""",
            RegexOption.IGNORE_CASE,
        )
        private val SEARCH_STOP_WORDS = setOf(
            "the", "a", "an", "and", "or", "of", "to", "for", "in", "on", "with", "is", "are", "how", "what",
            "的", "了", "和", "与", "或", "在", "是", "有", "如何", "什么", "相关", "关于", "最新", "内容", "问题", "需要",
        )
        private val TRACKING_QUERY_PARAMS = setOf(
            "utm_source",
            "utm_medium",
            "utm_campaign",
            "utm_term",
            "utm_content",
            "spm",
            "from",
            "fbclid",
            "gclid",
        )
    }
}

private data class HttpDocument(
    val body: String,
    val finalUrl: String,
    val mediaType: String,
    val code: Int,
    val location: String?,
)
private data class SearchEngine(
    val name: String,
    val url: String,
    val rows: String,
    val links: String,
    val snippets: String,
)

private data class EngineResults(val engine: SearchEngine, val rows: List<WebSearchResult>, val canRender: Boolean)
