package io.github.koyatofu.astr.arch.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 状態を持つ部品の土台（モード、マイク、音声認識など）。状態を持たない部品は継承しない。
 *
 * 状態は [state] で公開し、変えられるのは部品自身だけ。
 * 処理の結果は、成功か理由つきの失敗で返す（例外を投げっ放しにしない）。
 */
abstract class StatefulCore<S>(initial: S) {
    private val _state = MutableStateFlow(initial)

    val state: StateFlow<S> = _state.asStateFlow()

    /** 今の状態をもとに、まとめて書き換える。同時に呼ばれても更新は失われない。 */
    protected fun update(transform: (S) -> S) {
        _state.update(transform)
    }
}
