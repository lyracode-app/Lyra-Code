package com.yukisoffd.lyracode.filemanager

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser
import java.io.File
import java.io.IOException
import java.net.URI

private val fileMarkdownFlavour = GFMFlavourDescriptor(makeHttpsAutoLinks = true, useSafeLinks = true)
internal const val MARKDOWN_PREVIEW_HOST = "markdown-preview.invalid"

internal fun markdownFileHtml(source: String, requireHtml: Boolean = true): String? {
    if (requireHtml && '<' !in source) return null
    val normalized = source.replace("\r\n", "\n").replace('\r', '\n')
    val tree = MarkdownParser(fileMarkdownFlavour).buildMarkdownTreeFromString(normalized)
    if (requireHtml && !tree.hasHtml()) return null
    return HtmlGenerator(normalized, tree, fileMarkdownFlavour).generateHtml()
}

private fun ASTNode.hasHtml(): Boolean = when (type) {
    MarkdownElementTypes.HTML_BLOCK, MarkdownTokenTypes.HTML_TAG -> true
    MarkdownElementTypes.CODE_SPAN, MarkdownElementTypes.CODE_BLOCK, MarkdownElementTypes.CODE_FENCE -> false
    else -> children.any { it.hasHtml() }
}

private fun File.previewDirectory(): File = try {
    canonicalFile
} catch (_: IOException) {
    // A privileged file may have been opened from a readable copy. Keep its original base URL.
    absoluteFile.normalize()
}

internal class MarkdownFileDocument(file: File, val source: String, roots: List<File>) {
    val html = markdownFileHtml(source)
    private val directory = file.absoluteFile.parentFile!!.previewDirectory()
    private val root = roots.asSequence().map { it.previewDirectory() }
        .filter { directory.toPath().startsWith(it.toPath()) }
        .maxByOrNull { it.path.length } ?: directory
    private val relativePath = File(directory, file.name).relativeTo(root).invariantSeparatorsPath
    val pageUri = URI("https", MARKDOWN_PREVIEW_HOST, "/$relativePath", null)

    fun resolve(path: String): File? {
        val candidate = File(root, path.removePrefix("/")).canonicalFile
        return candidate.takeIf { it.toPath().startsWith(root.canonicalFile.toPath()) && it.isFile }
    }
}
