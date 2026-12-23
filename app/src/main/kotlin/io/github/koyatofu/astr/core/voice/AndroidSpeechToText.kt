package io.github.koyatofu.astr.core.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * OS の音声認識で聞く。声は OS が直接受け取り、このアプリには文字だけが届く。
 *
 * SpeechRecognizer はメインスレッドからしか触れないので、流れ全体をそこで動かす。
 */
@Singleton
class AndroidSpeechToText @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val gate: MicrophoneGate
) : SpeechToText {
    private val audio = context.getSystemService(AudioManager::class.java)

    // 端末の中だけではできないと、1 度分かったか。アプリが動いている間は覚えておく
    @Volatile
    private var insideFailed = false

    // 訳の分からない失敗が、続けて何回あったか。1 回なら一時的なものとみなす
    @Volatile
    private var oddErrors = 0

    override fun problem(outside: Boolean): HearingProblem? = gate.problem() ?: when {
        inCall() -> HearingProblem.UNAVAILABLE
        canStayInside() -> null
        !SpeechRecognizer.isRecognitionAvailable(context) -> HearingProblem.UNAVAILABLE
        !outside -> HearingProblem.LEAVES_DEVICE
        else -> null
    }

    override fun listen(outside: Boolean): Flow<Heard> =
        gate.guard { recognizeOnce(outside) }.flowOn(Dispatchers.Main.immediate)

    override suspend fun needsOutside(): Boolean = when {
        !canStayInside() -> SpeechRecognizer.isRecognitionAvailable(context)
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> false
        else -> withTimeoutOrNull(SUPPORT_LIMIT) { japaneseInside() } == false
    }

    // 端末の中だけで認識する係を使えるか。普通の係は、頼み方によらず声を外に送ることがある
    private fun canStayInside() = !insideFailed &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /** 日本語のデータが端末にあるか。分からなければ null。 */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun japaneseInside(): Boolean? = withContext(Dispatchers.Main.immediate) {
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        try {
            suspendCancellableCoroutine { waiting ->
                recognizer.checkRecognitionSupport(
                    REQUEST,
                    context.mainExecutor,
                    object : RecognitionSupportCallback {
                        override fun onSupportResult(support: RecognitionSupport) {
                            val languages = support.installedOnDeviceLanguages
                            waiting.resume(languages.any { it.startsWith("ja") })
                        }

                        override fun onError(error: Int) = waiting.resume(null)
                    }
                )
            }
        } finally {
            recognizer.destroy()
        }
    }

    private fun inCall() = audio.mode == AudioManager.MODE_IN_CALL ||
        audio.mode == AudioManager.MODE_IN_COMMUNICATION

    private fun recognizeOnce(outside: Boolean): Flow<Heard> = callbackFlow {
        val inside = canStayInside()
        if (!inside && !outside) {
            trySend(Heard.Failed(HearingProblem.LEAVES_DEVICE))
            close()
            return@callbackFlow
        }
        val recognizer = if (inside) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partialResults: Bundle?) {
                textOf(partialResults)?.let { trySend(Heard.Partial(it)) }
            }

            override fun onResults(results: Bundle?) {
                oddErrors = 0
                trySend(textOf(results)?.let(Heard::Utterance) ?: Heard.Silence)
                close()
            }

            override fun onError(error: Int) {
                trySend(heardOf(error, inside, outside))
                close()
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        try {
            recognizer.startListening(
                Intent(REQUEST).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, inside)
            )
        } catch (_: SecurityException) {
            // 確かめてから始めるまでの間に、権限が外された
            trySend(Heard.Failed(HearingProblem.PERMISSION))
            close()
        }
        awaitClose {
            recognizer.cancel()
            recognizer.destroy()
        }
    }

    private fun textOf(results: Bundle?): String? = results
        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        ?.firstOrNull()
        ?.takeIf(String::isNotBlank)

    private fun heardOf(error: Int, inside: Boolean, outside: Boolean): Heard = when (error) {
        // 何も聞き取れなかっただけ。前の 1 回が片付くまでの「使用中」も、少し待てば直る
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> Heard.Silence

        // このアプリに権限があるのに返ることもある（音声認識のアプリの側に、権限がないとき）
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            Heard.Failed(gate.problem() ?: HearingProblem.UNAVAILABLE)

        // マイクの不調は、外に送っても直らない
        SpeechRecognizer.ERROR_AUDIO -> Heard.Failed(HearingProblem.UNAVAILABLE)

        // 日本語のデータがないなど。機種によって返る番号が違うので、ほかの失敗も、2 回続けば中ではできないとみなす
        else if inside -> {
            oddErrors++
            if (error in NOT_INSIDE || oddErrors >= ODD_LIMIT) insideFailed = true
            problem(outside)?.let(Heard::Failed) ?: Heard.Silence
        }

        else -> Heard.Failed(HearingProblem.UNAVAILABLE)
    }

    private companion object {
        val REQUEST: Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

        /** 端末の中だけでは、はっきりできないと分かる失敗。 */
        val NOT_INSIDE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setOf(
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
            )
        } else {
            emptySet()
        }
        const val ODD_LIMIT = 2

        /** 端末に日本語のデータがあるかを、OS に聞く締め切り。 */
        val SUPPORT_LIMIT = 3.seconds
    }
}
