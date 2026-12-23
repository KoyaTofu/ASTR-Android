package io.github.koyatofu.astr.core.voice

import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.mode.ModeController
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper.idleMainLooper
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
class AndroidSpeechToTextTest {
    private val mode = ModeController(FakeClock()).apply { set(AstrMode.NORMAL) }
    private val gate = MicrophoneGate(mode) { true }
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val ears = AndroidSpeechToText(context, gate)
    private val scope = CoroutineScope(Dispatchers.Main)
    private val heard = mutableListOf<Heard>()

    private val recognizer get() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    @After
    fun tearDown() = scope.cancel()

    @Before
    fun setUp() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        // 普通の音声認識のアプリが入っている端末にする
        val service = ComponentName("ears", "ears.Service")
        shadowOf(context.packageManager).run {
            addServiceIfNotPresent(service)
            addIntentFilterForService(service, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        }
    }

    private fun listen(outside: Boolean = true): Job = scope.launch {
        ears.listen(outside).collect {
            heard +=
                it
        }
    }
        .also { idleMainLooper() }

    private fun results(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    // region OS の音声認識

    /**
     * 番号：TEST-CONV-68
     * 確かめること：OS の途中の文字と結果が、順に届くこと。
     * 成功の条件：途中の文字、発言の順に流れて終わり、終わった後は「使用中」が消える。
     */
    @Test
    fun results_flowAsPartialThenUtterance() {
        val job = listen()
        assertTrue(gate.state.value)
        recognizer.triggerOnPartialResults(results("おは"))
        recognizer.triggerOnResults(results("おはよう"))
        idleMainLooper()

        assertEquals(listOf(Heard.Partial("おは"), Heard.Utterance("おはよう")), heard)
        assertTrue(job.isCompleted)
        assertFalse(gate.state.value)
    }

    /**
     * 番号：TEST-CONV-68
     * 確かめること：OS の失敗が、無言と、理由つきの失敗に分かれること。
     * 成功の条件：聞き取れないと使用中は無言になる。ASTR に権限があるのに権限の失敗が返ったら「使えない」になる。
     */
    @Test
    fun errors_areMappedToReasons() {
        val expected = mapOf(
            SpeechRecognizer.ERROR_NO_MATCH to Heard.Silence,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT to Heard.Silence,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY to Heard.Silence,
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS to
                Heard.Failed(HearingProblem.UNAVAILABLE),
            SpeechRecognizer.ERROR_AUDIO to Heard.Failed(HearingProblem.UNAVAILABLE)
        )
        for ((error, result) in expected) {
            heard.clear()
            listen()
            recognizer.triggerOnError(error)
            idleMainLooper()
            assertEquals(listOf(result), heard)
        }
    }

    /**
     * 番号：TEST-CONV-79
     * 確かめること：声を外に送ってよいと言われるまで、端末の中だけで認識する係しか使わないこと。
     * 成功の条件：中でできないと分かると、理由が返って次は始めない。よいと言われた後は、普通の係で聞く。
     */
    @Test
    fun outsideNotAllowed_neverLeavesDevice() {
        listen(outside = false)
        assertTrue(offlineOnly())
        recognizer.triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        idleMainLooper()
        assertEquals(listOf<Heard>(Heard.Failed(HearingProblem.LEAVES_DEVICE)), heard)
        assertEquals(HearingProblem.LEAVES_DEVICE, ears.problem(outside = false))

        val before = recognizer
        listen(outside = false)
        assertSame(before, recognizer)
        assertEquals(Heard.Failed(HearingProblem.LEAVES_DEVICE), heard.last())

        assertNull(ears.problem(outside = true))
        listen(outside = true)
        assertNotSame(before, recognizer)
        assertFalse(offlineOnly())
    }

    /**
     * 番号：TEST-CONV-79
     * 確かめること：よいと言われていても、まず端末の中だけで試し、だめなときだけ外に送ること。
     * 成功の条件：1 回目の失敗は無言として聞き直し、2 回目の失敗は「使えない」になる。マイクの不調では外に送らない。
     */
    @Test
    fun outsideAllowed_triesInsideFirst() {
        listen(outside = true)
        assertTrue(offlineOnly())
        recognizer.triggerOnError(SpeechRecognizer.ERROR_AUDIO)
        idleMainLooper()
        listen(outside = true)
        assertTrue(offlineOnly())
        recognizer.triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        idleMainLooper()
        listen(outside = true)
        assertFalse(offlineOnly())
        recognizer.triggerOnError(SpeechRecognizer.ERROR_NETWORK)
        idleMainLooper()

        val unavailable = Heard.Failed(HearingProblem.UNAVAILABLE)
        assertEquals(listOf(unavailable, Heard.Silence, unavailable), heard)
    }

    /**
     * 番号：TEST-CONV-79
     * 確かめること：一時的な失敗 1 回では、端末の中ではできないと決めないこと。
     * 成功の条件：1 回目は端末の中で聞き直す。聞き取れたら数え直し、2 回続いたら、中ではできないとみなす。
     */
    @Test
    fun oddErrors_twiceInARow_giveUpInside() {
        fun fail() {
            listen(outside = false)
            recognizer.triggerOnError(SpeechRecognizer.ERROR_CLIENT)
            idleMainLooper()
        }
        fail()
        listen(outside = false)
        recognizer.triggerOnResults(results("おはよう"))
        idleMainLooper()
        fail()
        assertNull(ears.problem(outside = false))
        fail()
        assertEquals(HearingProblem.LEAVES_DEVICE, ears.problem(outside = false))
        assertEquals(Heard.Failed(HearingProblem.LEAVES_DEVICE), heard.last())
        assertEquals(2, heard.count { it == Heard.Silence })
    }

    /**
     * 番号：TEST-CONV-79
     * 確かめること：日本語のデータが端末にあるかを、話す前に確かめられること。
     * 成功の条件：入っていれば false、入っていなければ true。返事がなければ、分からないので false。
     */
    @Test
    fun needsOutside_looksForJapanese() {
        fun ask(answer: () -> Unit): Boolean? {
            var needs: Boolean? = null
            scope.launch { needs = ears.needsOutside() }
            idleMainLooper()
            answer()
            idleMainLooper()
            return needs
        }
        fun support(vararg installed: String) = RecognitionSupport.Builder()
            .setInstalledOnDeviceLanguages(installed.toList())
            .build()
        assertEquals(false, ask { recognizer.triggerSupportResult(support("en-US", "ja-JP")) })
        assertEquals(true, ask { recognizer.triggerSupportResult(support("en-US")) })
        assertEquals(false, ask { idleMainLooper(5, TimeUnit.SECONDS) })
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        assertEquals(HearingProblem.LEAVES_DEVICE, ears.problem(outside = false))
        assertEquals(true, ask {})
    }

    private fun offlineOnly() = recognizer.lastRecognizerIntent
        .getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)

    /**
     * 番号：TEST-CONV-68
     * 確かめること：聞くのをやめるか、聞かないモードになると、OS の音声認識を片付けること。
     * 成功の条件：どちらの場合も「使用中」が消え、聞かないモードでは理由が流れる。
     */
    @Test
    fun cancelOrQuiet_releasesMicrophone() {
        val job = listen()
        job.cancel()
        idleMainLooper()
        assertFalse(gate.state.value)
        assertTrue(recognizer.isDestroyed)

        listen()
        assertTrue(gate.state.value)
        mode.set(AstrMode.QUIET)
        idleMainLooper()
        assertFalse(gate.state.value)
        assertEquals(listOf<Heard>(Heard.Failed(HearingProblem.QUIET)), heard)
        assertEquals(HearingProblem.QUIET, ears.problem(outside = true))
    }

    // endregion

    // region 読み上げの前の片付け

    /**
     * 番号：TEST-CONV-69
     * 確かめること：声に出すと変な記号を外し、読むものがなければ飛ばすこと。
     * 成功の条件：太字や見出しの印が消え、URL は「リンク」になり、記号だけなら null。
     */
    @Test
    fun spokenForm_dropsMarks() {
        assertEquals("大事な話です。", spokenForm("**大事**な話です。"))
        assertEquals("リンク を見て。", spokenForm("- https://example.com/a?b=1 を見て。"))
        assertEquals("リンクを見て", spokenForm("https://example.com/を見て"))
        assertEquals("アスターだよ", spokenForm("ASTRだよ"))
        assertNull(spokenForm("---\n"))
    }

    // endregion
}
