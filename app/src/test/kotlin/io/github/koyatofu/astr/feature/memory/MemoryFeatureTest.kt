package io.github.koyatofu.astr.feature.memory

import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.NewMessage
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.remote.RemoteFixture
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryFeatureTest {
    private val x = RemoteFixture()
    private val feature = x.memory
    private val pending get() = feature.state.pending

    private fun user() = Call(Caller.User, "test", null, x.clock.now())

    private fun ai() = Call(Caller.Ai, "test", null, x.clock.now())

    private suspend fun remember(text: String, category: MemoryCategory = MemoryCategory.BASIC) =
        feature.add(ai(), category, text)

    private fun assertRejected(reason: String, receipt: Receipt<Unit>) =
        assertEquals(Receipt.Rejected(reason), receipt)

    private val done = Receipt.Done(Unit)

    // region 足す、直す

    /**
     * 番号：TEST-MEM-01
     * 確かめること：覚えた文が保存され、おかしい文と、同じ文、100 件の上限を断ること。
     * 成功の条件：前後の空白を取った文が 1 件残り、ほかは理由つきで断られる。
     */
    @Test
    fun add_savesTrimmedText_andRejectsBadOnes() = runTest {
        assertEquals(done, remember(" 猫を飼っている\n"))
        assertEquals(listOf("猫を飼っている"), x.memories.texts)
        assertEquals(x.clock.now(), x.memories.saved.value.single().learnedAt)
        assertRejected("文がない", remember("  "))
        assertRejected("長すぎる。短くまとめる", remember("あ".repeat(201)))
        assertRejected("もう覚えている", remember("猫を飼っている "))
        assertEquals(done, remember("い".repeat(200)))
        repeat(98) { assertEquals(done, remember("記憶 $it")) }
        assertRejected("いっぱい。古いものを消してもらう", remember("もう 1 つ"))
        assertEquals(100, x.memories.texts.size)
    }

    /**
     * 番号：TEST-MEM-02
     * 確かめること：直すと置き換わって前の文が 1 つ残り、分類だけも変えられること。
     * 成功の条件：分類だけなら前の文と日時が変わらない。変わらない、もうない、同じ文、読めない記憶は断る。
     */
    @Test
    fun revise_keepsOnePreviousText() = runTest {
        remember("猫を飼っている")
        remember("紅茶が好き")
        val learned = x.clock.now()
        x.clock.advance(1.minutes)
        suspend fun revise(text: String, category: MemoryCategory, id: Long = 1) =
            feature.revise(user(), id, category, text)

        assertEquals(done, revise("猫を飼っている", MemoryCategory.RELATION))
        val moved = x.memories.saved.value.first()
        assertEquals(MemoryCategory.RELATION, moved.category)
        assertNull(moved.previousText)
        assertEquals(learned, moved.learnedAt)

        assertEquals(done, revise("犬を飼っている ", MemoryCategory.RELATION))
        val revised = x.memories.saved.value.first()
        assertEquals("犬を飼っている" to "猫を飼っている", revised.text to revised.previousText)
        assertEquals(x.clock.now(), revised.learnedAt)

        assertRejected("変わっていない", revise("犬を飼っている", MemoryCategory.RELATION))
        assertRejected("もう覚えている", revise("紅茶が好き", MemoryCategory.BASIC))
        assertRejected("文がない", revise(" ", MemoryCategory.BASIC))
        assertRejected("長すぎる。短くまとめる", revise("あ".repeat(201), MemoryCategory.BASIC))
        assertRejected("記憶が見つからない", revise("鳥", MemoryCategory.BASIC, id = 9))
        x.memories.saved.value = x.memories.saved.value.map { it.copy(readable = false) }
        assertRejected(
            "読めないので直せない。消すことはできる",
            revise("鳥", MemoryCategory.BASIC)
        )
    }

    /**
     * 番号：TEST-MEM-02
     * 確かめること：双子（AI）が、1 つの発言への返事の中で同じ記憶を 2 回直せないこと。
     * 成功の条件：2 回目は断られ、元の文が前の文に残る。次の発言への返事なら直せる。
     */
    @Test
    fun aiRevise_twiceForOneUtterance_isRejected() = runTest {
        remember("猫")
        x.clock.advance(1.minutes)
        val answered = x.clock.now()
        suspend fun revise(text: String) =
            feature.revise(ai(), 1, MemoryCategory.BASIC, text, answeredAt = answered)
        assertEquals(done, revise("犬"))
        assertRejected("今の発言への返事で、もう直した", revise("鳥"))
        assertEquals("猫", x.memories.saved.value.single().previousText)
        val next = answered + 1.seconds
        assertEquals(done, feature.revise(ai(), 1, MemoryCategory.BASIC, "鳥", next))
    }

    // endregion

    // region 消す

    /**
     * 番号：TEST-MEM-03
     * 確かめること：利用者が消すとすぐ消え、確認待ちの記憶なら確認待ちも消えること。
     * 成功の条件：別の記憶を消したときは確認待ちが残る。もうない番号は断り、読めない記憶も消せる。
     */
    @Test
    fun userDelete_removesAtOnce() = runTest {
        listOf("一", "二", "三").forEach { remember(it) }
        feature.delete(ai(), 1)
        assertEquals(done, feature.delete(user(), 2))
        assertEquals(1L, pending?.id)
        assertEquals(done, feature.delete(user(), 1))
        assertNull(pending)
        assertRejected("記憶が見つからない", feature.delete(user(), 1))
        x.memories.saved.value = x.memories.saved.value.map { it.copy(readable = false) }
        assertEquals(done, feature.delete(user(), 3))
        assertTrue(x.memories.texts.isEmpty())
    }

    /**
     * 番号：TEST-MEM-04
     * 確かめること：双子（AI）が消そうとすると、消えずに確認待ちになること。
     * 成功の条件：確認が要ると返り、記憶は残る。新しい頼みで置き換わり、同じ頼みなら聞いた時刻が新しくなる。
     */
    @Test
    fun aiDelete_onlyAsks() = runTest {
        remember("一")
        remember("二")
        assertEquals(
            Receipt.NeedsConfirmation("忘れていいか、聞く"),
            feature.delete(ai(), 1)
        )
        assertEquals(PendingForget(1, "一", x.clock.now()), pending)
        x.clock.advance(5.seconds)
        feature.delete(ai(), 1)
        assertEquals(x.clock.now(), pending?.askedAt)
        feature.delete(ai(), 2)
        assertEquals("二", pending?.text)
        assertRejected("記憶が見つからない", feature.delete(ai(), 9))
        assertEquals("二", pending?.text)
        assertEquals(listOf("一", "二"), x.memories.texts)
    }

    /**
     * 番号：TEST-MEM-05
     * 確かめること：双子（AI）の決定は、聞いた後の 2 分以内の発言があるときだけ通ること。
     * 成功の条件：前の発言、発言なしでは消えず、確認待ちが残る。2 分を過ぎた発言では確認待ちが消える。
     */
    @Test
    fun aiConfirm_needsUtteranceAfterAsking() = runTest {
        remember("一")
        assertRejected("消すものがない", feature.confirmDeleteByAi(ai(), x.clock.now()))
        feature.delete(ai(), 1)
        val asked = x.clock.now()
        listOf(null, asked - 1.seconds, asked).forEach {
            assertRejected("まだ利用者の返事がない", feature.confirmDeleteByAi(ai(), it))
        }
        assertEquals(1L, pending?.id)
        val late = feature.confirmDeleteByAi(ai(), asked + 2.minutes + 1.seconds)
        assertRejected("時間がたったので、もう一度頼んでもらう", late)
        assertNull(pending)
        assertEquals(listOf("一"), x.memories.texts)

        // 発言が 2 分ちょうどなら、押すのが 2 分を過ぎても通る
        feature.delete(ai(), 1)
        x.clock.advance(2.minutes + 10.seconds)
        assertEquals(done, feature.confirmDeleteByAi(ai(), asked + 2.minutes))
        assertTrue(x.memories.texts.isEmpty())
        assertNull(pending)
    }

    /**
     * 番号：TEST-MEM-05
     * 確かめること：利用者の決定は、画面に出ている記憶が確認待ちと同じで、2 分以内のときだけ通ること。
     * 成功の条件：違う番号では何も消えない。過ぎていれば確認待ちが消える。もうない記憶なら断る。
     */
    @Test
    fun userConfirm_needsSameMemory() = runTest {
        remember("一")
        remember("二")
        feature.delete(ai(), 2)
        assertRejected("確認している記憶が変わった", feature.confirmDelete(user(), 1))
        assertEquals(done, feature.confirmDelete(user(), 2))
        assertEquals(listOf("一"), x.memories.texts)
        assertRejected("消すものがない", feature.confirmDelete(user(), 2))

        feature.delete(ai(), 1)
        x.clock.advance(2.minutes + 1.seconds)
        assertRejected(
            "時間がたったので、もう一度頼んでもらう",
            feature.confirmDelete(user(), 1)
        )
        assertNull(pending)

        feature.delete(ai(), 1)
        x.memories.saved.value = emptyList()
        assertRejected("記憶が見つからない", feature.confirmDelete(user(), 1))
        assertNull(pending)
    }

    /**
     * 番号：TEST-MEM-06
     * 確かめること：やめると消えないこと。確認待ちの記憶を直すと、確認待ちが消えること。
     * 成功の条件：やめるものがなければ断る。別の記憶を足す、直すでは確認待ちが残る。
     */
    @Test
    fun cancelAndRevise_dropPending() = runTest {
        remember("一")
        remember("二")
        assertRejected("やめるものがない", feature.cancelDelete(ai()))
        feature.delete(ai(), 1)
        assertEquals(done, feature.cancelDelete(user()))
        assertNull(pending)

        feature.delete(ai(), 1)
        remember("三")
        feature.revise(ai(), 2, MemoryCategory.BASIC, "に")
        assertRejected("変わっていない", feature.revise(ai(), 1, MemoryCategory.BASIC, "一"))
        assertEquals(1L, pending?.id)
        assertEquals(done, feature.revise(ai(), 1, MemoryCategory.BASIC, "いち"))
        assertNull(pending)
        assertEquals(listOf("いち", "に", "三"), x.memories.texts)
    }

    /**
     * 番号：TEST-MEM-07
     * 確かめること：議事録を消せて、今日の会話ともうない会話は断ること。
     * 成功の条件：日の区切り（午前 4 時）で数えた今日の会話は残る。
     */
    @Test
    fun deleteTranscript_keepsToday() = runTest {
        val yesterday = x.conversations.currentSession(DAY.minusDays(1)).getOrThrow().id
        val today = x.conversations.currentSession(DAY).getOrThrow().id
        listOf(yesterday, today).forEach {
            x.conversations.addMessage(
                NewMessage(
                    it,
                    x.clock.now(),
                    Speaker.USER,
                    InputKind.TEXT,
                    "一",
                    MessageStatus.OK
                )
            )
        }
        assertEquals(done, feature.deleteTranscript(user(), yesterday))
        assertRejected(
            "続いている会話は、日が変わってから消せる",
            feature.deleteTranscript(user(), today)
        )
        assertRejected("会話が見つからない", feature.deleteTranscript(user(), yesterday))
        val waiting = x.conversations.currentSession(DAY.minusDays(2)).getOrThrow().id
        x.conversations.addMessage(
            NewMessage(
                waiting,
                x.clock.now(),
                Speaker.AI,
                InputKind.TEXT,
                "",
                MessageStatus.PENDING
            )
        )
        assertRejected(
            "返事を待っているので、後でもう一度",
            feature.deleteTranscript(user(), waiting)
        )
        assertEquals(today, x.conversations.messages.value.first().sessionId)
        x.conversations.failWrites = true
        assertTrue(feature.deleteTranscript(user(), today) is Receipt.Failed)
    }

    // endregion

    // region 失敗

    /**
     * 番号：TEST-MEM-14
     * 確かめること：読めない、書けない、返らないときは「失敗した」になり、何も変わらないこと。
     * 成功の条件：確認待ちも残る。前の仕事が終わらない間の呼び出しは「実行中」で断る。
     */
    @Test
    fun failures_changeNothing() = runTest {
        remember("一")
        feature.delete(ai(), 1)
        val answered = x.clock.now() + 1.seconds
        val buttons: List<suspend () -> Receipt<Unit>> = listOf(
            { remember("二") },
            { feature.revise(ai(), 1, MemoryCategory.BASIC, "二") },
            { feature.delete(user(), 1) },
            { feature.confirmDelete(user(), 1) },
            { feature.confirmDeleteByAi(ai(), answered) }
        )
        x.memories.writeDelay = 1.minutes
        buttons.forEach { assertTrue(it() is Receipt.Failed) }
        x.memories.writeDelay = 0.seconds
        x.memories.failWrites = true
        buttons.forEach { assertTrue(it() is Receipt.Failed) }
        x.memories.failReads = true
        buttons.forEach { assertTrue(it() is Receipt.Failed) }
        x.memories.failReads = false
        x.memories.readDelay = 1.minutes
        buttons.forEach { assertTrue(it() is Receipt.Failed) }
        assertEquals(listOf("一"), x.memories.texts)
        assertEquals(1L, pending?.id)

        val slow = async { remember("二") }
        testScheduler.runCurrent()
        assertRejected("実行中", feature.cancelDelete(user()))
        assertTrue(slow.await() is Receipt.Failed)
        assertEquals(1L, pending?.id)
    }

    // endregion
}
