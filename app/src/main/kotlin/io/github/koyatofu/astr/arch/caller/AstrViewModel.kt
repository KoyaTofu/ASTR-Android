package io.github.koyatofu.astr.arch.caller

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import kotlinx.coroutines.launch

/**
 * 画面の ViewModel の土台。リモコン（ふつうは UserRemote）を持つ。
 *
 * ボタンは [press] で押し、受け取った受付票は [onReceipt] で画面の状態に変える。
 * 一度きりのイベントは送らず、状態として表す。
 */
abstract class AstrViewModel<R : Remote>(protected val remote: R) : ViewModel() {
    protected fun <T> press(
        button: suspend R.() -> Receipt<T>,
        onReceipt: (Receipt<T>) -> Unit = {}
    ) {
        viewModelScope.launch { onReceipt(remote.button()) }
    }
}
