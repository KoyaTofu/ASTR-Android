package io.github.koyatofu.astr.data.quiet

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import io.github.koyatofu.astr.arch.data.Repository
import io.github.koyatofu.astr.data.dataCatching
import javax.inject.Inject
import kotlin.time.Instant

/**
 * 聞かないモードの、保存しておく状態。
 *
 * [until] が null なら、解除するまで。[syncedAt] は最後に合わせた時刻で、
 * アプリが止まっていた間に始まった聞かない時間を見つけるのに使う。
 * [releasedUntil] は、時間割の聞かない時間の途中で解除したときの、その聞かない時間の終わり。
 */
data class QuietStatus(
    val on: Boolean,
    val until: Instant?,
    val syncedAt: Instant,
    val releasedUntil: Instant? = null
)

/** 聞かないモードの今の状態。 */
interface QuietStatusRepository : Repository {
    /** まだ一度も保存していなければ null。 */
    suspend fun read(): Result<QuietStatus?>

    suspend fun save(status: QuietStatus): Result<Unit>
}

/** 端末のデータベースに置く、聞かないモードの状態。 */
internal class RoomQuietStatusRepository @Inject constructor(private val dao: QuietStatusDao) :
    QuietStatusRepository {
    override suspend fun read(): Result<QuietStatus?> = dataCatching {
        dao.find()?.let { QuietStatus(it.isOn, it.untilAt, it.syncedAt, it.releasedUntilAt) }
    }

    override suspend fun save(status: QuietStatus): Result<Unit> = dataCatching {
        dao.save(
            QuietStatusEntity(
                isOn = status.on,
                untilAt = status.until,
                syncedAt = status.syncedAt,
                releasedUntilAt = status.releasedUntil
            )
        )
    }
}

/** 今の状態は 1 つだけなので、いつも同じ番号の 1 行に書く。 */
@Entity(tableName = "quiet_status")
internal data class QuietStatusEntity(
    @PrimaryKey val id: Long = 1,
    @ColumnInfo(name = "is_on") val isOn: Boolean,
    @ColumnInfo(name = "until_at") val untilAt: Instant?,
    @ColumnInfo(name = "synced_at") val syncedAt: Instant,
    @ColumnInfo(name = "released_until_at") val releasedUntilAt: Instant?
)

@Dao
internal interface QuietStatusDao {
    @Query("SELECT * FROM quiet_status WHERE id = 1")
    suspend fun find(): QuietStatusEntity?

    @Upsert
    suspend fun save(status: QuietStatusEntity)
}
