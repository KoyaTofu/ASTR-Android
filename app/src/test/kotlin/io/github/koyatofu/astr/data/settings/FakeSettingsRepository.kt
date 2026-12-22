package io.github.koyatofu.astr.data.settings

import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** テスト用の設定。メモリに持つだけ。失敗を試すときは [failWrites] などを true にする。 */
class FakeSettingsRepository(initial: AstrSettings = AstrSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(initial)
    override val hasApiKey = MutableStateFlow(false)

    /** 保存されている API キー。テストで中身を確かめるために公開する。 */
    var storedApiKey: String? = null
        private set

    var failWrites = false

    /** 書き込みにかかる時間。画面を閉じても保存が続くかを試すときに使う。 */
    var writeDelay: Duration = Duration.ZERO

    /** API キーの読み出しにかかる時間。 */
    var readDelay: Duration = Duration.ZERO

    /** true にすると、API キーの読み出しが失敗する（復号できないときの代わり）。 */
    var failReadApiKey = false

    override suspend fun update(transform: (AstrSettings) -> AstrSettings): Result<Unit> {
        delay(writeDelay)
        return write { settings.value = transform(settings.value) }
    }

    override suspend fun readApiKey(): Result<String?> {
        delay(readDelay)
        return if (failReadApiKey) {
            Result.failure(IllegalStateException("復号に失敗した（テスト）"))
        } else {
            Result.success(storedApiKey)
        }
    }

    override suspend fun saveApiKey(apiKey: String): Result<Unit> {
        delay(writeDelay)
        return write {
            storedApiKey = apiKey
            hasApiKey.value = true
        }
    }

    override suspend fun clearApiKey(): Result<Unit> = write {
        storedApiKey = null
        hasApiKey.value = false
    }

    private fun write(block: () -> Unit): Result<Unit> = if (failWrites) {
        Result.failure(IllegalStateException("書き込みに失敗した（テスト）"))
    } else {
        Result.success(block())
    }
}
