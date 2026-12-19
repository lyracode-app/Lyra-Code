package com.yukisoffd.lyracode

import com.yukisoffd.lyracode.data.inspectSkill
import com.yukisoffd.lyracode.data.installSkill
import com.yukisoffd.lyracode.data.skillSource
import com.yukisoffd.lyracode.workspace.copyIntoProot
import com.yukisoffd.lyracode.workspace.copyToNewFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class SkillFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val root by lazy { temp.newFolder("skills") }
    private val installed get() = File(root, "example")

    private fun archive(vararg entries: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((path, text) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun install(bytes: ByteArray, replace: Boolean = false) =
        installSkill(root, "example", "package.zip", bytes.inputStream(), zip = true, replacing = replace)

    @Test fun nestedMarkdownAndScriptsSurviveReload() {
        val pack = install(archive(
            "项目/说明/用法.markdown" to "---\nname: Example\ndescription: Example description\n---\n# Header",
            "项目/示例/运行.py" to "print('ok')",
        ))
        assertEquals("项目/说明/用法.markdown", pack.entryPath)
        assertEquals("Example", pack.name)
        assertEquals("Example description", pack.description)
        assertEquals(2, pack.fileCount)
        assertEquals(pack, inspectSkill(installed, pack.id, true))
        assertEquals("print('ok')", skillSource(installed, "项目/示例/运行.py").readText())
    }

    @Test fun updateReplacesAllFilesAndSelectsTheSameEntryOnReload() {
        install(archive("old.md" to "# old", "stale.py" to "old"))
        val next = install(archive(
            "README.md" to "# readme",
            "docs/skill.MD" to "# updated",
            "docs/more/SKILL.md" to "# other",
            "scripts/example.py" to "new",
        ), replace = true)
        assertEquals("updated", next.name)
        assertEquals("docs/skill.MD", next.entryPath)
        assertFalse(File(installed, "stale.py").exists())
        assertEquals("new", File(installed, "scripts/example.py").readText())
        assertEquals(next.copy(enabled = false), inspectSkill(installed, next.id, false))
    }

    @Test fun brokenAndUnsafeUpdatesLeaveOldContentIntact() {
        val original = install(archive("docs/README.md" to "# original", "docs/a.md" to "# other"))
        assertEquals("original", original.name)
        val valid = archive("SKILL.md" to "# replaced")
        for (bad in listOf(
            valid.copyOf(valid.size - 12), archive("script.py" to "no docs"),
            archive("blank.md" to " \n"), archive("ok.md" to "ok", "../escape.py" to "bad"),
            archive("/absolute.md" to "# bad"), archive("ok.md" to "# ok", "dir\\..\\x" to "bad"),
        )) {
            assertTrue(runCatching { install(bad, replace = true) }.isFailure)
            assertEquals(original, inspectSkill(installed, original.id, true))
        }
        assertTrue(runCatching { skillSource(installed, "../example-other/file.txt") }.isFailure)
        assertTrue(runCatching { skillSource(installed, "_name.txt") }.isFailure)
        assertEquals(listOf("skills"), temp.root.list()?.toList())
    }

    @Test fun largeBinaryIsStreamedAndCopiedWithoutOverwriting() {
        val archive = temp.newFile("large.zip")
        val random = Random(13)
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("doc/guide.md"))
            zip.write("# guide".toByteArray())
            zip.putNextEntry(ZipEntry("assets/data.bin"))
            repeat(272) { zip.write(random.nextBytes(65536)) }
        }
        assertTrue(archive.length() > 16L * 1024 * 1024)
        archive.inputStream().use { installSkill(root, "example", archive.name, it, true, false) }
        val source = skillSource(installed, "assets/data.bin")
        val linux = temp.newFolder("rootfs")
        val copied = source.inputStream().use { copyIntoProot(linux, "/root/tools/data.bin", it) }
        assertEquals(17L * 1024 * 1024, copied)
        val output = File(linux, "root/tools/data.bin")
        assertTrue(runCatching { copyToNewFile("oops".byteInputStream(), output) }.isFailure)
        val expected = Random(13)
        output.inputStream().buffered().use { stream ->
            repeat(272) { assertArrayEquals(expected.nextBytes(65536), stream.readNBytes(65536)) }
        }
        for (path in listOf("/../outside", "/root/../../outside", "/sdcard/file", "relative")) {
            assertTrue(runCatching { copyIntoProot(linux, path, "oops".byteInputStream()) }.isFailure)
        }
    }

    @Test fun failedCopyCleansPartialFile() {
        val target = File(temp.root, "partial")
        val input = object : InputStream() { override fun read(): Int = error("read failure") }
        assertTrue(runCatching { copyToNewFile(input, target) }.isFailure)
        assertFalse(target.exists())
    }
}
