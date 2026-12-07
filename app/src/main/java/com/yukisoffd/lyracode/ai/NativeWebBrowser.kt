package com.yukisoffd.lyracode.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.yukisoffd.lyracode.data.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import org.json.JSONObject
import java.util.UUID

internal const val BROWSER_PAGE_TOOL = "browser_page"
internal val browserApprovalActions = setOf("click", "type", "select")

internal class NativeWebBrowser(context: Context, private val settings: AppSettings) {
    private val context = context.applicationContext
    private val script by lazy { context.assets.open("native-web/page.js").bufferedReader().use { it.readText() } }
    private val sessions = LinkedHashMap<Long, Session>()
    private val handler = Handler(Looper.getMainLooper())

    private class Session(val tab: NativeWebTab, val origin: String?) {
        val lock = Mutex()
        val visited = ArrayDeque<String>()
        var token = ""
        var snapshot: JSONObject? = null
        var expiry: Runnable? = null
    }

    suspend fun actionTarget(conversationId: Long, args: JSONObject): Pair<String, String> = withContext(Dispatchers.Main) {
        val session = sessions[conversationId]
        val snapshot = session?.snapshot?.takeIf { session.token == args.optString("snapshot") && session.token.isNotEmpty() }
        checkNotNull(snapshot) { "Take a fresh browser snapshot before operating on an element." }
        val controls = snapshot.getJSONArray("controls")
        val id = args.getInt("element")
        val control = (0 until controls.length()).map(controls::getJSONObject).firstOrNull { it.optInt("id") == id }
        checkNotNull(control) { "Choose an element from the current browser snapshot." }
        val site = webUrl(snapshot.optString("url"))?.webOrigin().orEmpty()
        site to control.optString("label").ifBlank { "${control.optString("tag")} #$id" }
    }

    fun loginOrigin(url: HttpUrl): String {
        val origin = url.webOrigin()
        require(url.isHttps && origin == settings.nativeWebLoginOrigin && supportsWebLogin()) {
            "Open Settings > Web search > Built-in browser and authorize this HTTPS origin first."
        }
        return origin
    }

    fun pageScript(): String = pageScript(JSONObject().put("action", "read"))

    private fun pageScript(args: JSONObject): String =
        "($script)(${args.put("ads", if (settings.nativeWebAdBlocking) WEB_AD_ELEMENTS else "")})"

    suspend fun <T> render(
        url: String,
        evaluation: String,
        timeoutMs: Long,
        renderWaitMs: Long,
        origin: String? = null,
        parse: (String) -> T,
        useful: (T) -> Boolean,
    ): T? = withTimeoutOrNull(timeoutMs) {
        renderSlots.withPermit {
            withContext(Dispatchers.Main) {
                val tab = NativeWebTab(context, settings, origin)
                try {
                    tab.navigate(url)
                    tab.sample(evaluation, renderWaitMs, parse, useful)
                } finally {
                    tab.close()
                }
            }
        }
    }

    suspend fun operate(conversationId: Long, args: JSONObject): String = withContext(Dispatchers.Main) {
        val action = args.getString("action")
        if (action == "close") {
            sessions[conversationId]?.let { session ->
                session.lock.withLock { close(conversationId, session) }
            }
            return@withContext JSONObject().put("status", "closed").toString()
        }
        val session = sessionFor(conversationId, action, args)
        session.lock.withLock {
            session.expiry?.let(handler::removeCallbacks)
            try {
                check(session.origin == null || session.origin == settings.nativeWebLoginOrigin) {
                    "The user revoked access to this browser sign-in. Open a new tab."
                }
                val timeout = if (action == "open" || action == "back") 20_000L else 12_000L
                withTimeoutOrNull(timeout) { perform(session, action, args) }
                    ?: throw WebNavigationFailure("timeout", "Page operation timed out.")
            } catch (error: WebNavigationFailure) {
                JSONObject().put("status", error.status).put("message", error.message).toString()
            } finally {
                if (session.tab.closed || (session.origin != null && session.origin != settings.nativeWebLoginOrigin)) {
                    close(conversationId, session)
                } else {
                    val expire = Runnable { if (!session.lock.isLocked) close(conversationId, session) }
                    session.expiry = expire
                    handler.postDelayed(expire, 120_000)
                }
            }
        }
    }

    private fun sessionFor(id: Long, action: String, args: JSONObject): Session {
        var session = sessions[id]?.takeUnless { it.tab.closed }
        if (action == "open") {
            val url = requireNotNull(webUrl(args.getString("url"))) { "Enter a valid HTTP or HTTPS URL." }
            val origin = if (args.optBoolean("use_login")) loginOrigin(url) else null
            if (session?.origin != origin || session == null) {
                sessions[id]?.let {
                    check(!it.lock.isLocked) { "This browser tab is busy. Retry after the current operation." }
                    close(id, it)
                }
                if (sessions.size >= 3) {
                    val idle = sessions.entries.firstOrNull { !it.value.lock.isLocked }
                        ?: error("All browser tabs are busy.")
                    close(idle.key, idle.value)
                }
                session = Session(NativeWebTab(context, settings, origin), origin)
                sessions[id] = session
            }
        }
        return checkNotNull(session) { "Open a browser page first. Idle tabs are closed after two minutes." }
    }

    private suspend fun perform(session: Session, action: String, args: JSONObject): String {
        val tab = session.tab
        val currentIsRecorded = session.visited.lastOrNull() == tab.currentUrl
        when (action) {
            "open" -> tab.navigate(args.getString("url"))
            "back" -> {
                val index = session.visited.lastIndex - if (currentIsRecorded) 1 else 0
                val previous = checkNotNull(session.visited.getOrNull(index)) { "No previous browser page." }
                tab.back(previous)
            }
            "snapshot" -> Unit
            "scroll" -> runAction(tab, JSONObject().put("action", action)
                .put("pixels", args.optInt("pixels", 650).coerceIn(-3_000, 3_000)))
            in browserApprovalActions -> {
                val token = args.getString("snapshot")
                require(token == session.token && token.isNotEmpty()) { "Take a fresh browser snapshot." }
                session.token = ""
                val input = JSONObject().put("action", action).put("token", token)
                    .put("element", args.getInt("element"))
                if (action == "type") input.put("text", args.getString("text").also {
                    require(it.length <= 4_000) { "Browser text is limited to 4,000 characters." }
                })
                if (action == "select") input.put("option", args.getInt("option"))
                runAction(tab, input)
            }
            else -> error("Unknown browser action: $action.")
        }
        session.token = ""
        if (action != "snapshot") delay(550)
        val token = UUID.randomUUID().toString()
        val evaluation = pageScript(JSONObject().put("action", "snapshot").put("token", token))
        val result = if (action == "open" || action == "back") {
            JSONObject(tab.sample(evaluation, 3_500, { it }) {
                val page = JSONObject(it)
                !page.optBoolean("blocked") && (page.optString("text").length >= 80 ||
                    (page.optJSONArray("controls")?.length() ?: 0) > 0)
            })
        } else {
            JSONObject(tab.evaluateWhenReady(evaluation))
        }
        if (result.optBoolean("blocked")) {
            return result.put("status", "blocked_or_dynamic")
                .put("message", "This page requires a person to complete verification or sign in.").toString()
        }
        val url = result.getString("url")
        if (action == "back") {
            if (currentIsRecorded) session.visited.removeLast()
            if (session.visited.lastOrNull() != url) session.visited.removeLastOrNull()
        }
        if (session.visited.lastOrNull() != url) {
            if (session.visited.size == 64) session.visited.removeFirst()
            session.visited.addLast(url)
        }
        session.token = token
        session.snapshot = result
        return result.put("status", "ready").put("snapshot", token).toString()
    }

    private suspend fun runAction(tab: NativeWebTab, args: JSONObject) {
        val result = JSONObject(tab.evaluateWhenReady(pageScript(args), retryIfNavigated = false))
        check(result.optBoolean("ok")) { result.optString("error", "Browser action was interrupted.") }
    }

    private fun close(id: Long, session: Session) {
        if (sessions[id] !== session) return
        sessions.remove(id)
        session.expiry?.let(handler::removeCallbacks)
        session.tab.close()
    }

    private companion object {
        val renderSlots = Semaphore(3)
    }
}
