package io.github.koyatofu.astr.core.voice

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** OS の読み上げで話す。準備に失敗したら、次に話すときにもう一度準備する。 */
@Singleton
class AndroidSpeechOutput @Inject constructor(
    @param:ApplicationContext private val context: Context
) : SpeechOutput {
    private val preparing = Mutex()
    private var engine: TextToSpeech? = null

    override suspend fun speak(text: String): Result<Unit> {
        val tts = preparing.withLock { engine ?: prepare().also { engine = it } }
            ?: return Result.failure(IllegalStateException("日本語の読み上げが使えない"))
        return suspendCancellableCoroutine { waiter ->
            val id = UUID.randomUUID().toString()
            fun finish(result: Result<Unit>) {
                if (waiter.isActive) waiter.resume(result) { _, _, _ -> }
            }
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit

                override fun onDone(utteranceId: String) {
                    if (utteranceId == id) finish(Result.success(Unit))
                }

                @Deprecated("OS が呼ぶので、残しておく")
                override fun onError(utteranceId: String) = onError(utteranceId, TextToSpeech.ERROR)

                override fun onError(utteranceId: String, errorCode: Int) {
                    if (utteranceId == id) {
                        finish(Result.failure(IllegalStateException("読み上げの失敗: $errorCode")))
                    }
                }
            })
            waiter.invokeOnCancellation { tts.stop() }
            if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
                finish(Result.failure(IllegalStateException("読み上げを始められない")))
            }
        }
    }

    private suspend fun prepare(): TextToSpeech? {
        val started = CompletableDeferred<Int>()
        val tts = TextToSpeech(context) { started.complete(it) }
        var ready = false
        try {
            ready = started.await() == TextToSpeech.SUCCESS &&
                tts.setLanguage(Locale.JAPAN) >= TextToSpeech.LANG_AVAILABLE
            if (ready) tts.setAudioAttributes(VOICE)
        } finally {
            if (!ready) tts.shutdown()
        }
        return tts.takeIf { ready }
    }

    private companion object {
        val VOICE: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
