package io.github.koyatofu.astr.data.memory

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import io.github.koyatofu.astr.arch.data.Repository
import io.github.koyatofu.astr.data.crypto.TextCipher
import io.github.koyatofu.astr.data.dataCatching
import javax.inject.Inject
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 覚えていることの分類。
 *
 * 値の名前を文字で DB に保存する。名前を変えるときは移行が要る。
 */
enum class MemoryCategory {
    /** 基本情報。 */
    BASIC,

    /** 好み。 */
    PREFERENCE,

    /** 話し方と返し方。 */
    STYLE,

    /** 人間関係。 */
    RELATION,

    /** 目標。 */
    GOAL,

    /** 生活リズム。 */
    RHYTHM,
    OTHER
}

/** 覚えていることの 1 件。[readable] が false なら、鍵がなくて文を元に戻せない。 */
data class Memory(
    val id: Long,
    val category: MemoryCategory,
    val text: String,
    /** 直す前の文。直したことがなければ null。 */
    val previousText: String?,
    val readable: Boolean,
    /** 覚えた日時。文を直したら、直した日時。 */
    val learnedAt: Instant,
    /** 見出し。双子（AI）は、これを見て中身を読むものを選ぶ。付けていなければ null。 */
    val title: String? = null,
    /** 呼び名のように、AI にいつも中身を送るもの。 */
    val alwaysSent: Boolean = false
) {
    val heading: String get() = title ?: text.take(HEADING_LENGTH)

    private companion object {
        const val HEADING_LENGTH = 20
    }
}

/** 覚える前の 1 件。項目は [Memory] と同じ。 */
data class NewMemory(
    val category: MemoryCategory,
    val text: String,
    val title: String? = null,
    val alwaysSent: Boolean = false
)

/** 覚えていること。文と見出しは暗号にして置く。 */
interface MemoryRepository : Repository {
    /** 新しい順。 */
    val memories: Flow<List<Memory>>

    suspend fun read(): Result<List<Memory>>

    suspend fun add(memory: NewMemory, learnedAt: Instant): Result<Long>

    /** [memory] の番号の行を、[memory] の中身に置き換える。 */
    suspend fun update(memory: Memory): Result<Unit>

    suspend fun remove(id: Long): Result<Unit>
}

/** 端末のデータベースに置く、覚えていること。 */
internal class RoomMemoryRepository @Inject constructor(
    private val dao: MemoryDao,
    private val cipher: TextCipher
) : MemoryRepository {
    override val memories: Flow<List<Memory>> =
        dao.observeAll().map { rows -> rows.map { it.toModel() } }

    override suspend fun read(): Result<List<Memory>> = dataCatching { memories.first() }

    override suspend fun add(memory: NewMemory, learnedAt: Instant): Result<Long> = dataCatching {
        dao.insert(
            MemoryEntity(
                category = memory.category,
                text = cipher.encrypt(memory.text),
                learnedAt = learnedAt,
                title = memory.title?.let { cipher.encrypt(it) },
                alwaysSent = memory.alwaysSent
            )
        )
    }

    override suspend fun update(memory: Memory): Result<Unit> = dataCatching {
        val changed = dao.update(
            MemoryEntity(
                id = memory.id,
                category = memory.category,
                text = cipher.encrypt(memory.text),
                previousText = memory.previousText?.let { cipher.encrypt(it) },
                learnedAt = memory.learnedAt,
                title = memory.title?.let { cipher.encrypt(it) },
                alwaysSent = memory.alwaysSent
            )
        )
        check(changed == 1) { "記憶が見つからない" }
    }

    override suspend fun remove(id: Long): Result<Unit> = dataCatching { dao.delete(id) }

    private suspend fun MemoryEntity.toModel(): Memory {
        val plain = cipher.decrypt(text)
        return Memory(
            id = id,
            category = category,
            text = plain ?: LOST,
            previousText = previousText?.let { cipher.decrypt(it) },
            readable = plain != null,
            learnedAt = learnedAt,
            title = title?.let { cipher.decrypt(it) },
            alwaysSent = alwaysSent
        )
    }

    private companion object {
        const val LOST = "（読めなくなった記憶）"
    }
}

/** 覚えていることの 1 行。文と見出しは暗号の文字列。 */
@Entity(tableName = "memories")
internal data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: MemoryCategory,
    val text: String,
    @ColumnInfo(name = "previous_text") val previousText: String? = null,
    @ColumnInfo(name = "learned_at") val learnedAt: Instant,
    val title: String? = null,
    @ColumnInfo(name = "always_sent", defaultValue = "0") val alwaysSent: Boolean = false
)

@Dao
internal interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY learned_at DESC, id DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Insert
    suspend fun insert(memory: MemoryEntity): Long

    @Update
    suspend fun update(memory: MemoryEntity): Int

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)
}
