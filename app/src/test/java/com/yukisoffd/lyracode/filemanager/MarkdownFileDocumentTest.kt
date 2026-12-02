package com.yukisoffd.lyracode.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MarkdownFileDocumentTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun rendersHtmlLayoutAndMarkdownInTheSameDocument() {
        val source = """
            <details open><summary>Gallery</summary>

            | **Cover** |
            | --- |
            | <img src="art/cover.png" width="140"> |

            </details>

            ```html
            <b>example</b>
            ```
        """.trimIndent()
        val html = requireNotNull(markdownFileHtml(source.replace("\n", "\r\n")))
        assertTrue(html.contains("<details open><summary>Gallery</summary>"))
        assertTrue(html.contains("<td><img src=\"art/cover.png\" width=\"140\"></td>"))
        assertTrue(html.contains("<strong>Cover</strong>"))
        assertTrue(html.contains("&lt;b&gt;example&lt;/b&gt;"))
    }

    @Test fun literalMarkupAndAutolinksKeepTheRichMarkdownRenderer() {
        assertNull(markdownFileHtml("Use `<img>` or <https://example.org>.\n\n~~~html\n<p>hi</p>\n~~~"))
    }

    @Test fun resolvesEncodedPathsRelativeToOriginalFileWithinItsRoot() {
        val project = temporary.newFolder("project")
        val docs = File(project, "笔记").apply { mkdir() }
        val art = File(project, "cover #1.png").apply { createNewFile() }
        val page = MarkdownFileDocument(File(docs, "新 文档.md"), "<p>unsaved</p>", listOf(project))
        assertEquals("/笔记/新 文档.md", page.pageUri.path)
        assertEquals(art.canonicalFile, page.resolve(page.pageUri.resolve("../cover%20%231.png?v=2").path))
        temporary.newFile("outside.png")
        assertNull(page.resolve("/../outside.png"))
    }
}
