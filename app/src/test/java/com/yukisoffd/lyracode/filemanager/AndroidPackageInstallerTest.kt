package com.yukisoffd.lyracode.filemanager

import com.yukisoffd.lyracode.system.SystemCommandResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AndroidPackageInstallerTest {
    @Test
    fun shellSuccessStopsTheUpdateInstallChain() = runTest {
        val attempt = checkNotNull(shellInstall(0, "Success\n"))
        assertEquals(AndroidInstallMode.SHELL, attempt.mode)
        assertTrue(attempt.installed)
    }

    @Test
    fun dispatchedUpdateWithoutReliableReceiptDoesNotStartAnotherInstaller() = runTest {
        val results = listOf(
            shellInstall(-1),
            shellInstall(0),
            shellInstall(137),
            shellInstall(1),
            shellInstall(1, "Success"),
        )
        for (result in results) {
            val attempt = checkNotNull(result)
            assertTrue(attempt.unconfirmed)
            assertFalse(attempt.installed)
        }
    }

    @Test
    fun unavailableShellAndExplicitFailureAllowFallback() = runTest {
        assertNull(shellInstall(-1, dispatched = false))
        assertNull(shellInstall(1, "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]"))
        assertNull(shellInstall(1, stderr = "stat: Permission denied"))
    }

    @Test
    fun ordinaryFileManagerInstallKeepsItsFallback() = runTest {
        assertNull(shellInstall(-1, isUpdate = false))
    }

    private suspend fun shellInstall(
        exitCode: Int,
        stdout: String = "",
        stderr: String = "",
        dispatched: Boolean = true,
        isUpdate: Boolean = true,
    ) = tryPackageInstall(AndroidInstallMode.SHELL, mutableListOf(), isUpdate) { beforeDispatch ->
        if (dispatched) beforeDispatch()
        SystemCommandResult(exitCode == 0, "shell", exitCode, stdout, stderr)
    }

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
