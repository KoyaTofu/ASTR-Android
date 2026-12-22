package io.github.koyatofu.astr.core.time

import io.github.koyatofu.astr.data.timetable.EntryKind
import io.github.koyatofu.astr.data.timetable.Timetable
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.ZONE
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.quietEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimetableCalculatorTest {
    private val calculator = TimetableCalculator { ZONE }
    private val today = setOf(DAY.dayOfWeek)

    // region 時間割の計算

    /**
     * 番号：TEST-QUIET-09
     * 確かめること：始まりを含み、終わりを含まないこと。曜日が違えば数えないこと。
     * 成功の条件：始まりの時刻は中、終わりの時刻と次の日は外になる。
     */
    @Test
    fun quietEndAt_boundariesAndDays() {
        val table = Timetable(listOf(quietEntry("09:00", "17:00", today)))
        assertNull(calculator.quietEndAt(table, at("08:59")))
        assertEquals(at("17:00"), calculator.quietEndAt(table, at("09:00")))
        assertEquals(at("17:00"), calculator.quietEndAt(table, at("16:59")))
        assertNull(calculator.quietEndAt(table, at("17:00")))
        assertNull(calculator.quietEndAt(table, at("10:00", DAY.plusDays(1))))
    }

    /**
     * 番号：TEST-QUIET-09
     * 確かめること：日をまたぐ予定が、次の日の朝まで続くこと。例外日は、始まる日で数えること。
     * 成功の条件：次の日の朝は中になり、始まる日を休みにすると、次の日の朝も外になる。
     */
    @Test
    fun quietEndAt_overMidnightAndExceptions() {
        val table = Timetable(listOf(quietEntry("22:00", "07:00", today)))
        val morning = at("06:00", DAY.plusDays(1))
        assertEquals(at("07:00", DAY.plusDays(1)), calculator.quietEndAt(table, morning))
        assertTrue(calculator.startedOnAndRunning(table, DAY, morning))
        assertFalse(calculator.startedOnAndRunning(table, DAY, at("07:00", DAY.plusDays(1))))

        assertNull(calculator.quietEndAt(table.copy(exceptions = setOf(DAY)), morning))
        val nextDayOff = table.copy(exceptions = setOf(DAY.plusDays(1)))
        assertEquals(at("07:00", DAY.plusDays(1)), calculator.quietEndAt(nextDayOff, morning))
    }

    /**
     * 番号：TEST-QUIET-09
     * 確かめること：重なる予定と、すぐ続く予定をつなぐこと。寝る予定は数えないこと。
     * 成功の条件：つないだ最後の終わりが返り、寝る予定だけの時間は外になる。
     */
    @Test
    fun quietEndAt_mergesBlocks() {
        val table = Timetable(
            listOf(
                quietEntry("09:00", "12:00"),
                quietEntry("11:00", "13:00"),
                quietEntry("13:00", "15:00"),
                quietEntry("15:30", "16:00"),
                quietEntry("20:00", "21:00", kind = EntryKind.SLEEP)
            )
        )
        assertEquals(at("15:00"), calculator.quietEndAt(table, at("09:30")))
        assertNull(calculator.quietEndAt(table, at("20:30")))
    }

    /**
     * 番号：TEST-QUIET-09
     * 確かめること：次に始まる時刻と、その間に始まったかを、境目まで正しく出すこと。
     * 成功の条件：今ちょうどに始まるものは「次」に入れず、「今まで」には入れる。例外日は飛ばす。
     */
    @Test
    fun nextStartAndStartedBetween() {
        val table = Timetable(listOf(quietEntry("09:00", "10:00", today)))
        val nextWeek = at("09:00", DAY.plusDays(7))
        assertEquals(at("09:00"), calculator.nextQuietStart(table, at("08:00")))
        assertEquals(nextWeek, calculator.nextQuietStart(table, at("09:00")))
        val twoWeeks = table.copy(exceptions = setOf(DAY, DAY.plusDays(7)))
        assertEquals(
            at("09:00", DAY.plusDays(14)),
            calculator.nextQuietStart(twoWeeks, at("08:00"))
        )
        assertNull(calculator.nextQuietStart(Timetable(), at("08:00")))

        assertTrue(calculator.quietStartedBetween(table, at("08:00"), at("09:00")))
        assertFalse(calculator.quietStartedBetween(table, at("09:00"), at("12:00")))
        assertFalse(calculator.quietStartedBetween(table, at("08:00"), at("08:59")))
    }

    // endregion
}
