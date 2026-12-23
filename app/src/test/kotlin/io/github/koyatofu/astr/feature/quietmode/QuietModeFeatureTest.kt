package io.github.koyatofu.astr.feature.quietmode

import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.data.quiet.QuietStatus
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QuietModeFeatureTest {
    private val f = QuietFixture()
    private val state get() = f.feature.state
    private val normal = QuietState(AstrMode.NORMAL)

    private fun call(caller: Caller = Caller.User) = Call(caller, "test", null, f.clock.now(), null)

    private suspend fun start(until: String? = null, caller: Caller = Caller.User) =
        f.feature.start(call(caller), until?.let(::at))

    private suspend fun release(confirmed: Boolean = false) = f.feature.release(call(), confirmed)

    private suspend fun sync(edited: Boolean = false) = f.feature.sync(call(Caller.Event), edited)

    private fun assertDone(receipt: Receipt<*>) = assertTrue("$receipt", receipt is Receipt.Done)

    private fun assertRejected(reason: String, receipt: Receipt<*>) =
        assertEquals(Receipt.Rejected(reason), receipt)

    private fun assertFailed(receipt: Receipt<*>) =
        assertTrue("$receipt", receipt is Receipt.Failed)

    /** 通常で動き出したところから始める。 */
    private fun quietTest(body: suspend TestScope.() -> Unit) = runTest {
        assertDone(sync())
        assertEquals(normal, state)
        body()
    }

    // region 始める

    /**
     * 番号：TEST-QUIET-01
     * 確かめること：始めると、モードが聞かないになり、保存され、通知が出ること。
     * 成功の条件：利用者でも AI でも、終わる時刻があってもなくても同じになり、その時刻に起こすよう頼む。
     */
    @Test
    fun start_closesSavesAndNotifies() = quietTest {
        assertDone(start())
        assertEquals(QuietState(AstrMode.QUIET), state)
        assertEquals(AstrMode.QUIET, f.mode.current())
        assertEquals(QuietStatus(true, null, f.clock.now()), f.saved.saved)
        assertEquals(FakeQuietNotifier.Shown(null, releasable = true), f.notifier.shown)

        assertDone(release())
        assertDone(start("10:00", Caller.Ai))
        assertEquals(QuietState(AstrMode.QUIET, until = at("10:00")), state)
        assertEquals(at("10:00"), f.waker.quietAt)
        assertEquals(FakeQuietNotifier.Shown(at("10:00"), releasable = true), f.notifier.shown)
    }

    /**
     * 番号：TEST-QUIET-01
     * 確かめること：過ぎた時刻では始めないこと。
     * 成功の条件：今と同じ時刻も断り、通常のまま変わらない。
     */
    @Test
    fun start_pastTime_isRejected() = quietTest {
        assertRejected("終わる時刻が過ぎている", start("09:00"))
        assertRejected("終わる時刻が過ぎている", start("08:00"))
        assertEquals(normal, state)
        assertEquals(AstrMode.NORMAL, f.mode.current())
    }

    /**
     * 番号：TEST-QUIET-02
     * 確かめること：もう聞かないモード中なら、終わる時刻は後から言ったほうになること。
     * 成功の条件：延ばすのも早めるのもでき、解除するまでの後に時刻を渡すと、その時刻に終わる。
     */
    @Test
    fun start_again_usesLastEnd() = quietTest {
        start("10:00")
        assertDone(start("11:00"))
        assertEquals(at("11:00"), state.until)
        assertDone(start("10:30"))
        assertEquals(at("10:30"), state.until)
        assertDone(start())
        assertNull(state.until)
        assertDone(start("12:00"))
        assertEquals(QuietState(AstrMode.QUIET, at("12:00")), state)
    }

    /**
     * 番号：TEST-QUIET-02
     * 確かめること：時間割の聞かない時間に関わるときは、自動で終わらないこと。
     * 成功の条件：聞かない時間の中と、見逃した聞かない時間の後では、時刻を渡しても解除するまでになる。
     */
    @Test
    fun start_withTimetable_lastsUntilReleased() = quietTest {
        f.addQuietTime("09:30", "10:00")
        f.clock.now = at("09:40")
        assertDone(start("09:50"))
        assertEquals(QuietState(AstrMode.QUIET, null, quietEnd = at("10:00")), state)

        f.clock.now = at("10:00")
        assertDone(release())
        f.restart()
        f.clock.now = at("10:30", DAY.plusDays(1))
        assertDone(f.feature.start(call(), at("11:00", DAY.plusDays(1))))
        assertEquals(QuietState(AstrMode.QUIET), state)
    }

    // endregion

    // region 解除する

    /**
     * 番号：TEST-QUIET-03
     * 確かめること：解除すると通常に戻り、断る場面では何も変わらないこと。
     * 成功の条件：通常のときは断る。時間割の聞かない時間の中では確認を求め、通知に解除を出さない。
     */
    @Test
    fun release_returnsToNormalOrAsks() = quietTest {
        assertRejected("聞かないモードでない", release())
        start()
        assertDone(release())
        assertEquals(normal, state)
        assertEquals(AstrMode.NORMAL, f.mode.current())
        assertEquals(false, f.saved.saved?.on)
        assertNull(f.notifier.shown)

        f.addQuietTime("09:30", "10:00")
        f.clock.now = at("09:30")
        sync()
        assertEquals(Receipt.NeedsConfirmation("時間割の聞かない時間の中"), release())
        assertEquals(AstrMode.QUIET, state.mode)
        assertEquals(FakeQuietNotifier.Shown(at("10:00"), releasable = false), f.notifier.shown)
    }

    /**
     * 番号：TEST-QUIET-20
     * 確かめること：時間割の聞かない時間の途中で解除でき、次の聞かない時間からまた始まること。
     * 成功の条件：合わせ直しても、動き直しても、時間割を直しても、その終わりまでは通常のまま。次の始まりで聞かないになる。
     */
    @Test
    fun release_inQuietTime_lastsUntilItsEnd() = quietTest {
        f.addQuietTime("09:30", "12:00")
        f.addQuietTime("11:00", "13:00")
        f.addQuietTime("15:00", "16:00")
        f.clock.now = at("09:30")
        sync()
        assertDone(release(confirmed = true))
        assertEquals(normal, state)
        assertEquals(at("15:00"), f.waker.quietAt)
        assertNull(f.notifier.shown)

        f.clock.now = at("11:30")
        assertDone(sync())
        assertEquals(normal, state)
        f.restart()
        assertDone(sync())
        assertEquals(normal, state)
        assertEquals(AstrMode.NORMAL, f.mode.current())
        f.addQuietTime("13:00", "13:30")
        assertDone(sync(edited = true))
        assertEquals(normal, state)
        assertEquals(at("13:00"), f.waker.quietAt)

        f.clock.now = at("13:00")
        assertEquals(AstrMode.QUIET, f.mode.current())
        assertDone(sync())
        assertEquals(at("13:30"), state.quietEnd)
    }

    /**
     * 番号：TEST-QUIET-20
     * 確かめること：途中で解除した聞かない時間が終わった後や、時計を戻した後の動き。
     * 成功の条件：電源が切れている間に終わっても通常のまま。1 日戻すと、解除の印は効かず聞かないになる。自分で始め直したら印は消える。
     */
    @Test
    fun release_inQuietTime_edges() = quietTest {
        f.addQuietTime("09:30", "12:00")
        f.clock.now = at("10:00")
        assertDone(sync())
        assertDone(release(confirmed = true))
        f.restart()
        f.clock.now = at("14:00")
        assertDone(sync())
        assertEquals(normal, state)

        f.clock.now = at("10:00", DAY.plusDays(1))
        assertDone(sync())
        assertDone(release(confirmed = true))
        f.clock.now = at("10:00")
        assertDone(sync())
        assertEquals(AstrMode.QUIET, state.mode)

        assertDone(release(confirmed = true))
        assertDone(start())
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET, null, at("12:00")), state)
    }

    /**
     * 番号：TEST-QUIET-04
     * 確かめること：一度だけ保存に失敗しても、自分でやり直すこと。
     * 成功の条件：始めるのも解除するのも「実行した」になる。
     */
    @Test
    fun writeFailureOnce_isRetried() = quietTest {
        f.saved.failNextWrites = 2
        assertDone(start())
        f.saved.failNextWrites = 2
        assertDone(release())
        assertEquals(normal, state)
        assertEquals(false, f.saved.saved?.on)
    }

    /**
     * 番号：TEST-QUIET-04
     * 確かめること：保存できないとき、閉じるほうは閉じ、開けるほうは開けないこと。
     * 成功の条件：どちらも「失敗した」になり、モードは聞かないになる。
     */
    @Test
    fun writeFailure_staysQuiet() = quietTest {
        f.saved.failWrites = true
        assertFailed(start("10:00"))
        assertEquals(QuietState(AstrMode.QUIET, at("10:00")), state)
        assertEquals(AstrMode.QUIET, f.mode.current())

        assertFailed(release())
        assertEquals(QuietState(AstrMode.QUIET, at("10:00")), state)
        assertEquals(AstrMode.QUIET, f.mode.current())

        f.saved.failWrites = false
        assertDone(release())
        assertEquals(normal, state)
    }

    /**
     * 番号：TEST-QUIET-04
     * 確かめること：時間割が読めないとき、始めるほうは解除するまで閉じ、解除するほうは断ること。
     * 成功の条件：読めないときも、返らないときも、5 秒以内に受付票が返る。
     */
    @Test
    fun timetableUnreadable_leansToQuiet() = quietTest {
        f.timetables.hangReads = true
        assertDone(start("10:00"))
        assertEquals(QuietState(AstrMode.QUIET), state)
        assertFailed(release())
        f.timetables.hangReads = false
        f.timetables.failReads = true
        assertFailed(release())
        assertEquals(AstrMode.QUIET, f.mode.current())
    }

    // endregion

    // region 今の時刻に合わせる

    /**
     * 番号：TEST-QUIET-06
     * 確かめること：聞かない時間に入ると聞かないになり、決めた時刻を過ぎると通常に戻ること。
     * 成功の条件：始まる時刻に起こすよう頼んでいて、時刻ちょうどで切り替わる。
     */
    @Test
    fun sync_followsClock() = quietTest {
        f.addQuietTime("12:00", "13:00")
        start("10:00")
        f.clock.now = at("09:59")
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET, at("10:00")), state)
        f.clock.now = at("10:00")
        assertDone(sync())
        assertEquals(normal, state)
        assertEquals(at("12:00"), f.waker.quietAt)

        f.clock.now = at("12:00")
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET, null, at("13:00")), state)
        assertEquals(at("13:00"), f.waker.quietAt)
    }

    /**
     * 番号：TEST-QUIET-07
     * 確かめること：聞かない時間が終わっても、自動では解けないこと。
     * 成功の条件：動いている間に終わっても、電源が切れている間に終わっても、時刻を決めた聞かないモードと重なっても、続く。
     */
    @Test
    fun quietTimeEnded_staysQuiet() = quietTest {
        f.addQuietTime("12:00", "13:00")
        f.clock.now = at("11:50")
        start("12:30")
        f.clock.now = at("12:00")
        sync()
        assertNull(state.until)
        f.clock.now = at("13:00")
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET), state)
        assertEquals(FakeQuietNotifier.Shown(null, releasable = true), f.notifier.shown)
        assertDone(release())

        // 次の日、聞かない時間が終わった後に電源を入れた
        f.restart()
        f.clock.now = at("14:00", DAY.plusDays(1))
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET), state)
    }

    /**
     * 番号：TEST-QUIET-07
     * 確かめること：時間割を直した直後は、もう過ぎた時間の分を取り戻さないこと。
     * 成功の条件：過ぎた時間の予定を足しても通常のままで、今を含む予定なら聞かないになる。
     */
    @Test
    fun timetableEdited_ignoresPastTime() = quietTest {
        f.clock.now = at("15:00")
        f.addQuietTime("12:00", "13:00")
        assertDone(sync(edited = true))
        assertEquals(normal, state)
        f.addQuietTime("14:00", "16:00")
        assertDone(sync(edited = true))
        assertEquals(at("16:00"), state.quietEnd)
    }

    /**
     * 番号：TEST-QUIET-08
     * 確かめること：保存した状態か時間割が読めないと、モードが「分からない」になること。
     * 成功の条件：「失敗した」になり、読めるようになって合わせ直すと、保存した状態に戻る。
     */
    @Test
    fun unreadable_becomesUnknown() = quietTest {
        start()
        f.restart()
        f.saved.hangReads = true
        assertFailed(sync())
        assertEquals(QuietState(AstrMode.UNKNOWN), state)
        f.saved.hangReads = false
        f.saved.failReads = true
        assertFailed(sync())
        f.saved.failReads = false
        f.timetables.failReads = true
        assertFailed(sync())
        assertEquals(AstrMode.UNKNOWN, f.mode.current())

        f.timetables.failReads = false
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET), state)
    }

    // endregion

    // region 動き直した後

    /**
     * 番号：TEST-QUIET-17
     * 確かめること：アプリが動き直しても、保存した聞かないモードが続くこと。
     * 成功の条件：解除するまでのものと、時刻の前のものは続き、時刻を過ぎたものは通常に戻る。
     */
    @Test
    fun restart_continuesSavedMode() = quietTest {
        start("10:00")
        f.restart()
        assertEquals(AstrMode.UNKNOWN, f.mode.current())
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET, at("10:00")), state)

        f.restart()
        f.clock.now = at("10:00")
        assertDone(sync())
        assertEquals(normal, state)

        start()
        f.restart()
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET), state)
    }

    /**
     * 番号：TEST-QUIET-17
     * 確かめること：保存に失敗した後は、次に合わせるときに、今のモードを保存し直すこと。
     * 成功の条件：前に保存した「通常」に戻らず、聞かないまま保存される。
     */
    @Test
    fun syncAfterWriteFailure_savesCurrentMode() = quietTest {
        f.saved.failWrites = true
        start("10:00")
        f.saved.failWrites = false
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET, at("10:00")), state)
        assertEquals(true, f.saved.saved?.on)
    }

    /**
     * 番号：TEST-QUIET-17
     * 確かめること：モードが分からないときに始めても、後から言った時刻になること。
     * 成功の条件：渡した時刻になり、保存した状態が読めなければ解除するまでになる。
     */
    @Test
    fun startBeforeSync_usesLastEnd() = quietTest {
        start("11:00")
        f.restart()
        assertDone(start("10:00"))
        assertEquals(QuietState(AstrMode.QUIET, at("10:00")), state)

        f.restart()
        f.saved.failReads = true
        assertDone(start("12:00"))
        assertEquals(QuietState(AstrMode.QUIET), state)
    }

    /**
     * 番号：TEST-QUIET-17
     * 確かめること：保存に失敗した後で読み取りにも失敗しても、聞かないモードを忘れないこと。
     * 成功の条件：読めるようになって合わせ直すと、古い「通常」ではなく、聞かないモードに戻る。
     */
    @Test
    fun readFailureAfterWriteFailure_remembersQuiet() = quietTest {
        f.saved.failWrites = true
        start("10:00")
        f.timetables.failReads = true
        assertFailed(sync())
        assertEquals(AstrMode.UNKNOWN, f.mode.current())
        f.saved.failWrites = false
        f.timetables.failReads = false
        assertDone(sync())
        assertEquals(QuietState(AstrMode.QUIET, at("10:00")), state)
        assertEquals(true, f.saved.saved?.on)
    }

    // endregion

    // region 途中で変わったとき

    /**
     * 番号：TEST-QUIET-01
     * 確かめること：始めている途中で画面が閉じられても、最後まで行うこと。
     * 成功の条件：呼び出しが取り消されても、状態が聞かないになり、保存される。
     */
    @Test
    fun start_cancelledMidway_isFinished() = quietTest {
        f.timetables.hangReads = true
        val job = launch { start() }
        runCurrent()
        job.cancel()
        advanceUntilIdle()
        assertEquals(QuietState(AstrMode.QUIET), state)
        assertEquals(true, f.saved.saved?.on)
    }

    /**
     * 番号：TEST-QUIET-06
     * 確かめること：タイムゾーンや例外日が変わったら、新しいほうで合わせること。
     * 成功の条件：現地の時刻で聞かない時間に入り、休みにすると解除できる。
     */
    @Test
    fun zoneAndExceptionChange_areFollowed() = quietTest {
        // 日本の 9 時は、ロンドンの 0 時
        f.addQuietTime("00:00", "01:00")
        assertDone(sync(edited = true))
        assertEquals(normal, state)
        f.zone = ZoneId.of("Europe/London")
        assertDone(sync())
        assertEquals(at("10:00"), state.quietEnd)

        f.timetables.addException(DAY, DAY).getOrThrow()
        assertDone(release())
        assertEquals(normal, state)
    }

    /**
     * 番号：TEST-QUIET-03
     * 確かめること：モードが分からないときも、時間割の外なら解除できること。
     * 成功の条件：合わせ直す前に解除すると、通常になる。
     */
    @Test
    fun release_whenUnknown_returnsToNormal() = runTest {
        assertDone(release())
        assertEquals(normal, state)
    }

    // endregion
}
