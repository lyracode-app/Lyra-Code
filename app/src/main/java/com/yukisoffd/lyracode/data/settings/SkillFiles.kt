package com.yukisoffd.lyracode.data

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

private const val NAME_FILE = "_name.txt"
private const val DESCRIPTION_FILE = "_description.txt"

internal fun String.isMarkdownName() = endsWith(".md", true) || endsWith(".markdown", true)

internal fun skillFiles(root: File): Sequence<File> = root.walkTopDown()
    .onEnter { !Files.isSymbolicLink(it.toPath()) }
    .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
    .filterNot { it.parentFile == root && (it.name == NAME_FILE || it.name == DESCRIPTION_FILE) }

internal fun skillSource(root: File, path: String): File {
    val relative = path.replace('\\', '/')
    require(relative.split('/').none { it.isEmpty() || it == ".." || it == "." } && ':' !in relative) {
        "Invalid Skill path: $path"
    }
    require(relative != NAME_FILE && relative != DESCRIPTION_FILE) { "Reserved Skill path: $path" }
    val target = File(root, relative)
    require(target.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) { "Skill 文件路径越界" }
    return target
}

private fun extractSkill(input: InputStream, directory: File) {
    // Check the central directory as well as each entry before replacing an existing installation.
    val archive = File.createTempFile("skill-", ".zip", directory.parentFile)
    try {
        archive.outputStream().use { input.copyTo(it) }
        ZipFile(archive).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory) continue
                val path = entry.name.replace('\\', '/').removePrefix("./")
                if (path.startsWith("__MACOSX/")) continue
                val file = skillSource(directory, path)
                file.parentFile?.mkdirs()
                require(file.createNewFile()) { "Duplicate Skill file: $path" }
                val crc = CRC32()
                val size = CheckedInputStream(zip.getInputStream(entry), crc).use { source ->
                    file.outputStream().use { source.copyTo(it) }
                }
                require(size == entry.size && crc.value == entry.crc) { "Corrupt Skill file: $path" }
            }
        }
    } finally {
        archive.delete()
    }
}

private fun markdownHeader(file: File): String = file.bufferedReader().use { reader ->
    // Only metadata needs to fit in memory. The original file is kept intact.
    val buffer = CharArray(8192)
    var count = 0
    while (count < buffer.size) {
        val read = reader.read(buffer, count, buffer.size - count)
        if (read < 0) break
        count += read
        if (count == buffer.size && buffer.all { it.isWhitespace() }) count = 0
    }
    String(buffer, 0, count).removePrefix("\uFEFF").trimStart()
}

private fun parseSkillMeta(text: String): Pair<String, String> {
    val frontMatter = if (text.startsWith("---")) text.substringAfter("---").substringBefore("---")
        else text.lineSequence().take(20).joinToString("\n")
    fun field(name: String): String {
        val match = Regex("(?m)^[ \\t]*$name[ \\t]*:[ \\t]*(.+?)\\s*$").find(frontMatter) ?: return ""
        return match.groupValues[1].trim().trim('"', '\'')
    }
    val heading = Regex("(?m)^#\\s+(.+)$").find(text)?.groupValues?.get(1).orEmpty()
    return field("name").ifBlank { heading } to field("description")
}

internal fun writeSkillMeta(root: File, name: String?, description: String?) {
    name?.trim()?.takeIf { it.isNotBlank() }?.let { File(root, NAME_FILE).writeText(it) }
    description?.trim()?.takeIf { it.isNotBlank() }?.let { File(root, DESCRIPTION_FILE).writeText(it) }
}

internal fun inspectSkill(root: File, id: String, enabled: Boolean, fallback: String = id): SkillPack? {
    var count = 0
    val candidates = skillFiles(root).onEach { count++ }.filter { it.name.isMarkdownName() }
        .sortedWith(compareBy<File>(
            { when (it.nameWithoutExtension.lowercase()) { "skill" -> 0; "readme" -> 1; else -> 2 } },
            { it.toPath().nameCount }, { it.path },
        ))
    for (file in candidates) {
        val header = markdownHeader(file)
        if (header.isBlank() || '\u0000' in header) continue
        val (name, description) = parseSkillMeta(header)
        fun override(key: String) = File(root, key).takeIf { it.isFile }?.readText()?.trim().orEmpty()
        return SkillPack(
            id, override(NAME_FILE).ifBlank { name }.ifBlank { fallback },
            override(DESCRIPTION_FILE).ifBlank { description }, enabled, count,
            file.relativeTo(root).invariantSeparatorsPath,
        )
    }
    return null
}

// AppSettings instances share the same files. Keep slow downloads and extraction outside the lock.
internal object SkillFilesLock

internal fun installSkill(
    root: File, id: String, sourceName: String, input: InputStream, zip: Boolean,
    replacing: Boolean, name: String? = null, description: String? = null,
): SkillPack {
    require(id.isNotBlank() && File(root, id).canonicalFile.parentFile == root.canonicalFile)
    val staging = Files.createTempDirectory(root.parentFile!!.toPath(), "skill-").toFile()
    val pending = File(staging, "new")
    val previous = File(staging, "old")
    try {
        check(pending.mkdir())
        if (zip) extractSkill(input, pending)
        else File(pending, "SKILL.md").outputStream().use { input.copyTo(it) }
        val fallback = sourceName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Skill" }
        val pack = inspectSkill(pending, id, true, fallback)
            ?: error("Skill 需要至少一个非空 Markdown 文件（.md 或 .markdown），可以放在任意目录")
        val result = pack.copy(name = name?.trim().orEmpty().ifBlank { pack.name },
            description = description?.trim().orEmpty().ifBlank { pack.description })
        writeSkillMeta(pending, result.name, result.description)
        synchronized(SkillFilesLock) {
            val target = File(root, id)
            if (replacing) check(target.isDirectory && target.renameTo(previous)) { "无法备份原 Skill" }
            else check(!target.exists()) { "Skill already exists" }
            if (!pending.renameTo(target)) {
                if (replacing) check(previous.renameTo(target)) { "无法恢复原 Skill，备份位于 $previous" }
                error("保存 Skill 失败")
            }
        }
        previous.deleteRecursively()
        return result
    } finally {
        pending.deleteRecursively()
        staging.delete()
    }
}
