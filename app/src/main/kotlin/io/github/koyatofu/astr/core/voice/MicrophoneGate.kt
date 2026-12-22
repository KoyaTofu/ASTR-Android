package io.github.koyatofu.astr.core.voice

import io.github.koyatofu.astr.arch.core.StatefulCore
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.mode.ModeController
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformWhile

/** マイクの権限があるか。Android に聞く部分だけを分けて、テストで差し替える。 */
fun interface MicrophonePermission {
    fun granted(): Boolean
}

/**
 * マイクを開けてよいかを決める、ただ 1 つの場所（C2-4）。状態は、マイクを使っているか。
 *
 * モードを直接見ていて、聞かないモードになったら、開いているマイクもすぐ閉じる。
 */
@Singleton
class MicrophoneGate @Inject constructor(
    private val mode: ModeController,
    private val permission: MicrophonePermission
) : StatefulCore<Boolean>(initial = false) {
    /** 開けられないなら、その理由。モードが分からないときも開けない。 */
    fun problem(): HearingProblem? = when {
        mode.state.value != AstrMode.NORMAL -> HearingProblem.QUIET
        !permission.granted() -> HearingProblem.PERMISSION
        else -> null
    }

    /** マイクを使う処理 [open] を、開けてよい間だけ動かす。閉じるべきときは理由を流して終わる。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun guard(open: () -> Flow<Heard>): Flow<Heard> = mode.state
        .map { it == AstrMode.NORMAL }
        .distinctUntilChanged()
        .flatMapLatest {
            when (val problem = problem()) {
                null -> open().onStart { update { true } }.onCompletion { update { false } }
                else -> flowOf(Heard.Failed(problem))
            }
        }
        .transformWhile { heard ->
            emit(heard)
            heard is Heard.Partial
        }
}
