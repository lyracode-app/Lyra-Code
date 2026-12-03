package com.yukisoffd.lyracode

import android.content.ContextWrapper
import android.content.pm.ShortcutManager
import android.database.sqlite.SQLiteException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yukisoffd.lyracode.data.ConversationStore
import com.yukisoffd.lyracode.plugins.PluginRecovery
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PluginRecoveryInstrumentedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule val files = TemporaryFolder(app.cacheDir)

    @Test fun emergencyShortcutIsManifestOwnedAndTargetsPrivateHostActivity() {
        val manager = app.getSystemService(ShortcutManager::class.java)
        val shortcut = manager.manifestShortcuts.single { it.id == "disable-all-plugins" }
        assertTrue(shortcut.isImmutable)
        val mutation = runCatching { manager.disableShortcuts(listOf(shortcut.id)) }.exceptionOrNull()
        assertTrue(mutation is IllegalArgumentException)
        val component = requireNotNull(shortcut.intent?.component)
        assertEquals(app.packageName, component.packageName)
        @Suppress("DEPRECATION")
        val activity = app.packageManager.getActivityInfo(component, 0)
        assertFalse(activity.exported)
        assertEquals("${app.packageName}:plugin_recovery", activity.processName)
    }

    @Test fun emergencyResetSurvivesRestartAndInvalidatesEarlierApprovals() {
        val directory = files.newFolder()
        fun context() = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = directory
        }
        val first = context()
        assertNull(PluginRecovery.generation(first))
        PluginRecovery.disableAll(first)
        val second = context()
        val generation = requireNotNull(PluginRecovery.generation(second))
        assertTrue(PluginRecovery.blocksAll(second, generation))
        assertFalse(PluginRecovery.allows(second, generation, "org.example.first"))
        PluginRecovery.allow(second, generation, "org.example.first")
        assertTrue(PluginRecovery.allows(second, generation, "org.example.first"))
        assertFalse(PluginRecovery.allows(second, generation, "org.example.other"))
        PluginRecovery.disableAll(first)
        PluginRecovery.allow(second, generation, "org.example.other")
        val replacement = requireNotNull(PluginRecovery.generation(context()))
        assertNotEquals(generation, replacement)
        assertTrue(PluginRecovery.blocksAll(second, replacement))
        assertFalse(PluginRecovery.allows(second, replacement, "org.example.first"))
        assertFalse(PluginRecovery.allows(second, replacement, "org.example.other"))
    }

    @Test fun failedConversationReplacementRollsBackOriginalAndPartialImport() {
        ConversationStore(app, inMemory = true).use { store ->
            val existing = store.createConversation(profileId = "test", model = "test", title = "Existing chat")
            store.addMessage(existing, "user", "Original message")
            store.writableDatabase.execSQL("""
                CREATE TEMP TRIGGER reject_test_message BEFORE INSERT ON messages
                WHEN NEW.content = 'Reject this test row'
                BEGIN SELECT RAISE(ABORT, 'Injected SQLite write failure'); END
            """.trimIndent())
            val backup = JSONObject("""{"conversations":[{"title":"Replacement chat","messages":[
                {"role":"user","content":"First imported row"},{"role":"user","content":"Reject this test row"}
            ]}]}""")

            val error = runCatching { store.importJson(backup, "replace") }.exceptionOrNull()
            assertTrue(error is SQLiteException)
            assertEquals(listOf("Existing chat"), store.conversations().map { it.title })
            assertEquals(listOf("Original message"), store.messages(existing).map { it.content })

            store.writableDatabase.execSQL("DROP TRIGGER reject_test_message")
            store.importJson(backup, "replace")
            val replacement = store.conversations().single()
            assertEquals("Replacement chat", replacement.title)
            assertEquals(2, store.messages(replacement.id).size)
        }
    }
}
