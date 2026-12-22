package io.github.koyatofu.astr.data.timetable

import io.github.koyatofu.astr.data.db.inMemoryDatabase
import io.github.koyatofu.astr.data.quiet.QuietStatus
import io.github.koyatofu.astr.data.quiet.RoomQuietStatusRepository
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.quietEntry
import java.time.DayOfWeek
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomTimetableRepositoryTest {
    private val database = inMemoryDatabase()
    private val timetables = RoomTimetableRepository(database.timetableDao())
    private val statuses = RoomQuietStatusRepository(database.quietStatusDao())

    @After
    fun tearDown() = database.close()

    // region 保存と読み直し

    /**
     * 番号：TEST-QUIET-12
     * 確かめること：予定と例外日が、読み直しても同じであること。
     * 成功の条件：始まりの早い順に、曜日も時刻も同じ値で戻り、置き換えと片付けも効く。
     */
    @Test
    fun timetable_roundTrip() = runTest {
        val late = quietEntry("22:30", "07:05", setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY))
        val early = quietEntry("09:00", "17:45", setOf(DayOfWeek.WEDNESDAY), EntryKind.SLEEP)
        timetables.saveEntry(late).getOrThrow()
        timetables.saveEntry(early).getOrThrow()
        timetables.addException(DAY.minusDays(3), DAY.minusDays(3)).getOrThrow()
        timetables.addException(DAY, DAY.minusDays(1)).getOrThrow()

        val read = timetables.timetable.first()
        assertEquals(listOf(early, late), read.entries.map { it.copy(id = null) })
        assertEquals(setOf(DAY), read.exceptions)

        val changed = read.entries.first().copy(days = setOf(DayOfWeek.FRIDAY))
        timetables.saveEntry(changed).getOrThrow()
        timetables.deleteEntry(checkNotNull(read.entries.last().id)).getOrThrow()
        timetables.removeException(DAY).getOrThrow()
        assertEquals(Timetable(listOf(changed)), timetables.timetable.first())
        assertTrue(timetables.saveEntry(changed.copy(id = 99)).isFailure)
    }

    /**
     * 番号：TEST-QUIET-12
     * 確かめること：聞かないモードの状態が、読み直しても同じであること。
     * 成功の条件：保存する前は空で、後から保存したものだけが残る。
     */
    @Test
    fun quietStatus_roundTrip() = runTest {
        assertNull(statuses.read().getOrThrow())
        statuses.save(QuietStatus(true, at("10:00"), at("09:00"))).getOrThrow()
        val last = QuietStatus(true, null, at("09:30"))
        statuses.save(last).getOrThrow()
        assertEquals(last, statuses.read().getOrThrow())
    }

    // endregion
}
