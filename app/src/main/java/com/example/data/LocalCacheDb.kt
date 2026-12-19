package com.example.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * Cache local leve em SQLite nativo (zero biblioteca externa).
 * Mantém sessões, mensagens (incluindo ferramentas e aprovações) e modelos para uso offline.
 */
class LocalCacheDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    private val appContext = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sessions (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                preview TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                sort_order INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS messages (
                id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                item_type TEXT NOT NULL,
                content TEXT NOT NULL,
                timestamp TEXT NOT NULL,
                command TEXT,
                approval_status TEXT,
                tool_icon TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_messages_session ON messages(session_id, sort_order)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS models (
                provider TEXT NOT NULL,
                model_id TEXT NOT NULL,
                is_primary INTEGER NOT NULL,
                sort_order INTEGER NOT NULL,
                PRIMARY KEY (provider, model_id)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS messages")
        db.execSQL("DROP TABLE IF EXISTS sessions")
        db.execSQL("DROP TABLE IF EXISTS models")
        onCreate(db)
    }

    fun saveSessions(sessions: List<ChatSession>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("sessions", null, null)
            sessions.forEachIndexed { index, session ->
                val cv = ContentValues().apply {
                    put("id", session.id)
                    put("title", session.title)
                    put("preview", session.preview)
                    put("updated_at", session.timestampLabel)
                    put("sort_order", index)
                }
                db.insert("sessions", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadSessions(): List<ChatSession> {
        val result = mutableListOf<ChatSession>()
        val db = readableDatabase
        db.rawQuery(
            "SELECT id, title, preview, updated_at FROM sessions ORDER BY sort_order ASC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val messages = loadMessages(id)
                val hasPendingApproval = messages.any {
                    it is ChatItem.ApprovalRequest && it.status == ApprovalStatus.PENDING
                }
                result += ChatSession(
                    id = id,
                    title = cursor.getString(1),
                    preview = cursor.getString(2),
                    timestampLabel = cursor.getString(3),
                    status = if (hasPendingApproval) SessionStatus.WAITING_APPROVAL else SessionStatus.IDLE,
                    messages = messages,
                )
            }
        }
        return result
    }

    fun saveMessages(sessionId: String, messages: List<ChatItem>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("messages", "session_id = ?", arrayOf(sessionId))
            messages.forEachIndexed { index, item ->
                val cv = ContentValues().apply {
                    put("id", item.id)
                    put("session_id", sessionId)
                    put("sort_order", index)
                    when (item) {
                        is ChatItem.UserMessage -> {
                            put("item_type", TYPE_USER)
                            put("content", item.text)
                            put("timestamp", item.timestamp)
                        }
                        is ChatItem.AssistantMessage -> {
                            put("item_type", TYPE_ASSISTANT)
                            put("content", item.text)
                            put("timestamp", item.timestamp)
                        }
                        is ChatItem.ToolExecution -> {
                            put("item_type", TYPE_TOOL)
                            put("content", item.commandText)
                            put("timestamp", "")
                            put("tool_icon", item.iconType.name)
                        }
                        is ChatItem.ApprovalRequest -> {
                            put("item_type", TYPE_APPROVAL)
                            put("content", item.description)
                            put("timestamp", "")
                            put("command", item.command)
                            put("approval_status", item.status.name)
                        }
                    }
                }
                db.insert("messages", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadMessages(sessionId: String): List<ChatItem> {
        val list = mutableListOf<ChatItem>()
        val db = readableDatabase
        db.rawQuery(
            """
            SELECT id, item_type, content, timestamp, command, approval_status, tool_icon
            FROM messages
            WHERE session_id = ?
            ORDER BY sort_order ASC
            """.trimIndent(),
            arrayOf(sessionId),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val type = cursor.getString(1)
                val content = cursor.getString(2)
                val timestamp = cursor.getString(3)
                val command = cursor.getString(4) ?: ""
                val approvalStatusRaw = cursor.getString(5)
                val toolIconRaw = cursor.getString(6)

                when (type) {
                    TYPE_USER -> list += ChatItem.UserMessage(
                        id = id,
                        text = content,
                        timestamp = timestamp,
                        sendState = MessageSendState.SENT,
                    )
                    TYPE_ASSISTANT -> list += ChatItem.AssistantMessage(
                        id = id,
                        text = content,
                        timestamp = timestamp,
                        isStreaming = false,
                    )
                    TYPE_TOOL -> {
                        val icon = ToolIconType.entries.firstOrNull { it.name == toolIconRaw }
                            ?: ToolIconType.TERMINAL
                        list += ChatItem.ToolExecution(
                            id = id,
                            iconType = icon,
                            commandText = content,
                        )
                    }
                    TYPE_APPROVAL -> {
                        val status = ApprovalStatus.entries.firstOrNull { it.name == approvalStatusRaw }
                            ?: ApprovalStatus.PENDING
                        list += ChatItem.ApprovalRequest(
                            id = id,
                            description = content,
                            command = command,
                            status = status,
                        )
                    }
                }
            }
        }
        return list
    }

    fun saveModels(models: List<AiModel>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("models", null, null)
            models.forEachIndexed { index, model ->
                val cv = ContentValues().apply {
                    put("provider", model.providerGroup)
                    put("model_id", model.id)
                    put("is_primary", if (model.isPrimary) 1 else 0)
                    put("sort_order", index)
                }
                db.insert("models", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadModels(): List<AiModel> {
        val result = mutableListOf<AiModel>()
        val db = readableDatabase
        db.rawQuery(
            "SELECT provider, model_id, is_primary FROM models ORDER BY sort_order ASC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val provider = cursor.getString(0)
                val id = cursor.getString(1)
                val isPrimary = cursor.getInt(2) == 1
                result += AiModel(
                    id = id,
                    providerGroup = provider,
                    name = id,
                    description = provider,
                    isPrimary = isPrimary,
                )
            }
        }
        return result
    }

    fun clearAllCache() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("messages", null, null)
            db.delete("sessions", null, null)
            db.delete("models", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        db.execSQL("VACUUM")
    }

    fun getCacheSizeBytes(): Long {
        val dbFile: File = appContext.getDatabasePath(DB_NAME)
        val mainSize = if (dbFile.exists()) dbFile.length() else 0L
        val walFile = File(dbFile.path + "-wal")
        val walSize = if (walFile.exists()) walFile.length() else 0L
        val shmFile = File(dbFile.path + "-shm")
        val shmSize = if (shmFile.exists()) shmFile.length() else 0L
        return mainSize + walSize + shmSize
    }

    companion object {
        private const val DB_NAME = "termai_cache.db"
        private const val DB_VERSION = 1
        private const val TYPE_USER = "user"
        private const val TYPE_ASSISTANT = "assistant"
        private const val TYPE_TOOL = "tool"
        private const val TYPE_APPROVAL = "approval"
    }
}
