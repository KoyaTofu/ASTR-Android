package io.github.koyatofu.astr.arch.caller

import io.github.koyatofu.astr.arch.CounterFeature
import io.github.koyatofu.astr.arch.CounterRemote
import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AstrViewModelTest {
    private class CounterViewModel(remote: CounterRemote) : AstrViewModel<CounterRemote>(remote) {
        private val _lastCount = MutableStateFlow<Int?>(null)
        val lastCount: StateFlow<Int?> = _lastCount.asStateFlow()

        fun onIncrementClick() = press({ increment() }) { receipt ->
            if (receipt is Receipt.Done) _lastCount.value = receipt.value
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun press_turnsReceiptIntoUiState() = runTest {
        val clock = FakeClock()
        val remote =
            CounterRemote(CounterFeature(clock), Caller.User, CallLog(capacity = 10), clock)
        val viewModel = CounterViewModel(remote)

        viewModel.onIncrementClick()

        assertEquals(1, viewModel.lastCount.value)
    }
}
