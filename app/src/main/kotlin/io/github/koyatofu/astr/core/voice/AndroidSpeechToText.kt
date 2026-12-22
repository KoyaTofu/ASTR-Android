package io.github.koyatofu.astr.core.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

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

    // 端末の中だけで認識する。日本語のデータがないと分かったら、アプリが動いている間はネットも使う
    @Volatile
    private var offlineOnly = true

    override fun problem(): HearingProblem? = gate.problem()
        ?: HearingProblem.UNAVAILABLE.takeIf {
            inCall() || !SpeechRecognizer.isRecognitionAvailable(context)
        }

    override fun listen(): Flow<Heard> =
        gate.guard(::recognizeOnce).flowOn(Dispatchers.Main.immediate)

    private fun inCall() = audio.mode == AudioManager.MODE_IN_CALL ||
        audio.mode == AudioManager.MODE_IN_COMMUNICATION

    private fun recognizeOnce(): Flow<Heard> = callbackFlow {
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partialResults: Bundle?) {
                textOf(partialResults)?.let { trySend(Heard.Partial(it)) }
            }

            override fun onResults(results: Bundle?) {
                trySend(textOf(results)?.let(Heard::Utterance) ?: Heard.Silence)
                close()
            }

            override fun onError(error: Int) {
                trySend(heardOf(error))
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
                Intent(REQUEST).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offlineOnly)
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

    private fun heardOf(error: Int): Heard = when (error) {
        // 何も聞き取れなかっただけ。前の 1 回が片付くまでの「使用中」も、少し待てば直る
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> Heard.Silence

        // このアプリに権限があるのに返ることもある（音声認識のアプリの側に、権限がないとき）
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            Heard.Failed(gate.problem() ?: HearingProblem.UNAVAILABLE)

        in NEEDS_NETWORK if offlineOnly -> {
            offlineOnly = false
            Heard.Silence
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

        /** 端末の中だけでは認識できないときに返る失敗。 */
        val NEEDS_NETWORK = buildSet {
            add(SpeechRecognizer.ERROR_NETWORK)
            add(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
            add(SpeechRecognizer.ERROR_SERVER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
                add(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
            }
        }
    }
}
