package io.github.koyatofu.astr.ui.timetable

import io.github.koyatofu.astr.data.timetable.EntryKind
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import java.time.LocalDate
import java.time.LocalTime

/** 時間割の画面の状態。 */
data class TimetableUiState(
    /** null なら、まだ読めていない。 */
    val entries: List<TimetableEntry>? = null,
    val exceptions: List<LocalDate> = emptyList(),
    val readFailed: Boolean = false,
    /** 予定を決める窓。null なら閉じている。 */
    val editing: TimetableEntry? = null,
    val confirmingDelete: Boolean = false,
    /** 断られたか失敗した理由。 */
    val problem: String? = null,
    /** 休みの日を選ぶ窓が最初に見せる日。 */
    val today: LocalDate = LocalDate.ofEpochDay(0)
)

/** 「予定を足す」を押したときに、窓に最初に入れておくもの。曜日は、選んでもらう。 */
internal val NEW_ENTRY = TimetableEntry(
    kind = EntryKind.QUIET,
    days = emptySet(),
    start = LocalTime.of(9, 0),
    end = LocalTime.of(18, 0)
)
