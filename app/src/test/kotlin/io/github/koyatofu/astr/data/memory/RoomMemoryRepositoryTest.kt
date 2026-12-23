package io.github.koyatofu.astr.data.memory

import io.github.koyatofu.astr.data.crypto.FakeTextCipher
import io.github.koyatofu.astr.data.db.inMemoryDatabase
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomMemoryRepositoryTest {
    private val database = inMemoryDatabase()
    private val cipher = FakeTextCipher()
    private val repository = RoomMemoryRepository(database.memoryDao(), cipher)
    private val now = Instant.fromEpochSeconds(1_000)

    @After
    fun tearDown() = database.close()

    // region 保存

    /**
     * 番号：TEST-MEM-08
     * 確かめること：覚えていることの文と前の文、見出しが暗号で保存され、読むと元に戻ること。
     * 成功の条件：表の中の文字は暗号で、置き場から読むと元の文になる。読めなくなった記憶も消せる。
     */
    @Test
    fun texts_areEncrypted_andUnreadableRowsStay() = runTest {
        val id = repository
            .add(NewMemory(MemoryCategory.BASIC, "猫がいる", "ペット", alwaysSent = true), now)
            .getOrThrow()
        val memory = repository.read().getOrThrow().single()
        assertEquals("猫がいる", memory.text)
        assertEquals("ペット" to true, memory.title to memory.alwaysSent)
        repository.update(memory.copy(text = "犬がいる", previousText = "猫がいる")).getOrThrow()

        val row = database.memoryDao().observeAll().first().single()
        assertEquals("v1:00000000:るいが犬", row.text)
        assertEquals("v1:00000000:るいが猫", row.previousText)
        assertEquals("v1:00000000:トッペ", row.title)
        assertEquals("猫がいる", repository.memories.first().single().previousText)

        cipher.lost = setOf("犬がいる")
        val lost = repository.read().getOrThrow().single()
        assertFalse(lost.readable)
        assertEquals("（読めなくなった記憶）", lost.text)
        repository.remove(id).getOrThrow()
        assertTrue(repository.read().getOrThrow().isEmpty())
        assertTrue(repository.update(memory).isFailure)
    }

    // endregion
}
