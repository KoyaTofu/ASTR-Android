package io.github.koyatofu.astr.core.mode

import io.github.koyatofu.astr.arch.core.StatefulCore
import javax.inject.Inject
import javax.inject.Singleton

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
class ModeController @Inject constructor() : StatefulCore<AstrMode>(AstrMode.UNKNOWN) {
    fun set(mode: AstrMode) = update { mode }
}
