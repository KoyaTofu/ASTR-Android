package io.github.koyatofu.astr.data.timer

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import io.github.koyatofu.astr.arch.data.Repository
import io.github.koyatofu.astr.data.dataCatching
import javax.inject.Inject
import kotlin.time.Instant

/** 保存してあるタイマー。[label] は、付けていなければ null。 */
data class SavedTimer(val id: Long, val label: String?, val dueAt: Instant)

/** 動いているタイマー。止めたら行を消し、履歴は残さない。 */
interface TimerRepository : Repository {
    /** 鳴る時刻の早い順。 */
    suspend fun read(): Result<List<SavedTimer>>

    /** 足して、番号を返す。 */
    suspend fun add(label: String?, dueAt: Instant): Result<Long>

    suspend fun remove(ids: Collection<Long>): Result<Unit>
}

/** 端末のデータベースに置くタイマー。 */
internal class RoomTimerRepository @Inject constructor(private val dao: TimerDao) :
    TimerRepository {
    override suspend fun read(): Result<List<SavedTimer>> =
        dataCatching { dao.findAll().map { SavedTimer(it.id, it.label, it.dueAt) } }

    override suspend fun add(label: String?, dueAt: Instant): Result<Long> =
        dataCatching { dao.insert(TimerEntity(label = label, dueAt = dueAt)) }

    override suspend fun remove(ids: Collection<Long>): Result<Unit> =
        dataCatching { dao.delete(ids) }
}

/** タイマーの 1 行。 */
@Entity(tableName = "timers")
internal data class TimerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String?,
    @ColumnInfo(name = "due_at") val dueAt: Instant
)

@Dao
internal interface TimerDao {
    @Query("SELECT * FROM timers ORDER BY due_at, id")
    suspend fun findAll(): List<TimerEntity>

    @Insert
    suspend fun insert(timer: TimerEntity): Long

    @Query("DELETE FROM timers WHERE id IN (:ids)")
    suspend fun delete(ids: Collection<Long>)
}
