package io.github.koyatofu.astr.feature.profile

import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.TwinColor
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.data.settings.TwinShape
import io.github.koyatofu.astr.remote.RemoteFixture
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwinIdentityTest {
    private val x = RemoteFixture()
    private val done = Receipt.Done(Unit)
    private val unchanged = Receipt.Rejected("変わっていない")
    private val answers = PersonalityAnswers(worry = 1, disagreement = 2)
    private val twin get() = x.settings.settings.value.twin
    private val setup get() = x.settings.settings.value.setup

    // region はじめての設定の進み具合

    /**
     * 番号：TEST-TWIN-01
     * 確かめること：同意、設定を終える、あいさつを済ませるが、順番どおりに 1 回ずつだけ通ること。
     * 成功の条件：順番を飛ばすか 2 回目だと断られ、通ったときの日時が残る。
     */
    @Test
    fun setup_goesInOrderOnce() = runTest {
        assertEquals(Receipt.Rejected("先に同意が要る"), x.user.finishSetup())
        assertEquals(Receipt.Rejected("先に設定を終える"), x.ai.finishIntroduction())

        val consented = x.clock.now()
        assertEquals(done, x.user.consent())
        x.clock.advance(5.seconds)
        assertEquals(Receipt.Rejected("もう同意している"), x.user.consent())
        val finished = x.clock.now()
        assertEquals(done, x.user.finishSetup())
        x.clock.advance(5.seconds)
        assertEquals(Receipt.Rejected("もう終えている"), x.user.finishSetup())
        val introduced = x.clock.now()
        assertEquals(done, x.ai.finishIntroduction())
        x.clock.advance(5.seconds)
        assertEquals(Receipt.Rejected("もう済ませている"), x.ai.finishIntroduction())

        assertEquals(
            listOf(consented, finished, introduced),
            setup.run {
                listOf(consentedAt, doneAt, introducedAt)
            }
        )
    }

    // endregion

    // region 名前と象徴

    /**
     * 番号：TEST-TWIN-02
     * 確かめること：名前と象徴を保存でき、おかしな名前と同じ値は断ること。
     * 成功の条件：前後の空白は取られ、空の名前は「なし」になる。21 字、改行、同じ値では何も変わらない。
     */
    @Test
    fun setTwin_savesOrRejects() = runTest {
        assertEquals(done, x.user.setTwin("  ルナ ", TwinColor.BLUE, TwinShape.LEAF))
        val luna = TwinProfile("ルナ", TwinColor.BLUE, TwinShape.LEAF)
        assertEquals(luna, twin)

        assertEquals(unchanged, x.user.setTwin("ルナ", TwinColor.BLUE, TwinShape.LEAF))
        val long = x.user.setTwin("あ".repeat(21), TwinColor.PINK, TwinShape.LEAF)
        assertTrue("$long", long is Receipt.Rejected && "長すぎる" in long.reason)
        val broken = x.user.setTwin("ル\nナ", TwinColor.PINK, TwinShape.LEAF)
        assertEquals(Receipt.Rejected("名前に改行がある"), broken)
        assertEquals(luna, twin)

        assertEquals(done, x.user.setTwin("あ".repeat(20), TwinColor.BLUE, TwinShape.LEAF))
        assertEquals(done, x.user.setTwin("  ", TwinColor.WHITE, TwinShape.CIRCLE))
        assertEquals(TwinProfile(), twin)
    }

    // endregion

    // region 話し方

    /**
     * 番号：TEST-TWIN-03
     * 確かめること：渡した項目だけが変わり、おかしな値、変わらない値、空の頼みは断ること。
     * 成功の条件：ほかの項目は残り、空の文字の項目は「なし」になる。双子（AI）からも同じように変わる。
     */
    @Test
    fun setSpeech_changesOnlyGivenItems() = runTest {
        val first = SpeechChange(dialect = "関西弁", callMe = "あなた", replyNote = " 短く ")
        assertEquals(done, x.user.setSpeech(first))
        assertEquals(done, x.ai.setSpeech(SpeechChange(politeness = Politeness.CASUAL)))
        val now = TwinProfile(
            politeness = Politeness.CASUAL,
            dialect = "関西弁",
            callMe = "あなた",
            replyNote = "短く"
        )
        assertEquals(now, twin)

        assertEquals(Receipt.Rejected("変えるものがない"), x.user.setSpeech(SpeechChange()))
        assertEquals(unchanged, x.user.setSpeech(first))
        listOf(
            SpeechChange(dialect = "あ".repeat(21)),
            SpeechChange(callMe = "あ".repeat(21)),
            SpeechChange(replyNote = "あ".repeat(101))
        ).forEach {
            val receipt = x.user.setSpeech(it)
            assertTrue("$receipt", receipt is Receipt.Rejected && "長すぎる" in receipt.reason)
        }
        assertEquals(now, twin)

        assertEquals(done, x.user.setSpeech(SpeechChange(Politeness.NONE, "", " ", "")))
        assertEquals(TwinProfile(), twin)
    }

    // endregion

    // region 性格

    /**
     * 番号：TEST-TWIN-04
     * 確かめること：答え直すと前の土台が消え、今の答えから作った土台だけが保存されること。
     * 成功の条件：もとにした答えが違う、空、301 字の土台は断られる。答えがない、範囲の外、同じ答えも断られる。
     */
    @Test
    fun personality_followsTheAnswers() = runTest {
        assertEquals(Receipt.Rejected("答えがない"), x.user.answerPersonality(PersonalityAnswers()))
        listOf(PersonalityAnswers(worry = 3), PersonalityAnswers(tempo = -1)).forEach {
            assertEquals(Receipt.Rejected("答えの値がおかしい"), x.user.answerPersonality(it))
        }
        assertEquals(done, x.user.answerPersonality(answers))
        assertEquals(unchanged, x.user.answerPersonality(answers))

        assertEquals(Receipt.Rejected("文がない"), x.ai.savePersonality(answers, " \n"))
        val long = x.ai.savePersonality(answers, "あ".repeat(301))
        assertTrue("$long", long is Receipt.Rejected && "長すぎる" in long.reason)
        assertNull(twin.personality)
        assertEquals(done, x.ai.savePersonality(answers, "率直な相棒"))
        assertEquals("率直な相棒", twin.personality)

        val again = answers.copy(tempo = 0)
        assertEquals(done, x.user.answerPersonality(again))
        assertNull(twin.personality)
        assertEquals(Receipt.Rejected("答えが変わった"), x.ai.savePersonality(answers, "古い文"))
        assertNull(twin.personality)
    }

    // endregion

    // region 保存できないとき

    private val buttons: List<suspend () -> Receipt<Unit>> = listOf(
        { x.user.setTwin("ルナ", TwinColor.BLUE, TwinShape.LEAF) },
        { x.user.setSpeech(SpeechChange(dialect = "関西弁")) },
        { x.user.answerPersonality(answers) },
        { x.ai.savePersonality(PersonalityAnswers(), "率直な相棒") },
        { x.user.consent() },
        { x.user.finishSetup() },
        { x.ai.finishIntroduction() }
    )

    /**
     * 番号：TEST-TWIN-05
     * 確かめること：保存できないか、2 秒で返らないときは、どのボタンも「失敗した」を返すこと。
     * 成功の条件：7 つのボタンがどれも Failed で、設定は変わらない。
     */
    @Test
    fun buttons_storageFails_returnFailed() = runTest {
        val before = x.settings.settings.value
        val start = before.copy(setup = before.setup.copy(consentedAt = x.clock.now()))
        buttons.forEachIndexed { i, button ->
            x.settings.settings.value = when (i) {
                5 -> start
                6 -> start.copy(setup = start.setup.copy(doneAt = x.clock.now()))
                else -> before
            }
            val kept = x.settings.settings.value
            x.settings.failWrites = true
            assertTrue("$i", button() is Receipt.Failed)
            x.settings.failWrites = false
            x.settings.writeDelay = 3.seconds
            assertTrue("$i", button() is Receipt.Failed)
            x.settings.writeDelay = 0.seconds
            assertEquals(kept, x.settings.settings.value)
        }
    }

    /**
     * 番号：TEST-TWIN-05
     * 確かめること：前の仕事が 1 秒で終わらなければ、どのボタンも断ること。
     * 成功の条件：7 つのボタンがどれも Rejected（実行中）を返す。
     */
    @Test
    fun buttons_busy_areRejected() = runTest {
        buttons.forEachIndexed { i, button ->
            x.settings.writeDelay = 1.9.seconds
            val busy = async { x.user.setMonthlyBudget(600 + i) }
            advanceTimeBy(0.1.seconds)
            assertEquals("$i", Receipt.Rejected(Feature.BUSY), button())
            busy.await()
        }
    }

    // endregion
}
