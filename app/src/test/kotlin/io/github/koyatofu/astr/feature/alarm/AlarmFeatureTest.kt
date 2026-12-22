package io.github.koyatofu.astr.feature.alarm

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.time.TimetableCalculator
import io.github.koyatofu.astr.data.timetable.EntryKind
import io.github.koyatofu.astr.data.timetable.FakeTimetableRepository
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.ZONE
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.quietEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmFeatureTest {
    private val clock = FakeClock(at("06:00"))
    private val timetables = FakeTimetableRepository()
    private val feature = AlarmFeature(timetables, TimetableCalculator { ZONE }, clock)
    private val table get() = timetables.saved.value
    private val call get() = Call(Caller.User, "test", null, clock.now(), null)
    private val done = Receipt.Done(Unit)

    // region 予定

    /**
     * 番号：TEST-QUIET-10
     * 確かめること：予定を足し、置き換え、消せること。
     * 成功の条件：時間割に、最後に保存した内容だけが残る。
     */
    @Test
    fun entry_addReplaceDelete() = runTest {
        assertEquals(done, feature.saveEntry(call, quietEntry("09:00", "17:00")))
        val added = table.entries.single()
        assertEquals(done, feature.saveEntry(call, added.copy(kind = EntryKind.SLEEP)))
        assertEquals(EntryKind.SLEEP, table.entries.single().kind)
        assertEquals(done, feature.deleteEntry(call, checkNotNull(added.id)))
        assertTrue(table.entries.isEmpty())
    }

    /**
     * 番号：TEST-QUIET-10
     * 確かめること：おかしな予定、同じ予定、もうない予定を断り、保存できなければ失敗を返すこと。
     * 成功の条件：理由つきで断り、時間割は変わらない。
     */
    @Test
    fun entry_rejected() = runTest {
        val entry = quietEntry("09:00", "17:00")
        feature.saveEntry(call, entry)
        val before = table
        assertEquals(
            Receipt.Rejected("曜日がない"),
            feature.saveEntry(call, entry.copy(days = emptySet()))
        )
        assertEquals(
            Receipt.Rejected("始まりと終わりが同じ"),
            feature.saveEntry(call, quietEntry("09:00", "09:00"))
        )
        assertEquals(Receipt.Rejected("同じ予定がある"), feature.saveEntry(call, entry))
        assertEquals(
            Receipt.Rejected("予定が見つからない"),
            feature.saveEntry(call, quietEntry("10:00", "11:00").copy(id = 99))
        )
        assertEquals(Receipt.Rejected("予定が見つからない"), feature.deleteEntry(call, 99))
        timetables.failWrites = true
        val failed = feature.saveEntry(call, quietEntry("10:00", "11:00"))
        assertTrue(failed is Receipt.Failed)
        assertEquals(before, table)
    }

    // endregion

    // region 例外日

    /**
     * 番号：TEST-QUIET-11
     * 確かめること：例外日を足し、消せること。古い例外日は片付くこと。
     * 成功の条件：おとといの分は消え、昨日の分は残る。同じ日、過ぎた日、例外日でない日は断る。
     */
    @Test
    fun exception_addRemoveAndClean() = runTest {
        timetables.saved.value =
            table.copy(exceptions = setOf(DAY.minusDays(2), DAY.minusDays(1)))
        assertEquals(done, feature.addException(call, DAY))
        assertEquals(setOf(DAY.minusDays(1), DAY), table.exceptions)
        assertEquals(Receipt.Rejected("もう例外日"), feature.addException(call, DAY))
        assertEquals(
            Receipt.Rejected("過ぎた日"),
            feature.addException(call, DAY.minusDays(2))
        )
        assertEquals(done, feature.removeException(call, DAY))
        assertEquals(Receipt.Rejected("例外日ではない"), feature.removeException(call, DAY))
    }

    /**
     * 番号：TEST-QUIET-11
     * 確かめること：日をまたいで続いている予定は、昨日を休みにして終わらせられること。
     * 成功の条件：続いている間は昨日を選べて、終わった後は断る。
     */
    @Test
    fun exception_yesterdayWhileRunning() = runTest {
        feature.saveEntry(call, quietEntry("22:00", "07:00"))
        val yesterday = DAY.minusDays(1)
        clock.now = at("07:00")
        assertEquals(Receipt.Rejected("過ぎた日"), feature.addException(call, yesterday))
        clock.now = at("06:00")
        assertEquals(done, feature.addException(call, yesterday))
    }

    // endregion
}
