package com.yukisoffd.lyracode.filemanager

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.widgets.readPreviewHtml
import java.io.File

private val previewHeaders = mapOf(
    "Cache-Control" to "no-store",
    "Referrer-Policy" to "no-referrer",
    "X-Content-Type-Options" to "nosniff",
    "Content-Security-Policy" to "default-src 'none'; img-src 'self' https: data:; " +
        "media-src 'self' https: data:; style-src 'self' 'unsafe-inline'; font-src 'self' data:; " +
        "base-uri 'none'; form-action 'none'",
)

private fun Uri.isPreviewUrl() = scheme == "https" && encodedAuthority == MARKDOWN_PREVIEW_HOST

private fun previewMime(file: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"

private fun htmlResponse(body: String, dark: Boolean): WebResourceResponse {
    val scheme = if (dark) "dark" else "light"
    val page = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width">
        <style>:root{color-scheme:$scheme}body{font:1rem/1.5 sans-serif;margin:16px;overflow-wrap:anywhere}
        img,video{max-width:100%}pre{overflow-x:auto}table{border-collapse:collapse}
        td,th{padding:.4em;border:1px solid #8888}</style>
        $body"""
    return WebResourceResponse("text/html", "UTF-8", 200, "OK", previewHeaders, page.byteInputStream())
}

internal fun markdownFileWebView(
    context: Context,
    document: MarkdownFileDocument,
    dark: Boolean,
    openUri: (String) -> Unit,
): WebView = WebView(context).apply {
    settings.javaScriptEnabled = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val uri = request.url
            if (!uri.isPreviewUrl()) return null
            return runCatching {
                if (request.isForMainFrame && uri.path == document.pageUri.path) {
                    return@runCatching htmlResponse(requireNotNull(document.html), dark)
                }
                val file = document.resolve(uri.path.orEmpty()) ?: return@runCatching null
                if (request.isForMainFrame && previewLanguageFor(file) == "markdown") {
                    val source = file.inputStream().readPreviewHtml()
                    htmlResponse(requireNotNull(markdownFileHtml(source, requireHtml = false)), dark)
                } else {
                    WebResourceResponse(previewMime(file), null, 200, "OK", previewHeaders, file.inputStream())
                }
            }.getOrNull() ?: WebResourceResponse("text/plain", "UTF-8", 404, "Not found", emptyMap(), null)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame || !request.hasGesture()) return true
            val uri = request.url
            if (uri.isPreviewUrl()) {
                if (uri.path == document.pageUri.path) return false
                val file = runCatching { document.resolve(uri.path.orEmpty()) }.getOrNull()
                if (file == null) {
                    Toast.makeText(context, R.string.file_open_failed, Toast.LENGTH_SHORT).show()
                    return true
                }
                if (previewLanguageFor(file) == "markdown") return false
                openExternalFile(context, file)
            } else if (uri.scheme in setOf("http", "https", "mailto", "tel")) {
                runCatching { openUri(uri.toString()) }.onFailure {
                    Toast.makeText(context, R.string.file_open_failed, Toast.LENGTH_SHORT).show()
                }
            }
            return true
        }
    }
    loadUrl(document.pageUri.toASCIIString())
}
