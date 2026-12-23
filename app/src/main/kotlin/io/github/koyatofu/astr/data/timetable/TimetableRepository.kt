package io.github.koyatofu.astr.data.timetable

import io.github.koyatofu.astr.arch.data.Repository
import io.github.koyatofu.astr.data.dataCatching
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/** 時間割の予定と例外日。 */
interface TimetableRepository : Repository {
    /** 予定は始まりの早い順。 */
    val timetable: Flow<Timetable>

    /** 今の時間割を 1 回だけ読む。失敗したら、自分でやり直す。 */
    suspend fun read(): Result<Timetable> = dataCatching { timetable.first() }

    /** [entry] の番号がなければ足し、あれば置き換える。番号がもうなければ失敗する。 */
    suspend fun saveEntry(entry: TimetableEntry): Result<Unit>

    suspend fun deleteEntry(id: Long): Result<Unit>

    /** 例外日を足し、[keepFrom] より前の例外日を消す。両方できるか、両方しないかのどちらか。 */
    suspend fun addException(date: LocalDate, keepFrom: LocalDate): Result<Unit>

    suspend fun removeException(date: LocalDate): Result<Unit>
}

/** 端末のデータベースに置く時間割。 */
internal class RoomTimetableRepository @Inject constructor(private val dao: TimetableDao) :
    TimetableRepository {
    override val timetable: Flow<Timetable> =
        combine(dao.observeEntries(), dao.observeExceptions()) { entries, exceptions ->
            Timetable(entries.map { it.toModel() }, exceptions.map { it.date }.toSet())
        }

    override suspend fun saveEntry(entry: TimetableEntry): Result<Unit> = dataCatching {
        val row = entry.toEntity()
        if (entry.id == null) {
            dao.insertEntry(row)
        } else {
            check(dao.updateEntry(row) == 1) { "予定が見つからない" }
        }
    }

    override suspend fun deleteEntry(id: Long): Result<Unit> = dataCatching { dao.deleteEntry(id) }

    override suspend fun addException(date: LocalDate, keepFrom: LocalDate): Result<Unit> =
        dataCatching { dao.replaceExceptions(TimetableExceptionEntity(date), keepFrom) }

    override suspend fun removeException(date: LocalDate): Result<Unit> =
        dataCatching { dao.deleteException(date) }

    private fun TimetableEntryEntity.toModel() = TimetableEntry(
        id = id,
        kind = kind,
        days = DayOfWeek.entries.filter { days and it.bit() != 0 }.toSet(),
        start = LocalTime.of(startMinute / HOUR, startMinute % HOUR),
        end = LocalTime.of(endMinute / HOUR, endMinute % HOUR)
    )

    private fun TimetableEntry.toEntity() = TimetableEntryEntity(
        id = id ?: 0,
        kind = kind,
        days = days.sumOf { it.bit() },
        startMinute = start.hour * HOUR + start.minute,
        endMinute = end.hour * HOUR + end.minute
    )

    // 月曜を 1、火曜を 2、水曜を 4 と、1 つずつ倍にする
    private fun DayOfWeek.bit() = 1 shl (value - 1)

    private companion object {
        const val HOUR = 60
    }
}
