package io.github.koyatofu.astr.core.mode

import io.github.koyatofu.astr.arch.core.StatefulCore
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Instant

/** 声の会話をしてよいかを決めるモード。 */
enum class AstrMode {
    NORMAL,

    /** 聞かないモード。マイクを開けず、声も出さない。 */
    QUIET,

    /** まだ読めていない、または読めなかった。聞かないモードと同じに扱う。 */
    UNKNOWN
}

/**
 * 今のモードを持つ部品（C3-1）。
 *
 * マイク管理と窓口係は、この状態を直接見る。決まるまでは「分からない」で、マイクは開かない。
 */
@Singleton
class ModeController @Inject constructor(private val clock: Clock) :
    StatefulCore<AstrMode>(AstrMode.UNKNOWN) {
    // 次に聞かない時間が始まる時刻。スマホが眠っていて切り替えが遅れても、過ぎたら聞かない
    @Volatile
    private var quietFrom: Instant? = null

    fun set(mode: AstrMode, quietFrom: Instant? = null) {
        this.quietFrom = quietFrom
        update { mode }
    }

    /** 今のモード。開ける直前や声を出す直前は、[state] ではなく、こちらで確かめる。 */
    fun current(): AstrMode = if (quietTimeStarted()) AstrMode.QUIET else state.value

    /** 次に聞かない時間が始まる時刻を過ぎたのに、まだ合わせ直していないか。 */
    fun quietTimeStarted(): Boolean = quietFrom?.let { clock.now() >= it } == true
}
