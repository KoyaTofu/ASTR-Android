package io.github.koyatofu.astr.ui.home

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeViewModelTest {
    @Test
    fun uiState_initialValue_isReady() = runTest {
        val viewModel = HomeViewModel()

        assertEquals(HomeUiState(isReady = true), viewModel.uiState.value)
    }
}
