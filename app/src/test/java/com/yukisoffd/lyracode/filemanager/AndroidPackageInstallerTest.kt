package com.yukisoffd.lyracode.filemanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AndroidPackageInstallerTest {
    @Test
    fun recognizesAndroidPackageFormatsCaseInsensitively() {
        assertTrue(isAndroidPackageFile(File("release.APK")))
        assertTrue(isAndroidPackageFile(File("release.apks")))
        assertTrue(isAndroidPackageFile(File("release.xapk")))
        assertTrue(isAndroidPackageFile(File("release.apkm")))
        assertFalse(isAndroidPackageFile(File("release.zip")))
    }

    @Test
    fun streamsSingleApkFromAQuotedPath() {
        val command = buildPackageManagerInstallCommand(listOf(File("/tmp/it's an apk.apk")))

        assertTrue(command.contains("it'\"'\"'s an apk.apk' | pm install -r -S \"\$size\""))
    }

    @Test
    fun restrictsAnUpdateToTheExpectedPackage() {
        val command = buildPackageManagerInstallCommand(listOf(File("/tmp/update.apk")), "com.yukisoffd.lyracode")

        assertTrue(command.contains("pm install -r --pkg 'com.yukisoffd.lyracode' -S \"\$size\""))
    }

    @Test
    fun streamsSplitsIntoOneSessionAndAbandonsItOnFailure() {
        val command = buildPackageManagerInstallCommand(listOf(File("/tmp/base.apk"), File("/tmp/config.en.apk")))

        assertTrue(command.contains("pm install-create -r"))
        assertTrue(command.contains("base.apk' | pm install-write -S \"\$size\" \"\$session_id\" 0.apk -"))
        assertTrue(command.contains("config.en.apk' | pm install-write -S \"\$size\" \"\$session_id\" 1.apk -"))
        assertTrue(command.contains("pm install-commit \"\$session_id\""))
        assertTrue(command.contains("trap 'pm install-abandon \"\$session_id\""))
    }
}
