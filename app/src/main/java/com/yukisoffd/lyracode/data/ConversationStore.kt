package com.yukisoffd.lyracode.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.core.database.sqlite.transaction
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.workspace.UploadedFileManager
import com.yukisoffd.lyracode.workspace.externalizeInlineAttachmentDataUrls
import com.yukisoffd.lyracode.workspace.inlineLocalAttachmentDataUrls
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class Conversation(
    val id: Long,
    val title: String,
    val status: String,
    val profileId: String,
    val model: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pinnedAt: Long,
    val archivedAt: Long,
    val mode: String = ConversationStore.MODE_NORMAL,
    val workspaceUri: String = "",
    val compressedContext: String = "",
    val compressedThroughMessageId: Long = 0L,
    val autoCompressionMode: String = ConversationStore.AUTO_COMPRESSION_OFF,
    val autoCompressionTurnThreshold: Int = ConversationStore.DEFAULT_AUTO_COMPRESSION_TURNS,
    val autoCompressionTokenThreshold: Long = ConversationStore.DEFAULT_AUTO_COMPRESSION_TOKENS,
    val projectId: Long = 0L,
    val parentConversationId: Long = 0L,
)

data class ChatProject(
    val id: Long,
    val name: String,
    val workspaceUri: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pinnedAt: Long,
    val archivedAt: Long,
)

data class ChatMessage(
    val id: Long,
    val conversationId: Long,
    val role: String,
    val content: String,
    val thinking: String,
    val profileId: String,
    val model: String,
    val toolCallId: String?,
    val rawJson: String?,
    val tokensPerSecond: Double = 0.0,
    val deepSeekCacheHitRate: Double? = null,
    val createdAt: Long,
    // -1 identifies synthetic context messages, which must never overwrite stored message costs.
    val tokenRevision: Long = -1L,
    val tokenCacheVersion: Int = 0,
    val cachedTokenCosts: MessageTokenCosts? = null,
)

data class UsageMessageEvent(
    val messageId: Long,
    val conversationId: Long,
    val role: String,
    val createdAt: Long,
)

data class UsageModelRequest(
    val assistantMessageId: Long,
    val conversationId: Long,
    val createdAt: Long,
    val inputTokens: Long,
    val outputTokens: Long,
    val model: String = "",
)

class ConversationStore(private val appContext: Context, inMemory: Boolean = false) : SQLiteOpenHelper(
    appContext.applicationContext,
    if (inMemory) null else "lyra_conversations.db",
    null,
    SubAgentTaskSchema.DATABASE_VERSION,
) {
    // Do not lock this helper itself: SQLiteOpenHelper uses its monitor for ordinary database access.
    internal val usageTokenIndexLock = Any()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE conversations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                status TEXT NOT NULL,
                profile_id TEXT NOT NULL,
                model TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                pinned_at INTEGER NOT NULL DEFAULT 0,
                archived_at INTEGER NOT NULL DEFAULT 0,
                mode TEXT NOT NULL DEFAULT 'normal',
                workspace_uri TEXT NOT NULL DEFAULT '',
                compressed_context TEXT NOT NULL DEFAULT '',
                compressed_through_message_id INTEGER NOT NULL DEFAULT 0,
                auto_compression_mode TEXT NOT NULL DEFAULT 'off',
                auto_compression_turn_threshold INTEGER NOT NULL DEFAULT 20,
                auto_compression_token_threshold INTEGER NOT NULL DEFAULT 131072,
                project_id INTEGER NOT NULL DEFAULT 0,
                parent_conversation_id INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        createProjectsTable(db)
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                conversation_id INTEGER NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                thinking TEXT NOT NULL,
                profile_id TEXT NOT NULL,
                model TEXT NOT NULL,
                tool_call_id TEXT,
                raw_json TEXT,
                tokens_per_second REAL NOT NULL DEFAULT 0,
                deepseek_cache_hit_rate REAL NOT NULL DEFAULT -1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        createUsageTables(db)
        createUsageTokenIndex(db)
        createSubAgentTaskTable(db)
    }

    private fun createSubAgentTaskTable(db: SQLiteDatabase) {
        db.execSQL(SubAgentTaskSchema.CREATE_TABLE.trimIndent())
        db.execSQL(SubAgentTaskSchema.CREATE_INDEX)
    }

    private fun createUsageTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS usage_message_events (
                message_id INTEGER PRIMARY KEY,
                conversation_id INTEGER NOT NULL,
                role TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS usage_model_requests (
                assistant_message_id INTEGER PRIMARY KEY,
                conversation_id INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                input_tokens INTEGER NOT NULL,
                output_tokens INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_usage_message_events_created_at ON usage_message_events(created_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_usage_model_requests_created_at ON usage_model_requests(created_at)")
    }

    private fun createProjectsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS projects (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                workspace_uri TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                pinned_at INTEGER NOT NULL DEFAULT 0,
                archived_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_conversations_project_id ON conversations(project_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE conversations ADD COLUMN pinned_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE conversations ADD COLUMN mode TEXT NOT NULL DEFAULT 'normal'")
            db.execSQL("ALTER TABLE conversations ADD COLUMN roleplay_id TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE conversations ADD COLUMN workspace_uri TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE messages ADD COLUMN tokens_per_second REAL NOT NULL DEFAULT 0")
        }
        if (oldVersion < 6) {
            createUsageTables(db)
            db.execSQL(
                """
                INSERT OR IGNORE INTO usage_message_events (message_id, conversation_id, role, created_at)
                SELECT id, conversation_id, role, created_at FROM messages
                """.trimIndent(),
            )
        }
        if (oldVersion < 7) {
            db.execSQL("DELETE FROM usage_message_events WHERE conversation_id IN (SELECT id FROM conversations WHERE mode = 'roleplay')")
            db.execSQL("DELETE FROM usage_model_requests WHERE conversation_id IN (SELECT id FROM conversations WHERE mode = 'roleplay')")
            db.execSQL("DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE mode = 'roleplay')")
            db.execSQL("DELETE FROM conversations WHERE mode = 'roleplay'")
            db.execSQL(
                """
                CREATE TABLE conversations_new (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    title TEXT NOT NULL,
                    status TEXT NOT NULL,
                    profile_id TEXT NOT NULL,
                    model TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    pinned_at INTEGER NOT NULL DEFAULT 0,
                    mode TEXT NOT NULL DEFAULT 'normal',
                    workspace_uri TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO conversations_new (id, title, status, profile_id, model, created_at, updated_at, pinned_at, mode, workspace_uri)
                SELECT id, title, status, profile_id, model, created_at, updated_at, pinned_at, mode, workspace_uri
                FROM conversations
                """.trimIndent(),
            )
            db.execSQL("DROP TABLE conversations")
            db.execSQL("ALTER TABLE conversations_new RENAME TO conversations")
        }
        if (oldVersion < 8) {
            db.execSQL("ALTER TABLE conversations ADD COLUMN archived_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 9) {
            db.execSQL("ALTER TABLE conversations ADD COLUMN compressed_context TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE conversations ADD COLUMN compressed_through_message_id INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE conversations ADD COLUMN auto_compression_mode TEXT NOT NULL DEFAULT 'off'")
            db.execSQL("ALTER TABLE conversations ADD COLUMN auto_compression_turn_threshold INTEGER NOT NULL DEFAULT 20")
            db.execSQL("ALTER TABLE conversations ADD COLUMN auto_compression_token_threshold INTEGER NOT NULL DEFAULT 131072")
        }
        if (oldVersion < 10) {
            db.execSQL("ALTER TABLE conversations ADD COLUMN project_id INTEGER NOT NULL DEFAULT 0")
            createProjectsTable(db)
        }
        if (oldVersion < 11) {
            db.execSQL("ALTER TABLE messages ADD COLUMN deepseek_cache_hit_rate REAL NOT NULL DEFAULT -1")
        }
        if (oldVersion < 12) createUsageTokenIndex(db)
        if (oldVersion < 13) createSubAgentTaskTable(db)
        if (oldVersion in 13 until 14) db.execSQL(SubAgentTaskSchema.UPGRADE_13_TO_14)
        if (oldVersion < 15) {
            if (oldVersion >= 13) db.execSQL("ALTER TABLE sub_agent_tasks ADD COLUMN reasoning_effort TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE conversations ADD COLUMN parent_conversation_id INTEGER NOT NULL DEFAULT 0")
            // Recover links while the old batch rows still exist. Delivered rows are eventually pruned.
            db.execSQL("""
                UPDATE conversations SET parent_conversation_id = COALESCE(
                    (SELECT parent_conversation_id FROM sub_agent_tasks WHERE child_conversation_id = conversations.id LIMIT 1), 0
                ) WHERE mode = 'subagent'
            """.trimIndent())
            db.execSQL("""
                UPDATE conversations SET
                    title = COALESCE((SELECT task_text FROM sub_agent_tasks WHERE child_conversation_id = conversations.id LIMIT 1), title),
                    workspace_uri = COALESCE((SELECT workspace_uri FROM conversations p WHERE p.id = conversations.parent_conversation_id), workspace_uri),
                    project_id = COALESCE((SELECT project_id FROM conversations p WHERE p.id = conversations.parent_conversation_id), project_id)
                WHERE mode = 'subagent' AND parent_conversation_id > 0
            """.trimIndent())
        }
    }

    fun createConversation(
        profileId: String,
        model: String,
        title: String = appContext.getString(R.string.default_conversation_title),
        mode: String = MODE_NORMAL,
        workspaceUri: String = "",
        projectId: Long = 0L,
        parentConversationId: Long = 0L,
    ): Long {
        val now = System.currentTimeMillis()
        return writableDatabase.insert(
            "conversations",
            null,
            ContentValues().apply {
                put("title", title)
                put("status", STATUS_IDLE)
                put("profile_id", profileId)
                put("model", model)
                put("created_at", now)
                put("updated_at", now)
                put("mode", mode)
                put("workspace_uri", workspaceUri)
                put("parent_conversation_id", parentConversationId)
                put("project_id", projectId.coerceAtLeast(0L))
            },
        )
    }

    /**
     * Writes the batch's task rows before any child starts. The rows carry every task field so
     * a resume can prove the model asked for the same work, the write paths so a resume can
     * refuse to re-run an interrupted write without naming what it touched, and the id of the
     * parent's last user message so a batch never answers a later turn.
     */
    fun beginSubAgentBatch(
        parentConversationId: Long,
        batchId: String,
        userMessageId: Long,
        tasks: List<SubAgentTaskSeed>,
        toolCallId: String = "",
    ) {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            tasks.forEach { task ->
                db.insertWithOnConflict(
                    "sub_agent_tasks",
                    null,
                    ContentValues().apply {
                        put("parent_conversation_id", parentConversationId)
                        put("batch_id", batchId)
                        put("task_index", task.index)
                        put("child_conversation_id", 0L)
                        put("task_text", task.taskText)
                        put("write_paths", JSONArray(task.writePaths).toString())
                        put("read_only", if (task.readOnly) 1 else 0)
                        put("expected_output", task.expectedOutput)
                        put("capability_hint", task.capabilityHint)
                        put("preferred_agent", task.preferredAgent)
                        put("reasoning_effort", task.reasoningEffort)
                        put("user_message_id", userMessageId)
                        put("tool_call_id", toolCallId)
                        put("status", SubAgentTaskStatus.PENDING)
                        put("delivered", 0)
                        put("created_at", now)
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun attachSubAgentTaskChild(parentConversationId: Long, batchId: String, index: Int, childConversationId: Long) {
        updateSubAgentTask(parentConversationId, batchId, index) {
            put("child_conversation_id", childConversationId)
            put("status", SubAgentTaskStatus.RUNNING)
        }
    }

    fun setSubAgentTaskStatus(parentConversationId: Long, batchId: String, index: Int, status: String) {
        updateSubAgentTask(parentConversationId, batchId, index) { put("status", status) }
    }

    private fun updateSubAgentTask(
        parentConversationId: Long,
        batchId: String,
        index: Int,
        write: ContentValues.() -> Unit,
    ) {
        val values = ContentValues().apply {
            write()
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update(
            "sub_agent_tasks",
            values,
            "parent_conversation_id=? AND batch_id=? AND task_index=?",
            arrayOf(parentConversationId.toString(), batchId, index.toString()),
        )
    }

    /** Saves the call that resumed an open batch, so a later Continue replay finds that call. */
    fun setSubAgentBatchToolCallId(parentConversationId: Long, batchId: String, toolCallId: String) {
        writableDatabase.update(
            "sub_agent_tasks",
            ContentValues().apply {
                put("tool_call_id", toolCallId)
                put("updated_at", System.currentTimeMillis())
            },
            "parent_conversation_id=? AND batch_id=? AND delivered=0",
            arrayOf(parentConversationId.toString(), batchId),
        )
    }

    /** The newest batch that never delivered a result to its parent, newest batch first. */
    fun openSubAgentBatch(parentConversationId: Long): OpenSubAgentBatch? {
        val db = readableDatabase
        val batchId = db.rawQuery(
            "SELECT batch_id FROM sub_agent_tasks WHERE parent_conversation_id=? AND delivered=0 " +
                "GROUP BY batch_id ORDER BY MAX(updated_at) DESC LIMIT 1",
            arrayOf(parentConversationId.toString()),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: return null
        var userMessageId = 0L
        var toolCallId = ""
        val tasks = db.query(
            "sub_agent_tasks",
            SUB_AGENT_TASK_COLUMNS,
            "parent_conversation_id=? AND batch_id=? AND delivered=0",
            arrayOf(parentConversationId.toString(), batchId),
            null,
            null,
            "task_index ASC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    if (isEmpty()) {
                        userMessageId = cursor.getLong(SUB_AGENT_TASK_USER_MESSAGE_ID)
                        toolCallId = cursor.getString(SUB_AGENT_TASK_TOOL_CALL_ID).orEmpty()
                    }
                    add(cursor.toSubAgentTaskRecord())
                }
            }
        }
        if (tasks.isEmpty()) return null
        return OpenSubAgentBatch(batchId, userMessageId, tasks, toolCallId)
    }

    /** The id of the conversation's newest user message, or 0 when it has none. */
    fun lastUserMessageId(conversationId: Long): Long =
        readableDatabase.rawQuery(
            "SELECT MAX(id) FROM messages WHERE conversation_id=? AND role='user'",
            arrayOf(conversationId.toString()),
        ).use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L }

    /**
     * Closes every undelivered batch for the conversation; the next call starts fresh. Returns
     * the write tasks that had already started, because their files may be half-written and the
     * caller must report them.
     */
    private fun abandonOpenSubAgentBatches(conversationId: Long): List<SubAgentTaskRecord> {
        val started = startedWriteRows("parent_conversation_id=? AND delivered=0", arrayOf(conversationId.toString()))
        writableDatabase.update(
            "sub_agent_tasks",
            ContentValues().apply {
                put("delivered", 1)
                put("updated_at", System.currentTimeMillis())
            },
            "parent_conversation_id=? AND delivered=0",
            arrayOf(conversationId.toString()),
        )
        return started
    }

    /**
     * Started write tasks of every undelivered batch, for the controller-start backup copy. Each
     * path carries its batch and its parent conversation's workspace, because at controller start
     * no conversation is selected and the active workspace need not be the row's.
     */
    fun openSubAgentWriteTasks(): List<InterruptedWritePath> =
        readableDatabase.rawQuery(
            "SELECT t.batch_id, t.write_paths, c.workspace_uri" +
                " FROM sub_agent_tasks t LEFT JOIN conversations c ON c.id = t.parent_conversation_id" +
                " WHERE t.child_conversation_id>0 AND t.write_paths<>'[]' AND t.delivered=0",
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val batchId = cursor.getString(0).orEmpty()
                    val workspaceUri = cursor.getString(2).orEmpty()
                    parseSubAgentWritePaths(cursor.getString(1)).forEach { path ->
                        add(InterruptedWritePath(path = path, batchId = batchId, workspaceUri = workspaceUri))
                    }
                }
            }
        }

    private fun startedWriteRows(selection: String, args: Array<String>): List<SubAgentTaskRecord> =
        readableDatabase.query(
            "sub_agent_tasks",
            SUB_AGENT_TASK_COLUMNS,
            "child_conversation_id>0 AND write_paths<>'[]' AND $selection",
            args,
            null,
            null,
            "parent_conversation_id ASC, batch_id ASC, task_index ASC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toSubAgentTaskRecord())
            }
        }

    /** Closes the batch so a later `run_sub_agents` call never reuses its rows. */
    fun markSubAgentBatchDelivered(parentConversationId: Long, batchId: String) {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.update(
            "sub_agent_tasks",
            ContentValues().apply {
                put("delivered", 1)
                put("updated_at", now)
            },
            "parent_conversation_id=? AND batch_id=?",
            arrayOf(parentConversationId.toString(), batchId),
        )
        db.delete("sub_agent_tasks", "delivered=1 AND updated_at < ?", arrayOf((now - SUB_AGENT_TASK_RETENTION_MS).toString()))
    }

    private fun parseSubAgentWritePaths(raw: String?): List<String> = runCatching {
        val array = JSONArray(raw.orEmpty().ifBlank { "[]" })
        buildList {
            for (index in 0 until array.length()) {
                array.optString(index).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }.getOrDefault(emptyList())

    private fun android.database.Cursor.toSubAgentTaskRecord(): SubAgentTaskRecord = SubAgentTaskRecord(
        index = getInt(SUB_AGENT_TASK_INDEX),
        taskText = getString(SUB_AGENT_TASK_TEXT),
        writePaths = parseSubAgentWritePaths(getString(SUB_AGENT_TASK_WRITE_PATHS)),
        readOnly = getInt(SUB_AGENT_TASK_READ_ONLY) != 0,
        expectedOutput = getString(SUB_AGENT_TASK_EXPECTED_OUTPUT).orEmpty(),
        capabilityHint = getString(SUB_AGENT_TASK_CAPABILITY_HINT).orEmpty(),
        childConversationId = getLong(SUB_AGENT_TASK_CHILD_CONVERSATION_ID),
        status = getString(SUB_AGENT_TASK_STATUS),
        batchId = getString(SUB_AGENT_TASK_BATCH_ID).orEmpty(),
        preferredAgent = getString(SUB_AGENT_TASK_PREFERRED_AGENT).orEmpty(),
        updatedAt = getLong(SUB_AGENT_TASK_UPDATED_AT),
        reasoningEffort = getString(SUB_AGENT_TASK_REASONING_EFFORT).orEmpty(),
    )

    fun createConversationBranch(
        sourceConversationId: Long,
        throughMessageId: Long,
        title: String,
    ): Long {
        val source = conversation(sourceConversationId) ?: return -1L
        val target = message(throughMessageId) ?: return -1L
        if (target.conversationId != sourceConversationId || target.role !in setOf("user", "assistant")) {
            return -1L
        }
        val sourceMessages = messages(sourceConversationId).filter { it.id <= throughMessageId }
        if (sourceMessages.none { it.id == throughMessageId }) return -1L

        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        return try {
            val branchId = db.insertOrThrow(
                "conversations",
                null,
                ContentValues().apply {
                    put("title", title.take(120))
                    put("status", STATUS_IDLE)
                    put("profile_id", source.profileId)
                    put("model", source.model)
                    put("created_at", now)
                    put("updated_at", now)
                    put("pinned_at", 0L)
                    put("archived_at", 0L)
                    put("mode", source.mode)
                    put("workspace_uri", source.workspaceUri)
                    put("compressed_context", "")
                    put("compressed_through_message_id", 0L)
                    put("auto_compression_mode", source.autoCompressionMode)
                    put("auto_compression_turn_threshold", source.autoCompressionTurnThreshold)
                    put("auto_compression_token_threshold", source.autoCompressionTokenThreshold)
                    put("project_id", source.projectId)
                },
            )
            sourceMessages.forEach { sourceMessage ->
                db.insertOrThrow(
                    "messages",
                    null,
                    ContentValues().apply {
                        put("conversation_id", branchId)
                        put("role", sourceMessage.role)
                        put("content", sourceMessage.content)
                        put("thinking", sourceMessage.thinking)
                        put("profile_id", sourceMessage.profileId)
                        put("model", sourceMessage.model)
                        put("tool_call_id", sourceMessage.toolCallId)
                        put("raw_json", sourceMessage.rawJson)
                        put("tokens_per_second", sourceMessage.tokensPerSecond)
                        put("deepseek_cache_hit_rate", sourceMessage.deepSeekCacheHitRate ?: -1.0)
                        put("created_at", sourceMessage.createdAt)
                    },
                )
            }
            db.setTransactionSuccessful()
            branchId
        } finally {
            db.endTransaction()
        }
    }

    private fun createImportedConversation(
        profileId: String,
        model: String,
        title: String,
        status: String,
        createdAt: Long,
        updatedAt: Long,
        pinnedAt: Long,
        archivedAt: Long,
        mode: String,
        workspaceUri: String,
        compressedContext: String,
        autoCompressionMode: String,
        autoCompressionTurnThreshold: Int,
        autoCompressionTokenThreshold: Long,
        projectId: Long,
    ): Long {
        return writableDatabase.insertOrThrow(
            "conversations",
            null,
            ContentValues().apply {
                put("title", if (mode == MODE_SUBAGENT) title else title.take(120))
                put("status", status)
                put("profile_id", profileId)
                put("model", model)
                put("created_at", createdAt)
                put("updated_at", updatedAt)
                put("pinned_at", pinnedAt)
                put("archived_at", archivedAt)
                put("mode", mode)
                put("workspace_uri", workspaceUri)
                put("compressed_context", compressedContext)
                put("auto_compression_mode", autoCompressionMode)
                put("auto_compression_turn_threshold", autoCompressionTurnThreshold)
                put("auto_compression_token_threshold", autoCompressionTokenThreshold)
                put("project_id", projectId.coerceAtLeast(0L))
            },
        )
    }

    fun conversations(
        mode: String? = null,
        includeSubAgents: Boolean = false,
        archived: Boolean? = false,
    ): List<Conversation> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        mode?.let {
            if (it == MODE_NORMAL && includeSubAgents) {
                clauses += "mode IN (?, ?)"
                args += listOf(MODE_NORMAL, MODE_SUBAGENT)
            } else {
                clauses += "mode=?"
                args += it
            }
        }
        if (mode == null && !includeSubAgents) {
            clauses += "mode<>?"
            args += MODE_SUBAGENT
        }
        archived?.let {
            clauses += if (it) "archived_at>0" else "archived_at=0"
        }
        val cursor = readableDatabase.query(
            "conversations",
            CONVERSATION_COLUMNS,
            clauses.joinToString(" AND ").ifBlank { null },
            args.toTypedArray().ifEmpty { null },
            null,
            null,
            if (archived == true) {
                "archived_at DESC"
            } else {
                "CASE WHEN pinned_at > 0 THEN 0 ELSE 1 END ASC, pinned_at DESC, updated_at DESC"
            },
        )
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    add(
                        Conversation(
                            id = it.getLong(0),
                            title = it.getString(1),
                            status = it.getString(2),
                            profileId = it.getString(3),
                            model = it.getString(4),
                            createdAt = it.getLong(5),
                            updatedAt = it.getLong(6),
                            pinnedAt = it.getLong(7),
                            archivedAt = it.getLong(8),
                            mode = it.getString(9),
                            workspaceUri = it.getString(10),
                            compressedContext = it.getString(11),
                            compressedThroughMessageId = it.getLong(12),
                            autoCompressionMode = it.getString(13),
                            autoCompressionTurnThreshold = it.getInt(14),
                            autoCompressionTokenThreshold = it.getLong(15),
                            projectId = it.getLong(16), parentConversationId = it.getLong(17),
                        ),
                    )
                }
            }
        }
    }

    fun conversation(id: Long): Conversation? {
        return readableDatabase.query(
            "conversations",
            CONVERSATION_COLUMNS,
            "id=?",
            arrayOf(id.toString()),
            null,
            null,
            null,
        ).use {
            if (!it.moveToFirst()) return null
            Conversation(
                id = it.getLong(0), title = it.getString(1), status = it.getString(2),
                profileId = it.getString(3), model = it.getString(4), createdAt = it.getLong(5),
                updatedAt = it.getLong(6), pinnedAt = it.getLong(7), archivedAt = it.getLong(8),
                mode = it.getString(9), workspaceUri = it.getString(10), compressedContext = it.getString(11),
                compressedThroughMessageId = it.getLong(12), autoCompressionMode = it.getString(13),
                autoCompressionTurnThreshold = it.getInt(14), autoCompressionTokenThreshold = it.getLong(15),
                projectId = it.getLong(16), parentConversationId = it.getLong(17),
            )
        }
    }

    fun setPinned(id: Long, pinned: Boolean) {
        writableDatabase.update(
            "conversations",
            ContentValues().apply { put("pinned_at", if (pinned) System.currentTimeMillis() else 0L) },
            "id=?",
            arrayOf(id.toString()),
        )
    }

    fun setArchived(id: Long, archived: Boolean) {
        writableDatabase.update(
            "conversations",
            ContentValues().apply { put("archived_at", if (archived) System.currentTimeMillis() else 0L) },
            "id=?",
            arrayOf(id.toString()),
        )
    }

    fun deleteConversation(id: Long) {
        writableDatabase.delete("usage_model_requests", "conversation_id=?", arrayOf(id.toString()))
        writableDatabase.delete("usage_message_events", "conversation_id=?", arrayOf(id.toString()))
        // Batch rows die with their parent. Conversation ids do not recur, but leaving the rows
        // behind would keep a stale "open batch" for a conversation that no longer exists.
        writableDatabase.delete("sub_agent_tasks", "parent_conversation_id=?", arrayOf(id.toString()))
        writableDatabase.delete("messages", "conversation_id=?", arrayOf(id.toString()))
        writableDatabase.delete("conversations", "id=?", arrayOf(id.toString()))
    }


    fun setConversationMeta(
        id: Long,
        title: String? = null,
        status: String? = null,
        profileId: String? = null,
        model: String? = null,
        workspaceUri: String? = null,
        projectId: Long? = null,
    ) {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            title?.let { put("title", it.take(120)) }
            status?.let { put("status", it) }
            profileId?.let { put("profile_id", it) }
            model?.let { put("model", it) }
            workspaceUri?.let { put("workspace_uri", it) }
            projectId?.let { put("project_id", it.coerceAtLeast(0L)) }
            put("updated_at", now)
        }
        val db = writableDatabase
        db.update("conversations", values, "id=?", arrayOf(id.toString()))
        db.update(
            "projects",
            ContentValues().apply { put("updated_at", now) },
            "id=(SELECT project_id FROM conversations WHERE id=?)",
            arrayOf(id.toString()),
        )
    }

    fun createProject(name: String, workspaceUri: String): Long {
        val now = System.currentTimeMillis()
        return writableDatabase.insert(
            "projects",
            null,
            ContentValues().apply {
                put("name", name.trim().ifBlank { appContext.getString(R.string.default_project_name) }.take(120))
                put("workspace_uri", workspaceUri)
                put("created_at", now)
                put("updated_at", now)
            },
        )
    }

    private fun createImportedProject(
        name: String,
        workspaceUri: String,
        createdAt: Long,
        updatedAt: Long,
        pinnedAt: Long,
        archivedAt: Long,
    ): Long = writableDatabase.insertOrThrow(
        "projects",
        null,
        ContentValues().apply {
            put("name", name.trim().ifBlank { appContext.getString(R.string.default_project_name) }.take(120))
            put("workspace_uri", workspaceUri)
            put("created_at", createdAt)
            put("updated_at", updatedAt)
            put("pinned_at", pinnedAt)
            put("archived_at", archivedAt)
        },
    )

    private fun importedProjectId(
        name: String,
        workspaceUri: String,
        createdAt: Long,
        updatedAt: Long,
        archivedAt: Long,
    ): Long? = readableDatabase.query(
        "projects",
        arrayOf("id"),
        "name=? AND workspace_uri=? AND created_at=? AND updated_at=? AND archived_at=?",
        arrayOf(
            name.take(120),
            workspaceUri,
            createdAt.toString(),
            updatedAt.toString(),
            archivedAt.toString(),
        ),
        null,
        null,
        null,
    ).use { cursor ->
        if (cursor.moveToFirst()) cursor.getLong(0) else null
    }

    fun projects(archived: Boolean = false): List<ChatProject> {
        return readableDatabase.query(
            "projects",
            PROJECT_COLUMNS,
            if (archived) "archived_at>0" else "archived_at=0",
            null,
            null,
            null,
            if (archived) {
                "archived_at DESC"
            } else {
                "CASE WHEN pinned_at > 0 THEN 0 ELSE 1 END ASC, pinned_at DESC, updated_at DESC"
            },
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toProject())
            }
        }
    }

    fun project(id: Long): ChatProject? {
        return readableDatabase.query(
            "projects",
            PROJECT_COLUMNS,
            "id=?",
            arrayOf(id.toString()),
            null,
            null,
            null,
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.toProject() else null
        }
    }

    fun conversationsForProject(projectId: Long, archived: Boolean? = false): List<Conversation> =
        conversations(archived = archived).filter { it.projectId == projectId }

    fun renameProject(id: Long, name: String) {
        writableDatabase.update(
            "projects",
            ContentValues().apply {
                put("name", name.trim().take(120))
                put("updated_at", System.currentTimeMillis())
            },
            "id=?",
            arrayOf(id.toString()),
        )
    }

    fun updateProjectWorkspace(id: Long, workspaceUri: String) {
        val db = writableDatabase
        db.update(
            "projects",
            ContentValues().apply {
                put("workspace_uri", workspaceUri)
                put("updated_at", System.currentTimeMillis())
            },
            "id=?",
            arrayOf(id.toString()),
        )
        db.update(
            "conversations",
            ContentValues().apply {
                put("workspace_uri", workspaceUri)
                put("updated_at", System.currentTimeMillis())
            },
            "project_id=?",
            arrayOf(id.toString()),
        )
    }

    fun setProjectPinned(id: Long, pinned: Boolean) {
        writableDatabase.update(
            "projects",
            ContentValues().apply {
                put("pinned_at", if (pinned) System.currentTimeMillis() else 0L)
                put("updated_at", System.currentTimeMillis())
            },
            "id=?",
            arrayOf(id.toString()),
        )
    }

    fun setProjectArchived(id: Long, archived: Boolean) {
        writableDatabase.update(
            "projects",
            ContentValues().apply {
                put("archived_at", if (archived) System.currentTimeMillis() else 0L)
                put("updated_at", System.currentTimeMillis())
            },
            "id=?",
            arrayOf(id.toString()),
        )
    }

    fun deleteProject(id: Long) {
        val conversationIds = conversationsForProject(id, archived = null).map { it.id }
        val db = writableDatabase
        db.beginTransaction()
        try {
            conversationIds.forEach { conversationId ->
                db.delete("usage_model_requests", "conversation_id=?", arrayOf(conversationId.toString()))
                db.delete("usage_message_events", "conversation_id=?", arrayOf(conversationId.toString()))
                // Batch rows of a deleted conversation must not outlive it and resurface as an
                // open batch for a later conversation that reuses the id space.
                db.delete("sub_agent_tasks", "parent_conversation_id=?", arrayOf(conversationId.toString()))
                db.delete("messages", "conversation_id=?", arrayOf(conversationId.toString()))
                db.delete("conversations", "id=?", arrayOf(conversationId.toString()))
            }
            db.delete("projects", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun android.database.Cursor.toProject(): ChatProject = ChatProject(
        id = getLong(0),
        name = getString(1),
        workspaceUri = getString(2),
        createdAt = getLong(3),
        updatedAt = getLong(4),
        pinnedAt = getLong(5),
        archivedAt = getLong(6),
    )

    fun setCompressedContext(id: Long, summary: String, throughMessageId: Long) {
        writableDatabase.update(
            "conversations",
            ContentValues().apply {
                put("compressed_context", summary.trim())
                put("compressed_through_message_id", throughMessageId.coerceAtLeast(0L))
                put("updated_at", System.currentTimeMillis())
            },
            "id=?",
            arrayOf(id.toString()),
        )
    }

    fun clearCompressedContext(id: Long) = setCompressedContext(id, "", 0L)

    fun setAutoCompression(
        id: Long,
        mode: String,
        turnThreshold: Int,
        tokenThreshold: Long,
    ) {
        val normalizedMode = mode.takeIf { it in AUTO_COMPRESSION_MODES } ?: AUTO_COMPRESSION_OFF
        writableDatabase.update(
            "conversations",
            ContentValues().apply {
                put("auto_compression_mode", normalizedMode)
                put("auto_compression_turn_threshold", turnThreshold.coerceIn(1, 10_000))
                put("auto_compression_token_threshold", tokenThreshold.coerceIn(1_024L, 16_777_216L))
                put("updated_at", System.currentTimeMillis())
            },
            "id=?",
            arrayOf(id.toString()),
        )
    }

    fun addMessage(
        conversationId: Long,
        role: String,
        content: String,
        thinking: String = "",
        profileId: String = "",
        model: String = "",
        toolCallId: String? = null,
        rawJson: String? = null,
        tokensPerSecond: Double = 0.0,
        deepSeekCacheHitRate: Double? = null,
    ): Long {
        val now = System.currentTimeMillis()
        val storedContent = messageContentForStorage(content)
        val id = writableDatabase.insert(
            "messages",
            null,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("role", role)
                put("content", storedContent)
                put("thinking", thinking)
                put("profile_id", profileId)
                put("model", model)
                put("tool_call_id", toolCallId)
                put("raw_json", rawJson)
                put("tokens_per_second", tokensPerSecond.coerceAtLeast(0.0))
                put("deepseek_cache_hit_rate", deepSeekCacheHitRate?.coerceIn(0.0, 100.0) ?: -1.0)
                put("created_at", now)
            },
        )
        setConversationMeta(conversationId)
        recordUsageMessageEvent(id, conversationId, role, now)
        return id
    }

    private fun addImportedMessage(
        conversationId: Long,
        role: String,
        content: String,
        thinking: String = "",
        profileId: String = "",
        model: String = "",
        toolCallId: String? = null,
        rawJson: String? = null,
        tokensPerSecond: Double = 0.0,
        deepSeekCacheHitRate: Double? = null,
        createdAt: Long,
    ): Long {
        val storedContent = messageContentForStorage(content)
        val id = writableDatabase.insertOrThrow(
            "messages",
            null,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("role", role)
                put("content", storedContent)
                put("thinking", thinking)
                put("profile_id", profileId)
                put("model", model)
                put("tool_call_id", toolCallId)
                put("raw_json", rawJson)
                put("tokens_per_second", tokensPerSecond.coerceAtLeast(0.0))
                put("deepseek_cache_hit_rate", deepSeekCacheHitRate?.coerceIn(0.0, 100.0) ?: -1.0)
                put("created_at", createdAt)
            },
        )
        recordUsageMessageEvent(id, conversationId, role, createdAt)
        return id
    }

    fun updateMessage(
        id: Long,
        content: String? = null,
        thinking: String? = null,
        rawJson: String? = null,
        tokensPerSecond: Double? = null,
        deepSeekCacheHitRate: Double? = null,
    ) {
        val values = ContentValues().apply {
            content?.let { put("content", it) }
            thinking?.let { put("thinking", it) }
            rawJson?.let { put("raw_json", it) }
            tokensPerSecond?.let { put("tokens_per_second", it.coerceAtLeast(0.0)) }
            deepSeekCacheHitRate?.let { put("deepseek_cache_hit_rate", it.coerceIn(0.0, 100.0)) }
        }
        writableDatabase.update("messages", values, "id=?", arrayOf(id.toString()))
        val conversationId = readableDatabase.query("messages", arrayOf("conversation_id"), "id=?", arrayOf(id.toString()), null, null, null).use {
            if (it.moveToFirst()) it.getLong(0) else null
        }
        conversationId?.let { setConversationMeta(it) }
    }

    fun message(id: Long): ChatMessage? = readMessages("id=?", arrayOf(id.toString())).firstOrNull()

    /**
     * Deletes every message after [messageId]. Editing or regenerating a message deletes its
     * turn, so the batch that turn opened can no longer answer this conversation and is closed.
     * Returns the write tasks that had started in it, because their files may be half-written.
     */
    fun deleteMessagesAfter(conversationId: Long, messageId: Long): List<SubAgentTaskRecord> {
        writableDatabase.delete(
            "messages",
            "conversation_id=? AND id>?",
            arrayOf(conversationId.toString(), messageId.toString()),
        )
        val closed = abandonOpenSubAgentBatches(conversationId)
        conversation(conversationId)?.takeIf { it.compressedThroughMessageId >= messageId }?.let {
            clearCompressedContext(conversationId)
        }
        setConversationMeta(conversationId)
        return closed
    }

    fun recordUsageModelRequest(assistantMessageId: Long, inputTokens: Long, outputTokens: Long) {
        val message = message(assistantMessageId) ?: return
        if (message.role.lowercase() != "assistant") return
        writableDatabase.insertWithOnConflict(
            "usage_model_requests",
            null,
            ContentValues().apply {
                put("assistant_message_id", assistantMessageId)
                put("conversation_id", message.conversationId)
                put("created_at", message.createdAt)
                put("input_tokens", inputTokens.coerceAtLeast(0L))
                put("output_tokens", outputTokens.coerceAtLeast(0L))
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun usageMessageEvents(startAt: Long, endAt: Long): List<UsageMessageEvent> {
        return readableDatabase.query(
            "usage_message_events",
            arrayOf("message_id", "conversation_id", "role", "created_at"),
            "created_at>=? AND created_at<?",
            arrayOf(startAt.toString(), endAt.toString()),
            null,
            null,
            "created_at ASC, message_id ASC",
        ).use {
            buildList {
                while (it.moveToNext()) {
                    add(UsageMessageEvent(it.getLong(0), it.getLong(1), it.getString(2), it.getLong(3)))
                }
            }
        }
    }

    fun usageModelRequests(startAt: Long, endAt: Long): List<UsageModelRequest> {
        return readableDatabase.rawQuery(
            """
            SELECT r.assistant_message_id,
                   r.conversation_id,
                   r.created_at,
                   r.input_tokens,
                   r.output_tokens,
                   COALESCE(m.model, '')
            FROM usage_model_requests AS r
            LEFT JOIN messages AS m ON m.id = r.assistant_message_id
            WHERE r.created_at >= ? AND r.created_at < ?
            ORDER BY r.created_at ASC, r.assistant_message_id ASC
            """.trimIndent(),
            arrayOf(startAt.toString(), endAt.toString()),
        ).use {
            buildList {
                while (it.moveToNext()) {
                    add(
                        UsageModelRequest(
                            assistantMessageId = it.getLong(0),
                            conversationId = it.getLong(1),
                            createdAt = it.getLong(2),
                            inputTokens = it.getLong(3),
                            outputTokens = it.getLong(4),
                            model = it.getString(5).orEmpty(),
                        ),
                    )
                }
            }
        }
    }

    fun usageModelRequestMessageIds(): Set<Long> {
        return readableDatabase.query(
            "usage_model_requests",
            arrayOf("assistant_message_id"),
            null,
            null,
            null,
            null,
            null,
        ).use {
            buildSet {
                while (it.moveToNext()) add(it.getLong(0))
            }
        }
    }

    private fun recordUsageMessageEvent(messageId: Long, conversationId: Long, role: String, createdAt: Long) {
        writableDatabase.insertWithOnConflict(
            "usage_message_events",
            null,
            ContentValues().apply {
                put("message_id", messageId)
                put("conversation_id", conversationId)
                put("role", role)
                put("created_at", createdAt)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    private fun messageContentForStorage(content: String): String {
        if (!content.contains("\"data_url\"")) return content
        return externalizeInlineAttachmentDataUrls(content, ::persistChatAttachment).content
    }

    private fun messageContentForExport(content: String): String = inlineLocalAttachmentDataUrls(content) { uri, _ ->
        readAttachmentBytes(uri, MAX_STORED_ATTACHMENT_BYTES)
    }

    private fun persistChatAttachment(name: String, mimeType: String, bytes: ByteArray): String {
        require(bytes.size <= MAX_STORED_ATTACHMENT_BYTES) { "Attachment is too large to persist." }
        val directory = File(appContext.filesDir, UploadedFileManager.CHAT_UPLOAD_DIRECTORY).apply { mkdirs() }
        val extension = attachmentExtension(name, mimeType)
        val target = File(directory, "recovered_${UUID.randomUUID()}$extension")
        target.outputStream().use { it.write(bytes) }
        return target.absolutePath
    }

    private fun attachmentExtension(name: String, mimeType: String): String {
        name.substringAfterLast('.', "")
            .takeIf { it.length in 1..10 && it.all(Char::isLetterOrDigit) }
            ?.let { return ".$it" }
        return when (mimeType.lowercase()) {
            "image/png" -> ".png"
            "image/jpeg" -> ".jpg"
            "image/gif" -> ".gif"
            "image/webp" -> ".webp"
            "video/mp4" -> ".mp4"
            "audio/mpeg" -> ".mp3"
            "audio/wav" -> ".wav"
            else -> ".bin"
        }
    }

    private fun readAttachmentBytes(uriText: String, maxBytes: Int): ByteArray? = runCatching {
        val input = when {
            uriText.startsWith("file://", ignoreCase = true) -> {
                val path = Uri.parse(uriText).path ?: return@runCatching null
                File(path).inputStream()
            }
            File(uriText).isFile -> File(uriText).inputStream()
            else -> appContext.contentResolver.openInputStream(Uri.parse(uriText)) ?: return@runCatching null
        }
        input.use {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = it.read(buffer)
                if (read < 0) break
                total += read
                require(total <= maxBytes) { "Attachment exceeds ${maxBytes / 1024 / 1024} MB." }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }.getOrNull()

    /**
     * Older builds stored media data URLs inside the messages.content SQLite row. A single photo could
     * exceed Android's CursorWindow limit, making the conversation crash every time it was reopened.
     * Read those rows in bounded SQL substrings and replace the inline bytes with an app-private path
     * before the normal message query touches them.
     */
    private fun repairInlineMediaAttachments(conversationId: Long) {
        val candidates = readableDatabase.rawQuery(
            "SELECT id, length(content) FROM messages WHERE conversation_id=? AND content LIKE '%<lyra_attachment_v1>%' AND content LIKE '%\"data_url\"%'",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getInt(1))
            }
        }
        candidates.forEach { (messageId, contentLength) ->
            val content = readMessageContentInChunks(messageId, contentLength) ?: return@forEach
            val repaired = externalizeInlineAttachmentDataUrls(content, ::persistChatAttachment)
            if (repaired.attachmentCount <= 0) return@forEach
            writableDatabase.update(
                "messages",
                ContentValues().apply { put("content", repaired.content) },
                "id=?",
                arrayOf(messageId.toString()),
            )
        }
    }

    private fun readMessageContentInChunks(
        messageId: Long,
        contentLength: Int,
        column: String = "content",
    ): String? = runCatching {
        require(column in setOf("content", "thinking", "raw_json"))
        buildString(contentLength.coerceAtLeast(0)) {
            var offset = 1
            while (offset <= contentLength) {
                val chunk = readableDatabase.rawQuery(
                    "SELECT substr($column, ?, ?) FROM messages WHERE id=?",
                    arrayOf(offset.toString(), MESSAGE_CONTENT_CHUNK_CHARS.toString(), messageId.toString()),
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else "" }
                if (chunk.isEmpty()) break
                append(chunk)
                offset += MESSAGE_CONTENT_CHUNK_CHARS
            }
        }
    }.getOrNull()

    /**
     * Attachment URIs embedded in delivered user messages. The pending-input orphan checker must
     * keep a backing file that a delivered message still points at, even after its queue item is
     * gone. Only messages with an attachment marker are read.
     */
    fun userMessageAttachmentUris(): Set<String> {
        val uris = mutableSetOf<String>()
        readableDatabase.query(
            "messages",
            arrayOf(
                "id",
                "length(content)",
                "CASE WHEN length(content) <= $MAX_CURSOR_MESSAGE_CONTENT_CHARS THEN content ELSE NULL END AS bounded_content",
            ),
            "role=? AND content LIKE ?",
            arrayOf("user", "%<lyra_attachment_v1>%"),
            null,
            null,
            "id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val messageId = cursor.getLong(0)
                val contentLength = cursor.getInt(1)
                val content = cursor.getString(2)
                    ?: readMessageContentInChunks(messageId, contentLength)
                    ?: continue
                ATTACHMENT_MARKER_REGEX.findAll(content).forEach { match ->
                    runCatching { JSONObject(match.groupValues[1]).optString("uri") }
                        .getOrNull()
                        ?.trim()
                        ?.takeIf(String::isNotEmpty)
                        ?.let(uris::add)
                }
            }
        }
        return uris
    }

    /** Count context rows without allocating another copy of every message body. */
    fun contextMessageCounts(conversationId: Long, afterMessageId: Long): Pair<Int, Int> =
        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(CASE WHEN role='user' THEN 1 ELSE 0 END), 0) FROM messages WHERE conversation_id=? AND id>?",
            arrayOf(conversationId.toString(), afterMessageId.toString()),
        ).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0) to cursor.getInt(1)
        }

    fun messages(conversationId: Long): List<ChatMessage> {
        repairInlineMediaAttachments(conversationId)
        return readMessages("conversation_id=?", arrayOf(conversationId.toString()))
    }

    private fun readMessages(selection: String, selectionArgs: Array<String>): List<ChatMessage> {
        val cursor = readableDatabase.query(
            "messages",
            arrayOf(
                "id",
                "conversation_id",
                "role",
                "CASE WHEN length(content) <= $MAX_CURSOR_MESSAGE_CONTENT_CHARS THEN content ELSE NULL END AS bounded_content",
                "length(content)",
                "CASE WHEN length(thinking) <= $MAX_CURSOR_MESSAGE_CONTENT_CHARS THEN thinking ELSE NULL END",
                "profile_id",
                "model",
                "tool_call_id",
                "CASE WHEN length(raw_json) <= $MAX_CURSOR_MESSAGE_CONTENT_CHARS THEN raw_json ELSE NULL END",
                "tokens_per_second",
                "deepseek_cache_hit_rate",
                "created_at",
                "length(thinking)",
                "length(raw_json)",
                "token_revision",
                "token_version",
                "prompt_tokens",
                "output_tokens",
            ),
            selection,
            selectionArgs,
            null,
            null,
            "id ASC",
        )
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    val messageId = it.getLong(0)
                    val content = if (it.isNull(3)) {
                        readMessageContentInChunks(messageId, it.getInt(4)).orEmpty()
                    } else {
                        it.getString(3).orEmpty()
                    }
                    add(
                        ChatMessage(
                            id = messageId,
                            conversationId = it.getLong(1),
                            role = it.getString(2),
                            content = content,
                            thinking = if (it.isNull(5)) readMessageContentInChunks(messageId, it.getInt(13), "thinking").orEmpty() else it.getString(5),
                            profileId = it.getString(6),
                            model = it.getString(7),
                            toolCallId = if (it.isNull(8)) null else it.getString(8),
                            rawJson = if (it.isNull(9) && !it.isNull(14)) readMessageContentInChunks(messageId, it.getInt(14), "raw_json") else if (it.isNull(9)) null else it.getString(9),
                            tokensPerSecond = it.getDouble(10),
                            deepSeekCacheHitRate = it.getDouble(11).takeIf { rate -> rate >= 0.0 },
                            createdAt = it.getLong(12),
                            tokenRevision = it.getLong(15),
                            tokenCacheVersion = it.getInt(16),
                            cachedTokenCosts = if (it.getInt(16) == 0) null else MessageTokenCosts(it.getLong(17), it.getLong(18)),
                        ),
                    )
                }
            }
        }
    }

    fun exportJson(): JSONObject {
        return JSONObject()
            .put("schema", "lyra_conversations_backup_v1")
            .put("projects", JSONArray().also { array ->
                (projects(archived = false) + projects(archived = true)).forEach { project ->
                    array.put(
                        JSONObject()
                            .put("id", project.id)
                            .put("name", project.name)
                            .put("workspaceUri", project.workspaceUri)
                            .put("createdAt", project.createdAt)
                            .put("updatedAt", project.updatedAt)
                            .put("pinnedAt", project.pinnedAt)
                            .put("archivedAt", project.archivedAt),
                    )
                }
            })
            .put("conversations", JSONArray().also { array ->
                conversations(includeSubAgents = true, archived = null).forEach { conversation ->
                    array.put(
                        JSONObject()
                            .put("id", conversation.id)
                            .put("title", conversation.title)
                            .put("status", conversation.status)
                            .put("profileId", conversation.profileId)
                            .put("model", conversation.model)
                            .put("createdAt", conversation.createdAt)
                            .put("updatedAt", conversation.updatedAt)
                            .put("pinnedAt", conversation.pinnedAt)
                            .put("archivedAt", conversation.archivedAt)
                            .put("mode", conversation.mode)
                            .put("workspaceUri", conversation.workspaceUri)
                            .put("projectId", conversation.projectId)
                            .put("parentConversationId", conversation.parentConversationId)
                            .put("compressedContext", conversation.compressedContext)
                            .put("compressedMessageCount", messages(conversation.id).count { it.id <= conversation.compressedThroughMessageId })
                            .put("autoCompressionMode", conversation.autoCompressionMode)
                            .put("autoCompressionTurnThreshold", conversation.autoCompressionTurnThreshold)
                            .put("autoCompressionTokenThreshold", conversation.autoCompressionTokenThreshold)
                            .put("messages", JSONArray().also { messages ->
                                messages(conversation.id).forEach { message ->
                                    messages.put(
                                        JSONObject()
                                            .put("role", message.role)
                                            .put("content", messageContentForExport(message.content))
                                            .put("thinking", message.thinking)
                                            .put("profileId", message.profileId)
                                            .put("model", message.model)
                                            .put("toolCallId", message.toolCallId)
                                            .put("rawJson", message.rawJson)
                                            .put("tokensPerSecond", message.tokensPerSecond)
                                            .put("deepSeekCacheHitRate", message.deepSeekCacheHitRate)
                                            .put("createdAt", message.createdAt),
                                    )
                                }
                            }),
                    )
                }
            })
    }

    fun importJson(root: JSONObject, mode: String): String {
        val array = root.optJSONArray("conversations") ?: return appContext.getString(R.string.notice_no_compatible_data)
        return writableDatabase.transaction { importConversations(root, array, mode) }
    }

    private fun SQLiteDatabase.importConversations(root: JSONObject, array: JSONArray, mode: String): String {
        if (mode == "replace") {
            delete("usage_model_requests", null, null)
            delete("usage_message_events", null, null)
            delete("sub_agent_tasks", null, null)
            delete("messages", null, null)
            delete("conversations", null, null)
            delete("projects", null, null)
        }
        val importedProjectIds = mutableMapOf<Long, Long>()
        val projectArray = root.optJSONArray("projects") ?: JSONArray()
        for (projectIndex in 0 until projectArray.length()) {
            val project = projectArray.optJSONObject(projectIndex) ?: continue
            val exportedId = project.optLong("id", 0L)
            val createdAt = project.optLong("createdAt", System.currentTimeMillis())
            val name = project.optString("name").ifBlank { appContext.getString(R.string.default_project_name) }
            val workspaceUri = project.optString("workspaceUri")
            val updatedAt = project.optLong("updatedAt", createdAt)
            val archivedAt = project.optLong("archivedAt", 0L)
            val importedId = if (mode != "replace") {
                importedProjectId(name, workspaceUri, createdAt, updatedAt, archivedAt)
            } else {
                null
            } ?: createImportedProject(
                name = name,
                workspaceUri = workspaceUri,
                createdAt = createdAt,
                updatedAt = updatedAt,
                pinnedAt = project.optLong("pinnedAt", 0L),
                archivedAt = archivedAt,
            )
            if (exportedId > 0L && importedId > 0L) importedProjectIds[exportedId] = importedId
        }
        // Backups are ordered by activity, so a child may precede its parent.
        val conversationIds = mutableMapOf<Long, Long>()
        val childParents = mutableMapOf<Long, Long>()
        var importedConversations = 0
        var importedMessages = 0
        var skippedConversations = 0
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val importedMode = item.optString("mode").ifBlank { MODE_NORMAL }
            if (importedMode == "roleplay") {
                skippedConversations++
                continue
            }
            val title = item.optString("title").ifBlank { appContext.getString(R.string.default_import_title) }
            val exportedCreatedAt = item.optLong("createdAt", System.currentTimeMillis())
            val exportedUpdatedAt = item.optLong("updatedAt", exportedCreatedAt)
            val messages = item.optJSONArray("messages") ?: JSONArray()
            val mappedProjectId = importedProjectIds[item.optLong("projectId", 0L)] ?: 0L
            val exportedId = item.optLong("id")
            val existingId = if (mode == "replace") null else matchingConversationId(
                    title = title,
                    profileId = item.optString("profileId"),
                    model = item.optString("model"),
                    createdAt = exportedCreatedAt,
                    updatedAt = exportedUpdatedAt,
                    mode = importedMode,
                    archivedAt = item.optLong("archivedAt", 0L),
                    projectId = mappedProjectId,
                    messages = messages,
                )
            if (existingId != null) {
                if (exportedId > 0L) conversationIds[exportedId] = existingId
                skippedConversations++
                continue
            }
            val conversationId = createImportedConversation(
                profileId = item.optString("profileId"),
                model = item.optString("model"),
                title = title,
                status = item.optString("status").ifBlank { STATUS_IDLE },
                createdAt = exportedCreatedAt,
                updatedAt = exportedUpdatedAt,
                pinnedAt = item.optLong("pinnedAt", 0L),
                archivedAt = item.optLong("archivedAt", 0L),
                mode = importedMode,
                workspaceUri = item.optString("workspaceUri"),
                compressedContext = item.optString("compressedContext"),
                autoCompressionMode = item.optString("autoCompressionMode").ifBlank { AUTO_COMPRESSION_OFF },
                autoCompressionTurnThreshold = item.optInt("autoCompressionTurnThreshold", DEFAULT_AUTO_COMPRESSION_TURNS),
                autoCompressionTokenThreshold = item.optLong("autoCompressionTokenThreshold", DEFAULT_AUTO_COMPRESSION_TOKENS),
                projectId = mappedProjectId,
            )
            if (exportedId > 0L) conversationIds[exportedId] = conversationId
            if (importedMode == MODE_SUBAGENT) childParents[conversationId] = item.optLong("parentConversationId")
            for (messageIndex in 0 until messages.length()) {
                val message = messages.optJSONObject(messageIndex) ?: continue
                addImportedMessage(
                    conversationId = conversationId,
                    role = message.optString("role"),
                    content = message.optString("content"),
                    thinking = message.optString("thinking"),
                    profileId = message.optString("profileId"),
                    model = message.optString("model"),
                    toolCallId = message.optString("toolCallId").ifBlank { null },
                    rawJson = message.optString("rawJson").ifBlank { null },
                    tokensPerSecond = message.optDouble("tokensPerSecond", 0.0),
                    deepSeekCacheHitRate = message.optDouble("deepSeekCacheHitRate", -1.0).takeIf { it >= 0.0 },
                    createdAt = message.optLong("createdAt", exportedCreatedAt + messageIndex),
                )
                importedMessages++
            }
            val compressedCount = item.optInt("compressedMessageCount", 0).coerceAtLeast(0)
            if (item.optString("compressedContext").isNotBlank() && compressedCount > 0) {
                messages(conversationId).getOrNull(compressedCount - 1)?.let { through ->
                    setCompressedContext(conversationId, item.optString("compressedContext"), through.id)
                }
            }
            importedConversations++
        }
        childParents.forEach { (child, exportedParent) ->
            val parent = conversationIds[exportedParent] ?: return@forEach
            update("conversations", ContentValues().apply { put("parent_conversation_id", parent) },
                "id=?", arrayOf(child.toString()))
        }
        return buildString {
            append(appContext.getString(R.string.import_result_conversations, importedConversations, importedMessages))
            if (skippedConversations > 0) append(appContext.getString(R.string.import_result_skipped, skippedConversations))
        }
    }

    private fun matchingConversationId(
        title: String,
        profileId: String,
        model: String,
        createdAt: Long,
        updatedAt: Long,
        mode: String,
        archivedAt: Long,
        projectId: Long,
        messages: JSONArray,
    ): Long? {
        val exportedSignature = importedMessagesSignature(messages)
        return readableDatabase.query(
            "conversations",
            arrayOf("id"),
            "title=? AND profile_id=? AND model=? AND created_at=? AND updated_at=? AND mode=? AND archived_at=? AND project_id=?",
            arrayOf(
                if (mode == MODE_SUBAGENT) title else title.take(120),
                profileId,
                model,
                createdAt.toString(),
                updatedAt.toString(),
                mode,
                archivedAt.toString(),
                projectId.toString(),
            ),
            null,
            null,
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (storedMessagesSignature(cursor.getLong(0)) == exportedSignature) return@use cursor.getLong(0)
            }
            null
        }
    }

    private fun importedMessagesSignature(messages: JSONArray): String {
        return buildString {
            append(messages.length()).append('|')
            for (index in 0 until messages.length()) {
                val message = messages.optJSONObject(index) ?: continue
                append(message.optString("role")).append('\u001F')
                append(message.optString("content")).append('\u001F')
                append(message.optString("thinking")).append('\u001F')
                append(message.optString("profileId")).append('\u001F')
                append(message.optString("model")).append('\u001F')
                append(message.optString("toolCallId")).append('\u001F')
                append(message.optString("rawJson")).append('\u001F')
                append(message.optLong("createdAt")).append('\u001E')
            }
        }
    }

    private fun storedMessagesSignature(conversationId: Long): String {
        return buildString {
            val rows = messages(conversationId)
            append(rows.size).append('|')
            rows.forEach { message ->
                append(message.role).append('\u001F')
                append(messageContentForExport(message.content)).append('\u001F')
                append(message.thinking).append('\u001F')
                append(message.profileId).append('\u001F')
                append(message.model).append('\u001F')
                append(message.toolCallId.orEmpty()).append('\u001F')
                append(message.rawJson.orEmpty()).append('\u001F')
                append(message.createdAt).append('\u001E')
            }
        }
    }

    fun openAiMessages(conversationId: Long, excludeMessageId: Long? = null, maxMessages: Int = 40): JSONArray {
        val source = messages(conversationId).filter { it.id != excludeMessageId }
        val groups = mutableListOf<List<JSONObject>>()
        var index = 0
        while (index < source.size) {
            val message = source[index]
            if (message.role == "tool") {
                index++
                continue
            }

            val json = message.toOpenAiJson()
            if (json.hasToolCalls()) {
                val requiredToolIds = json.toolCallIds()
                val toolMessages = mutableListOf<JSONObject>()
                var next = index + 1
                while (next < source.size && source[next].role == "tool") {
                    val tool = source[next]
                    val toolCallId = tool.toolCallId.orEmpty()
                    if (toolCallId in requiredToolIds) {
                        toolMessages.add(tool.toToolJson())
                    }
                    next++
                }
                val returnedToolIds = toolMessages.map { it.optString("tool_call_id") }.toSet()
                if (requiredToolIds.isNotEmpty() && returnedToolIds.containsAll(requiredToolIds)) {
                    groups.add(listOf(json) + toolMessages)
                }
                index = next
            } else {
                groups.add(listOf(json))
                index++
            }
        }
        return groups.takeLastMessages(maxMessages)
    }

    private fun ChatMessage.toOpenAiJson(): JSONObject {
        val raw = rawJson?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?.also {
                sanitizeAssistantRaw(it)
                it.remove(com.yukisoffd.lyracode.ai.LYRA_USAGE_KEY)
            }
        return raw ?: JSONObject()
            .put("role", role)
            .put("content", if (role == "assistant") cleanGeneratedText(content) else content)
            .apply {
                if (role == "assistant" && thinking.isNotBlank()) {
                    put("reasoning_content", cleanGeneratedText(thinking))
                }
            }
    }

    private fun ChatMessage.toToolJson(): JSONObject = JSONObject()
        .put("role", "tool")
        .put("tool_call_id", toolCallId)
        .put("content", content)

    private fun JSONObject.hasToolCalls(): Boolean {
        if (optString("role") != "assistant") return false
        return (optJSONArray("tool_calls")?.length() ?: 0) > 0
    }

    private fun JSONObject.toolCallIds(): Set<String> {
        val calls = optJSONArray("tool_calls") ?: return emptySet()
        return buildSet {
            for (index in 0 until calls.length()) {
                calls.optJSONObject(index)?.optString("id").orEmpty().takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
    }

    private fun List<List<JSONObject>>.takeLastMessages(maxMessages: Int): JSONArray {
        val selected = ArrayDeque<List<JSONObject>>()
        var count = 0
        asReversed().forEach { group ->
            if (selected.isNotEmpty() && count + group.size > maxMessages) return@forEach
            selected.addFirst(group)
            count += group.size
        }
        return JSONArray().apply {
            selected.forEach { group -> group.forEach { put(it) } }
        }
    }

    private fun sanitizeAssistantRaw(raw: JSONObject) {
        if (raw.optString("role") != "assistant") return
        if (raw.has("content") && !raw.isNull("content")) {
            raw.put("content", cleanGeneratedText(raw.optString("content")))
        }
        if (raw.has("reasoning_content") && !raw.isNull("reasoning_content")) {
            raw.put("reasoning_content", cleanGeneratedText(raw.optString("reasoning_content")))
        }
    }

    private fun cleanGeneratedText(text: String): String {
        return text.replace(Regex("(?:null){4,}", RegexOption.IGNORE_CASE), "").trim()
    }

    companion object {
        const val AUTO_COMPRESSION_OFF = "off"
        const val AUTO_COMPRESSION_TURNS = "turns"
        const val AUTO_COMPRESSION_TOKENS = "tokens"
        const val DEFAULT_AUTO_COMPRESSION_TURNS = 20
        const val DEFAULT_AUTO_COMPRESSION_TOKENS = 131_072L
        private const val MAX_STORED_ATTACHMENT_BYTES = 8 * 1024 * 1024
        private const val MESSAGE_CONTENT_CHUNK_CHARS = 256 * 1024
        private const val MAX_CURSOR_MESSAGE_CONTENT_CHARS = 128 * 1024
        private val ATTACHMENT_MARKER_REGEX = Regex("<lyra_attachment_v1>([\\s\\S]*?)</lyra_attachment_v1>")
        val AUTO_COMPRESSION_MODES = setOf(AUTO_COMPRESSION_OFF, AUTO_COMPRESSION_TURNS, AUTO_COMPRESSION_TOKENS)
        private val CONVERSATION_COLUMNS = arrayOf(
            "id", "title", "status", "profile_id", "model", "created_at", "updated_at",
            "pinned_at", "archived_at", "mode", "workspace_uri", "compressed_context",
            "compressed_through_message_id", "auto_compression_mode",
            "auto_compression_turn_threshold", "auto_compression_token_threshold", "project_id", "parent_conversation_id",
        )
        private val PROJECT_COLUMNS = arrayOf(
            "id", "name", "workspace_uri", "created_at", "updated_at", "pinned_at", "archived_at",
        )
        const val STATUS_IDLE = "idle"
        const val STATUS_RUNNING = "running"
        const val STATUS_INTERRUPTED = "interrupted"
        const val MODE_NORMAL = "normal"
        const val MODE_SUBAGENT = "subagent"
        const val MODE_TASK = "task"

        /** Delivered batch rows are kept this long for debugging, then pruned. */
        private const val SUB_AGENT_TASK_RETENTION_MS = 30L * 24 * 60 * 60 * 1000

        /** One column list for every read of a batch row, so the index constants stay true. */
        private val SUB_AGENT_TASK_COLUMNS = arrayOf(
            "task_index",
            "task_text",
            "write_paths",
            "read_only",
            "expected_output",
            "capability_hint",
            "child_conversation_id",
            "status",
            "user_message_id",
            "batch_id",
            "preferred_agent",
            "tool_call_id",
            "updated_at",
            "reasoning_effort",
        )
        private const val SUB_AGENT_TASK_INDEX = 0
        private const val SUB_AGENT_TASK_TEXT = 1
        private const val SUB_AGENT_TASK_WRITE_PATHS = 2
        private const val SUB_AGENT_TASK_READ_ONLY = 3
        private const val SUB_AGENT_TASK_EXPECTED_OUTPUT = 4
        private const val SUB_AGENT_TASK_CAPABILITY_HINT = 5
        private const val SUB_AGENT_TASK_CHILD_CONVERSATION_ID = 6
        private const val SUB_AGENT_TASK_STATUS = 7
        private const val SUB_AGENT_TASK_USER_MESSAGE_ID = 8
        private const val SUB_AGENT_TASK_BATCH_ID = 9
        private const val SUB_AGENT_TASK_PREFERRED_AGENT = 10
        private const val SUB_AGENT_TASK_TOOL_CALL_ID = 11
        private const val SUB_AGENT_TASK_UPDATED_AT = 12
        private const val SUB_AGENT_TASK_REASONING_EFFORT = 13
    }
}
