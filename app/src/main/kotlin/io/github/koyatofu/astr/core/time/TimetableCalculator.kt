package io.github.koyatofu.astr.core.time

import io.github.koyatofu.astr.data.timetable.EntryKind
import io.github.koyatofu.astr.data.timetable.Timetable
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Provider
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

/**
 * 時間割と例外日から、聞かない時間を計算する部品（C3-2）。状態は持たない。
 *
 * 聞かない時間は、始まりの時刻を含み、終わりの時刻を含まない。「寝る」の予定は見ない。
 */
class TimetableCalculator @Inject constructor(private val zone: Provider<ZoneId>) {
    /** 今が聞かない時間の中なら、その終わり。重なるか続くものは、つないだ最後の終わりを返す。 */
    fun quietEndAt(timetable: Timetable, at: Instant): Instant? {
        val blocks = quietBlocks(timetable, dateOf(at).minusDays(1), LOOK_DAYS)
        var end = blocks.filter { at in it }.maxOfOrNull { it.end } ?: return null
        for (block in blocks) {
            if (block.start <= end && block.end > end) end = block.end
        }
        return end
    }

    /** [after] より後に、次に聞かない時間が始まる時刻。 */
    fun nextQuietStart(timetable: Timetable, after: Instant): Instant? =
        quietBlocks(timetable, dateOf(after), LOOK_DAYS + WEEK * timetable.exceptions.size)
            .firstOrNull { it.start > after }?.start

    /** [from] より後、[to] までに始まった聞かない時間があるか。 */
    fun quietStartedBetween(timetable: Timetable, from: Instant, to: Instant): Boolean {
        val next = nextQuietStart(timetable, from) ?: return false
        return next <= to
    }

    /** [date] に始まった予定（種類は問わない）が、[at] にまだ続いているか。 */
    fun startedOnAndRunning(timetable: Timetable, date: LocalDate, at: Instant): Boolean =
        timetable.entries.any { date.dayOfWeek in it.days && at in blockOf(it, date) }

    fun dateOf(at: Instant): LocalDate = at.toJavaInstant().atZone(zone.get()).toLocalDate()

    private class Block(val start: Instant, val end: Instant) {
        operator fun contains(at: Instant) = at >= start && at < end
    }

    // 始まりの早い順
    private fun quietBlocks(timetable: Timetable, from: LocalDate, days: Int): List<Block> {
        val quiet = timetable.entries.filter { it.kind == EntryKind.QUIET }
        if (quiet.isEmpty()) return emptyList()
        return (0L..days).map(from::plusDays)
            .filter { it !in timetable.exceptions }
            .flatMap { date ->
                quiet.filter { date.dayOfWeek in it.days }.map { blockOf(it, date) }
            }
            .sortedBy { it.start }
    }

    private fun blockOf(entry: TimetableEntry, date: LocalDate): Block {
        val lastDate = if (entry.end <= entry.start) date.plusDays(1) else date
        return Block(
            date.atTime(entry.start).atZone(zone.get()).toInstant().toKotlinInstant(),
            lastDate.atTime(entry.end).atZone(zone.get()).toInstant().toKotlinInstant()
        )
    }

    private companion object {
        /** 前後に見る日数。曜日は 1 週間でひと回りする。 */
        const val LOOK_DAYS = 8

        /** 例外日が 1 つあるごとに、次の予定が 1 週間先になることがある。 */
        const val WEEK = 7
    }
}
