package io.github.koyatofu.astr.data.timetable

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** 時間割。予定と、予定を休みにする日。 */
data class Timetable(
    val entries: List<TimetableEntry> = emptyList(),
    val exceptions: Set<LocalDate> = emptySet()
)

/**
 * 時間割の予定。[end] が [start] より早ければ、次の日の時刻。曜日は、始まる日で数える。
 *
 * [id] が null なら、まだ保存していない予定。
 */
data class TimetableEntry(
    val id: Long? = null,
    val kind: EntryKind,
    val days: Set<DayOfWeek>,
    val start: LocalTime,
    val end: LocalTime
)

/** 予定の種類。値の名前を文字で DB に保存する。名前を変えるときは移行が要る。 */
enum class EntryKind {
    /** 聞かない時間。 */
    QUIET,

    /** 寝る時間。 */
    SLEEP
}
