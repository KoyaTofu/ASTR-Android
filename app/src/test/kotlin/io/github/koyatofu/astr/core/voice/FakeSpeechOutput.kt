package io.github.koyatofu.astr.core.voice

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/** テスト用の口。1 文に [duration] かかる。読み終えた文を [spoken]、始めた文を [started] に残す。 */
class FakeSpeechOutput : SpeechOutput {
    var duration: Duration = 1.seconds
    var fail = false
    val started = mutableListOf<String>()
    val spoken = mutableListOf<String>()

    override suspend fun speak(text: String): Result<Unit> {
        started += text
        if (fail) return Result.failure(IllegalStateException("声が出ない（テスト）"))
        delay(duration)
        spoken += text
        return Result.success(Unit)
    }
}
