package io.github.koyatofu.astr.data.memory

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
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
    val learnedAt: Instant
)

/** 覚えていること。文は暗号にして置く。 */
interface MemoryRepository : Repository {
    /** 新しい順。 */
    val memories: Flow<List<Memory>>

    suspend fun read(): Result<List<Memory>>

    suspend fun add(category: MemoryCategory, text: String, learnedAt: Instant): Result<Long>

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

    override suspend fun add(
        category: MemoryCategory,
        text: String,
        learnedAt: Instant
    ): Result<Long> = dataCatching {
        dao.insert(
            MemoryEntity(category = category, text = cipher.encrypt(text), learnedAt = learnedAt)
        )
    }

    override suspend fun update(memory: Memory): Result<Unit> = dataCatching {
        val changed = dao.update(
            memory.id,
            memory.category,
            cipher.encrypt(memory.text),
            memory.previousText?.let { cipher.encrypt(it) },
            memory.learnedAt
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
            learnedAt = learnedAt
        )
    }

    private companion object {
        const val LOST = "（読めなくなった記憶）"
    }
}

/** 覚えていることの 1 行。文は暗号の文字列。 */
@Entity(tableName = "memories")
internal data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: MemoryCategory,
    val text: String,
    @ColumnInfo(name = "previous_text") val previousText: String? = null,
    @ColumnInfo(name = "learned_at") val learnedAt: Instant
)

@Dao
internal interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY learned_at DESC, id DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Insert
    suspend fun insert(memory: MemoryEntity): Long

    @Query(
        """
        UPDATE memories SET category = :category, text = :text, previous_text = :previousText,
            learned_at = :learnedAt
        WHERE id = :id
        """
    )
    suspend fun update(
        id: Long,
        category: MemoryCategory,
        text: String,
        previousText: String?,
        learnedAt: Instant
    ): Int

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)
}
