package io.github.koyatofu.astr.data.timetable

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** 時間割の予定の 1 行。 */
@Entity(tableName = "timetable_entries")
internal data class TimetableEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: EntryKind,
    /** 月曜を 1、火曜を 2 とし、日曜の 64 まで足し合わせた数。 */
    val days: Int,
    @ColumnInfo(name = "start_minute") val startMinute: Int,
    @ColumnInfo(name = "end_minute") val endMinute: Int
)

/** 例外日の 1 行。 */
@Entity(tableName = "timetable_exceptions")
internal data class TimetableExceptionEntity(
    @PrimaryKey
    @ColumnInfo(name = "exception_date")
    val date: LocalDate
)

@Dao
internal abstract class TimetableDao {
    @Query("SELECT * FROM timetable_entries ORDER BY start_minute, id")
    abstract fun observeEntries(): Flow<List<TimetableEntryEntity>>

    @Query("SELECT * FROM timetable_exceptions ORDER BY exception_date")
    abstract fun observeExceptions(): Flow<List<TimetableExceptionEntity>>

    @Insert
    abstract suspend fun insertEntry(entry: TimetableEntryEntity)

    @Update
    abstract suspend fun updateEntry(entry: TimetableEntryEntity): Int

    @Query("DELETE FROM timetable_entries WHERE id = :id")
    abstract suspend fun deleteEntry(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertException(exception: TimetableExceptionEntity)

    @Query("DELETE FROM timetable_exceptions WHERE exception_date < :date")
    abstract suspend fun deleteExceptionsBefore(date: LocalDate)

    @Transaction
    open suspend fun replaceExceptions(exception: TimetableExceptionEntity, keepFrom: LocalDate) {
        insertException(exception)
        deleteExceptionsBefore(keepFrom)
    }

    @Query("DELETE FROM timetable_exceptions WHERE exception_date = :date")
    abstract suspend fun deleteException(date: LocalDate)
}
