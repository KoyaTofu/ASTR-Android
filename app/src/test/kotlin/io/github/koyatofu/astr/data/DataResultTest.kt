package io.github.koyatofu.astr.data

import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DataResultTest {
    // region やり直し

    /**
     * 番号：TEST-QUIET-21
     * 確かめること：保存先が失敗したら、自分で 2 回までやり直すこと。
     * 成功の条件：2 回失敗して 3 回目にできれば成功。3 回とも失敗すれば失敗。値がおかしい失敗は、やり直さない。
     */
    @Test
    fun storageFailure_isRetriedTwice() = runTest {
        suspend fun triesUntil(success: Int, failure: Exception): Pair<Int, Boolean> {
            var tries = 0
            val result = dataCatching { if (++tries < success) throw failure }
            return tries to result.isSuccess
        }
        assertEquals(1 to true, triesUntil(1, IOException()))
        assertEquals(3 to true, triesUntil(3, IOException()))
        assertEquals(3 to false, triesUntil(4, IOException()))
        assertEquals(1 to false, triesUntil(3, IllegalArgumentException()))
        val kept = dataCatching<Unit> { throw IOException("書けない") }
        assertTrue(kept.exceptionOrNull() is IOException)
    }

    // endregion
}
