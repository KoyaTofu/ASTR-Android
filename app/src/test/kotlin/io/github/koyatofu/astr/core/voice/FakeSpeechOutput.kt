package io.github.koyatofu.astr.core.voice

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/** テスト用の口。1 文に [duration] かかる。読み終えた文を [spoken]、始めた文を [started] に残す。 */
class FakeSpeechOutput : SpeechOutput {
    var duration: Duration = 1.seconds
    var fail = false

    /** 今、音が鳴っているか。 */
    var speaking = false
        private set
    val started = mutableListOf<String>()
    val spoken = mutableListOf<String>()

    override suspend fun speak(text: String): Result<Unit> {
        started += text
        if (fail) return Result.failure(IllegalStateException("声が出ない（テスト）"))
        speaking = true
        try {
            delay(duration)
        } finally {
            speaking = false
        }
        spoken += text
        return Result.success(Unit)
    }
}
