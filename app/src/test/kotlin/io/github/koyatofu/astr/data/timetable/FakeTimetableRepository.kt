package io.github.koyatofu.astr.data.timetable

import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/** メモリの上の時間割。 */
class FakeTimetableRepository : TimetableRepository {
    val saved = MutableStateFlow(Timetable())
    var failReads = false
    var hangReads = false
    var failWrites = false
    private var nextId = 1L

    override val timetable: Flow<Timetable> = saved.onStart {
        if (failReads) throw IOException("読めない")
        if (hangReads) awaitCancellation()
    }

    override suspend fun saveEntry(entry: TimetableEntry) = write { table ->
        val row = entry.copy(id = entry.id ?: nextId++)
        table.copy(entries = table.entries.filter { it.id != row.id } + row)
    }

    override suspend fun deleteEntry(id: Long) =
        write { table -> table.copy(entries = table.entries.filter { it.id != id }) }

    override suspend fun addException(date: LocalDate, keepFrom: LocalDate) = write { table ->
        table.copy(exceptions = (table.exceptions + date).filter { it >= keepFrom }.toSet())
    }

    override suspend fun removeException(date: LocalDate) =
        write { table -> table.copy(exceptions = table.exceptions - date) }

    private fun write(change: (Timetable) -> Timetable): Result<Unit> {
        if (failWrites) return Result.failure(IOException("書けない"))
        saved.update(change)
        return Result.success(Unit)
    }
}
