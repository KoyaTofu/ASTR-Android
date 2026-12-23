package io.github.koyatofu.astr.core.voice

import android.content.Context
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.mode.ModeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    private val ears =
        AndroidSpeechToText(ApplicationProvider.getApplicationContext<Context>(), gate)
    private val scope = CoroutineScope(Dispatchers.Main)
    private val heard = mutableListOf<Heard>()

    private val recognizer get() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    @After
    fun tearDown() = scope.cancel()

    private fun listen(): Job = scope.launch { ears.listen().collect { heard += it } }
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
            SpeechRecognizer.ERROR_CLIENT to Heard.Failed(HearingProblem.UNAVAILABLE)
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
     * 番号：TEST-CONV-68
     * 確かめること：端末の中だけで認識できないとき、1 回だけネットも使って聞き直すこと。
     * 成功の条件：初めは端末の中だけで頼み、言葉のデータがなければ無言として聞き直し、次はネットも使って頼む。2 回目の失敗は「使えない」になる。
     */
    @Test
    fun offlineUnavailable_retriesWithNetwork() {
        listen()
        assertTrue(offlineOnly())
        recognizer.triggerOnError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        idleMainLooper()
        listen()
        assertFalse(offlineOnly())
        recognizer.triggerOnError(SpeechRecognizer.ERROR_NETWORK)
        idleMainLooper()

        assertEquals(
            listOf(Heard.Silence, Heard.Failed(HearingProblem.UNAVAILABLE)),
            heard
        )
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
        assertEquals(HearingProblem.QUIET, ears.problem())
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
