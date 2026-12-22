package io.github.koyatofu.astr.feature.alarm

import io.github.koyatofu.astr.arch.feature.ConflictPolicy
import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.time.TimetableCalculator
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import io.github.koyatofu.astr.data.timetable.TimetableRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first

/** アラームと時間割の機能（F-018〜F-021）。時間割は、画面も見張りも置き場の流れを直接見る。 */
@Singleton
class AlarmFeature @Inject constructor(
    private val timetables: TimetableRepository,
    private val calculator: TimetableCalculator,
    private val clock: Clock
) : Feature<Unit>(Unit, clock, NoConflict) {
    /** 予定を保存する（F-018）。番号がなければ足し、あれば置き換える。 */
    suspend fun saveEntry(call: Call, entry: TimetableEntry): Receipt<Unit> = handle(call) {
        if (entry.days.isEmpty()) return@handle Receipt.Rejected("曜日がない")
        if (entry.start == entry.end) return@handle Receipt.Rejected("始まりと終わりが同じ")
        val entries = timetables.timetable.first().entries
        if (entries.any { it.id != entry.id && it.copy(id = entry.id) == entry }) {
            return@handle Receipt.Rejected("同じ予定がある")
        }
        if (entry.id != null && entries.none { it.id == entry.id }) {
            return@handle Receipt.Rejected(NOT_FOUND)
        }
        timetables.saveEntry(entry).toReceipt()
    }

    /** 予定を消す（F-019）。 */
    suspend fun deleteEntry(call: Call, id: Long): Receipt<Unit> = handle(call) {
        if (timetables.timetable.first().entries.none { it.id == id }) {
            return@handle Receipt.Rejected(NOT_FOUND)
        }
        timetables.deleteEntry(id).toReceipt()
    }

    /** 例外日を足す（F-020）。昨日始まった予定が続いている間は、昨日も選べる。 */
    suspend fun addException(call: Call, date: LocalDate): Receipt<Unit> = handle(call) {
        val now = clock.now()
        val yesterday = calculator.dateOf(now).minusDays(1)
        val timetable = timetables.timetable.first()
        val passed = date < yesterday ||
            (date == yesterday && !calculator.startedOnAndRunning(timetable, date, now))
        when {
            date in timetable.exceptions -> Receipt.Rejected("もう例外日")
            passed -> Receipt.Rejected("過ぎた日")
            else -> timetables.addException(date, keepFrom = yesterday).toReceipt()
        }
    }

    /** 例外日を消す（F-021）。 */
    suspend fun removeException(call: Call, date: LocalDate): Receipt<Unit> = handle(call) {
        if (date !in timetables.timetable.first().exceptions) {
            return@handle Receipt.Rejected("例外日ではない")
        }
        timetables.removeException(date).toReceipt()
    }

    private fun Result<Unit>.toReceipt(): Receipt<Unit> =
        fold({ Receipt.Done(Unit) }, { Receipt.Failed(it) })

    private companion object {
        const val NOT_FOUND = "予定が見つからない"

        /** 止める操作が抜けると困るので、10 秒まで待つ。続けて押しても、そのまま行う。 */
        object NoConflict : ConflictPolicy(waitTimeout = 10.seconds) {
            override fun check(call: Call, recent: List<Call>): Receipt<Nothing>? = null
        }
    }
}
