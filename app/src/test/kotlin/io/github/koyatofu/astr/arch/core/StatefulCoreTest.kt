package io.github.koyatofu.astr.arch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class StatefulCoreTest {
    private class Toggle : StatefulCore<Boolean>(false) {
        fun flip() = update { !it }
    }

    // region 状態の公開

    /**
     * 番号：TEST-ARCH-14
     * 確かめること：部品が状態を書き換えると、公開している state に反映されること。
     * 成功の条件：flip のあと、state の値が false から true になる。
     */
    @Test
    fun update_changesPublishedState() {
        val toggle = Toggle()

        toggle.flip()

        assertEquals(true, toggle.state.value)
    }

    // endregion
}
