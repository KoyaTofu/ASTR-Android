package io.github.koyatofu.astr.data.settings

import kotlinx.coroutines.flow.MutableStateFlow

/** テスト用の設定。メモリに持つだけ。失敗を試すときは [failWrites] などを true にする。 */
class FakeSettingsRepository(initial: AstrSettings = AstrSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(initial)
    override val hasApiKey = MutableStateFlow(false)

    /** 保存されている API キー。テストで中身を確かめるために公開する。 */
    var storedApiKey: String? = null
        private set

    var failWrites = false

    /** true にすると、API キーの読み出しが失敗する（復号できないときの代わり）。 */
    var failReadApiKey = false

    override suspend fun update(transform: (AstrSettings) -> AstrSettings): Result<Unit> =
        write { settings.value = transform(settings.value) }

    override suspend fun readApiKey(): Result<String?> = if (failReadApiKey) {
        Result.failure(IllegalStateException("復号に失敗した（テスト）"))
    } else {
        Result.success(storedApiKey)
    }

    override suspend fun saveApiKey(apiKey: String): Result<Unit> = write {
        storedApiKey = apiKey
        hasApiKey.value = true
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
