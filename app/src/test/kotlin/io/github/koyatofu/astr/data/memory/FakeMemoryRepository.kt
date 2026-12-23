package io.github.koyatofu.astr.data.memory

import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** テスト用の、覚えていること。メモリに持つだけ。 */
class FakeMemoryRepository : MemoryRepository {
    val saved = MutableStateFlow<List<Memory>>(emptyList())
    var failReads = false
    var failWrites = false
    var readDelay: Duration = Duration.ZERO
    var writeDelay: Duration = Duration.ZERO

    val texts get() = saved.value.map { it.text }

    override val memories: Flow<List<Memory>> = saved.map {
        if (failReads) error("読めない（テスト）")
        it
    }

    override suspend fun read(): Result<List<Memory>> {
        delay(readDelay)
        return if (failReads) failure() else Result.success(saved.value)
    }

    suspend fun add(category: MemoryCategory, text: String, learnedAt: Instant): Result<Long> =
        add(NewMemory(category, text), learnedAt)

    override suspend fun add(memory: NewMemory, learnedAt: Instant): Result<Long> {
        delay(writeDelay)
        if (failWrites) return failure()
        val id = (saved.value.maxOfOrNull { it.id } ?: 0) + 1
        saved.value += Memory(
            id,
            memory.category,
            memory.text,
            null,
            readable = true,
            learnedAt,
            memory.title,
            memory.alwaysSent
        )
        return Result.success(id)
    }

    override suspend fun update(memory: Memory): Result<Unit> {
        delay(writeDelay)
        if (failWrites) return failure()
        saved.value = saved.value.map { if (it.id == memory.id) memory else it }
        return Result.success(Unit)
    }

    override suspend fun remove(id: Long): Result<Unit> {
        delay(writeDelay)
        if (failWrites) return failure()
        saved.value = saved.value.filter { it.id != id }
        return Result.success(Unit)
    }

    private fun <T> failure(): Result<T> = Result.failure(IllegalStateException("保存先（テスト）"))
}
