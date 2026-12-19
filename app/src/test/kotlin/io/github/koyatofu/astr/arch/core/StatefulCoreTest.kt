package io.github.koyatofu.astr.arch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class StatefulCoreTest {
    private class Toggle : StatefulCore<Boolean>(false) {
        fun flip() = update { !it }
    }

    @Test
    fun update_changesPublishedState() {
        val toggle = Toggle()

        toggle.flip()

        assertEquals(true, toggle.state.value)
    }
}
