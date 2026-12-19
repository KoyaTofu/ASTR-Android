package io.github.koyatofu.astr.arch.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 直近の呼び出しと受付票の記録。不具合の調査と「さっき何した？」への答えに使う。
 *
 * 件数が [capacity] を超えたら古いものから捨てる。アプリ全体で 1 つ作る。
 */
class CallLog(private val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive: $capacity" }
    }

    /** 記録 1 件分。 */
    data class Entry(val call: Call, val receipt: Receipt<*>)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())

    /** 古い順に並んだ記録。 */
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun record(call: Call, receipt: Receipt<*>) {
        _entries.update { (it + Entry(call, receipt)).takeLast(capacity) }
    }
}
