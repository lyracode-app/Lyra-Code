package com.yukisoffd.lyracode.workspace

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

internal fun copyIntoProot(rootfs: File, path: String, input: InputStream): Long {
    require(rootfs.isDirectory && path.startsWith('/') && ".." !in path.split('/')) {
        "Use an absolute path inside the Linux instance."
    }
    val file = resolveProotPath(rootfs, path, followLastLink = false)
    val relative = file.relativeTo(rootfs.canonicalFile).invariantSeparatorsPath
    require(relative.substringBefore('/') !in setOf("", "workspace", "sdcard", "storage", "proc", "sys", "dev")) {
        "Choose a Linux filesystem path such as /root/tools, or destination=global for shared storage."
    }
    return copyToNewFile(input, file)
}

internal fun copyToNewFile(input: InputStream, file: File): Long {
    file.parentFile?.mkdirs()
    val output = Files.newOutputStream(file.toPath(), CREATE_NEW, WRITE)
    try {
        return output.use { input.copyTo(it) }
    } catch (error: Throwable) {
        file.delete()
        throw error
    }
}
