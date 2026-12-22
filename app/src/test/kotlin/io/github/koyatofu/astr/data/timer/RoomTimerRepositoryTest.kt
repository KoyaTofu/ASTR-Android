package io.github.koyatofu.astr.data.timer

import io.github.koyatofu.astr.data.db.inMemoryDatabase
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomTimerRepositoryTest {
    private val database = inMemoryDatabase()
    private val timers = RoomTimerRepository(database.timerDao())

    @After
    fun tearDown() = database.close()

    // region 保存と読み直し

    /**
     * 番号：TEST-TIMER-10
     * 確かめること：保存したタイマーが、読み直しても同じであること。
     * 成功の条件：鳴る時刻の早い順に戻り、消したものだけがなくなる。
     */
    @Test
    fun timers_roundTrip() = runTest {
        val late = timers.add(null, at("10:00")).getOrThrow()
        val early = timers.add("パスタ", at("09:03")).getOrThrow()
        assertEquals(
            listOf(SavedTimer(early, "パスタ", at("09:03")), SavedTimer(late, null, at("10:00"))),
            timers.read().getOrThrow()
        )
        timers.remove(listOf(early)).getOrThrow()
        assertEquals(listOf(late), timers.read().getOrThrow().map { it.id })
    }

    // endregion
}
