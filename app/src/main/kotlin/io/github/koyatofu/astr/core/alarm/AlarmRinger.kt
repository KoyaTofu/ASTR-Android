package io.github.koyatofu.astr.core.alarm

import kotlinx.coroutines.flow.StateFlow

/**
 * 機械音とバイブで知らせる部品（C4-1）。
 *
 * 音は 1 つだけで、重ねて鳴らしても増えない。最後に [ring] を呼んでから 5 分で、自分で止まる。
 * 急ぎなので、受信口が機能を待たずに直接呼ぶ。
 */
interface AlarmRinger {
    /** 鳴っているか。 */
    val state: StateFlow<Boolean>

    fun ring()

    fun stop()
}
