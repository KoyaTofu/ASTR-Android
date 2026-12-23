package io.github.koyatofu.astr.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.koyatofu.astr.data.crypto.FakeTextCipher
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.data.memory.NewMemory
import io.github.koyatofu.astr.data.memory.RoomMemoryRepository
import io.github.koyatofu.astr.data.timetable.RoomTimetableRepository
import io.github.koyatofu.astr.data.timetable.Timetable
import java.io.File
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AstrDatabaseMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    // 書き出してある前の版の表の形から、前の版のデータベースを作る
    private fun createVersion1(): SQLiteDatabase {
        val file = context.getDatabasePath(NAME).apply { parentFile?.mkdirs() }
        val schema = Json.parseToJsonElement(File(SCHEMA).readText())
            .jsonObject.getValue("database").jsonObject
        return SQLiteDatabase.openOrCreateDatabase(file, null).apply {
            schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { entity ->
                val table = entity.text("tableName")
                execSQL(entity.text("createSql").replace(TABLE, table))
                entity["indices"]?.jsonArray?.forEach {
                    execSQL(it.jsonObject.text("createSql").replace(TABLE, table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { execSQL(it.jsonPrimitive.content) }
            version = 1
        }
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    // region 前の版からの移行

    /**
     * 番号：TEST-QUIET-16
     * 確かめること：前の版のデータベースから、会話と使用量を残したまま新しい形に移ること。
     * 成功の条件：会話セッションと使用量が残り、時間割は空で読める。
     */
    @Test
    fun version1_keepsConversationAndUsage() = runTest {
        createVersion1().use {
            it.execSQL(
                "INSERT INTO chat_sessions (id, session_date, started_at) " +
                    "VALUES (7, '2026-12-22', 1000)"
            )
            it.execSQL(
                "INSERT INTO messages (id, session_id, created_at, speaker, input, text, " +
                    "status, has_attachments) VALUES (3, 7, 1000, 'USER', 'TEXT', '一', 'OK', 0)"
            )
            it.execSQL(
                "INSERT INTO `usage` VALUES (1, 1000, 'CONVERSATION', 'model', 1, 2, 3, 4, 5)"
            )
        }
        val database = Room.databaseBuilder(context, AstrDatabase::class.java, NAME).build()
        try {
            val session = database.conversationDao().findOpenSession()
            assertEquals(7L, session?.id)
            assertEquals("一", database.conversationDao().observeMessages(7).first().single().text)
            val total = database.usageDao().observeTotal(Instant.fromEpochSeconds(0)).first()
            assertEquals(5L, total.costMicroUsd)
            assertEquals(
                Timetable(),
                RoomTimetableRepository(database.timetableDao()).timetable.first()
            )
        } finally {
            database.close()
        }
    }

    /**
     * 番号：TEST-MEM-15
     * 確かめること：前の版のデータベースから移った後に、記憶を足せること。議事録が残ること。
     * 成功の条件：記憶は空で始まり、足した行を読める。前の発言が 1 件残る。
     */
    @Test
    fun version1_canStoreMemories() = runTest {
        createVersion1().use {
            it.execSQL(
                "INSERT INTO chat_sessions (id, session_date, started_at) " +
                    "VALUES (7, '2026-12-22', 1000)"
            )
            it.execSQL(
                "INSERT INTO messages (id, session_id, created_at, speaker, input, text, " +
                    "status, has_attachments) VALUES (3, 7, 1000, 'USER', 'TEXT', '一', 'OK', 0)"
            )
        }
        val database = Room.databaseBuilder(context, AstrDatabase::class.java, NAME).build()
        try {
            val memories = RoomMemoryRepository(database.memoryDao(), FakeTextCipher())
            assertTrue(memories.read().getOrThrow().isEmpty())
            val cat = NewMemory(MemoryCategory.BASIC, "猫")
            memories.add(cat, Instant.fromEpochSeconds(1)).getOrThrow()
            assertEquals("猫", memories.read().getOrThrow().single().text)
            assertEquals("一", database.conversationDao().observeMessages(7).first().single().text)
        } finally {
            database.close()
        }
    }

    // endregion

    private companion object {
        const val NAME = "migration.db"
        const val TABLE = "\${TABLE_NAME}"
        const val SCHEMA = "schemas/io.github.koyatofu.astr.data.db.AstrDatabase/1.json"
    }
}
