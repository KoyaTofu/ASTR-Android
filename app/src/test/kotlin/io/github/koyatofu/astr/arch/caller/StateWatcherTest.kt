package io.github.koyatofu.astr.arch.caller

import io.github.koyatofu.astr.arch.CounterFeature
import io.github.koyatofu.astr.arch.CounterRemote
import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.feature.ConflictPolicy
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StateWatcherTest {
    private val clock = FakeClock()
    private val log = CallLog(capacity = 100)

    // 重複の判定で止まらないよう、決まりを外した機能で見張りだけを確かめる
    private val noRules =
        object : ConflictPolicy() {
            override fun check(call: Call, recent: List<Call>): Receipt<Nothing>? = null
        }
    private val featureA = CounterFeature(clock, noRules)
    private val featureB = CounterFeature(clock, noRules)
    private val userA = CounterRemote(featureA, Caller.User, log, clock)
    private val eventA = CounterRemote(featureA, Caller.Event, log, clock)
    private val eventB = CounterRemote(featureB, Caller.Event, log, clock)
    private val reported = mutableListOf<Throwable>()

    private fun TestScope.watcherScope() = CoroutineScope(
        backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job])
    )

    /** A が変わったら B を、B が変わったら A を増やす。わざと呼び合う見張り。 */
    private inner class PingPongWatcher(scope: CoroutineScope) :
        StateWatcher<Remote>(eventA, scope, { reported += it }) {
        override fun start() {
            watch(featureA.changes.drop(1)) { eventB.increment(cause = it.cause) }
            watch(featureB.changes.drop(1)) { eventA.increment(cause = it.cause) }
        }
    }

    @Test
    fun watchersCallingEachOther_stopAtChainLimit() = runTest {
        PingPongWatcher(watcherScope()).start()
        runCurrent()

        userA.increment()
        runCurrent()

        // 深さ 0〜MAX_CHAIN の呼び出しだけが実行され、その次は断られる
        val total = featureA.state.count + featureB.state.count
        assertEquals(Remote.MAX_CHAIN + 1, total)
        val last = log.entries.value.last()
        assertTrue(last.receipt is Receipt.Rejected)
        assertEquals(Remote.MAX_CHAIN + 1, last.call.depth)
    }

    @Test
    fun exceptionInWatcher_isReportedAndWatchingContinues() = runTest {
        val seen = mutableListOf<Int>()
        val watcher =
            object : StateWatcher<Remote>(eventA, watcherScope(), { reported += it }) {
                override fun start() {
                    watch(featureA.changes.drop(1)) { change ->
                        if (change.state.count == 1) error("1 回目は失敗")
                        if (change.state.count == 2) throw CancellationException("部品から漏れた")
                        seen += change.state.count
                    }
                }
            }
        watcher.start()
        runCurrent()

        repeat(3) {
            userA.increment()
            runCurrent()
        }

        assertEquals(2, reported.size)
        assertEquals(listOf(3), seen)
    }

    @Test
    fun doneWithoutStateChange_doesNotWakeWatcher() = runTest {
        var wakeCount = 0
        val watcher =
            object : StateWatcher<Remote>(eventA, watcherScope(), { reported += it }) {
                override fun start() {
                    watch(featureA.changes.drop(1)) { wakeCount++ }
                }
            }
        watcher.start()
        runCurrent()

        userA.setLabel("a")
        runCurrent()
        // 入力は違うが、状態は同じになる「実行した」
        val receipt = eventA.setLabel("a", cause = null)
        runCurrent()

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals(1, wakeCount)
    }
}
