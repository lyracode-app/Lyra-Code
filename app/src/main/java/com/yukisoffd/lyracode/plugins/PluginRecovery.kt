package com.yukisoffd.lyracode.plugins

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.util.AtomicFile
import android.util.Log
import android.widget.Toast
import com.yukisoffd.lyracode.MainActivity
import com.yukisoffd.lyracode.R
import java.io.DataInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/** An emergency reset rotates the generation. Earlier approvals and in-flight operations cannot restore it. */
internal object PluginRecovery {
    private const val INVALID_GENERATION = "unreadable"
    private val generationPattern = Regex("[0-9a-f-]{36}")

    private fun marker(context: Context) = AtomicFile(context.noBackupFilesDir.resolve("plugin-recovery"))

    fun generation(context: Context): String? {
        val marker = marker(context)
        return try {
            DataInputStream(marker.openRead()).use { input ->
                val bytes = ByteArray(36)
                input.readFully(bytes)
                if (input.read() == -1) bytes.toString(Charsets.US_ASCII).takeIf(generationPattern::matches)
                    ?: INVALID_GENERATION else INVALID_GENERATION
            }
        } catch (_: FileNotFoundException) {
            if (marker.baseFile.exists()) INVALID_GENERATION else null
        } catch (_: IOException) {
            INVALID_GENERATION
        }
    }

    fun disableAll(context: Context) {
        val marker = marker(context)
        val next = UUID.randomUUID().toString()
        val output = marker.startWrite()
        try {
            output.write(next.toByteArray(Charsets.US_ASCII))
            marker.finishWrite(output)
        } catch (e: IOException) {
            marker.failWrite(output)
            throw e
        }
        check(generation(context) == next) { "Could not persist plugin recovery state" }
    }

    private fun approvals(context: Context, generation: String): File =
        context.noBackupFilesDir.resolve("plugin-recovery-approvals").resolve(generation)

    private fun approval(context: Context, generation: String, pluginId: String): File =
        approvals(context, generation).resolve("plugin-${Uri.encode(pluginId)}")

    fun allows(context: Context, generation: String?, pluginId: String): Boolean =
        generation == null || (generation != INVALID_GENERATION && approval(context, generation, pluginId).isFile)

    fun blocksAll(context: Context, generation: String?): Boolean =
        generation != null && (generation == INVALID_GENERATION || !approvals(context, generation).isDirectory)

    fun allow(context: Context, generation: String?, pluginId: String) {
        if (generation == null) return
        check(generation != INVALID_GENERATION) { "Plugin recovery state is unreadable" }
        val directory = approvals(context, generation)
        check(directory.mkdirs() || directory.isDirectory) { "Could not create plugin approvals" }
        val file = approval(context, generation, pluginId)
        check(file.createNewFile() || file.isFile) { "Could not approve plugin $pluginId" }
    }

    fun forget(context: Context, generation: String?, pluginId: String) {
        if (generation != null) approval(context, generation, pluginId).delete()
    }
}

/** The launcher enters a dedicated host process, independent of both UI and plugin threads. */
class PluginRecoveryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            PluginRecovery.disableAll(this)
            getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty()
                .filter { it.uid == Process.myUid() && it.processName == "$packageName:plugins" }
                .forEach { Process.killProcess(it.pid) }
            contentResolver.notifyChange(PluginExtensions.uri(this), null)
            Toast.makeText(this, R.string.plugins_disable_all_done, Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (e: Exception) {
            Log.e("LyraPlugins", "Could not disable all plugins", e)
            Toast.makeText(this, R.string.plugins_disable_all_failed, Toast.LENGTH_LONG).show()
        } finally {
            finish()
        }
    }
}
