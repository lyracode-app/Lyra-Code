package com.yukisoffd.lyracode.filemanager

import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MarkdownFilePreviewInstrumentedTest {
    @Test fun rendersEditorSnapshotWithRelativeStylesheetAndImage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "markdown-test").toFile()
        var view: WebView? = null
        try {
            val file = File(root, "docs/笔记 1.md")
            file.parentFile!!.mkdirs()
            file.writeText("Saved version")
            File(root, "layout.css").writeText(".gallery { text-align: center }")
            val image = Bitmap.createBitmap(7, 3, Bitmap.Config.ARGB_8888)
            File(root, "图 1.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
            val document = MarkdownFileDocument(file, """
                <link rel="stylesheet" href="../layout.css">
                <p class="gallery"><img src="../图%201.png"><a href="next.md">Next</a></p>

                **Editor snapshot**
            """.trimIndent(), listOf(root))
            val loaded = CountDownLatch(1)
            instrumentation.runOnMainSync {
                view = markdownFileWebView(context, document, false) {}
                assertFalse(view!!.settings.javaScriptEnabled)
                assertFalse(view!!.settings.allowFileAccess)
                view!!.webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView, newProgress: Int) {
                        if (newProgress == 100) loaded.countDown()
                    }
                }
            }
            assertTrue("Page and its resources loaded", loaded.await(20, TimeUnit.SECONDS))
            val inspected = CountDownLatch(1)
            var result: String? = null
            instrumentation.runOnMainSync {
                // Enable the test's DOM inspection only after the production page has loaded.
                view!!.settings.javaScriptEnabled = true
                view!!.evaluateJavascript("""
                    [document.querySelector('strong')?.textContent, document.images[0]?.naturalWidth,
                     getComputedStyle(document.querySelector('.gallery')).textAlign,
                     document.querySelector('a')?.pathname]
                """.trimIndent()) { result = it; inspected.countDown() }
            }
            assertTrue(inspected.await(5, TimeUnit.SECONDS))
            assertEquals("""["Editor snapshot",7,"center","/docs/next.md"]""", result)
        } finally {
            instrumentation.runOnMainSync { view?.destroy() }
            root.deleteRecursively()
        }
    }
}
