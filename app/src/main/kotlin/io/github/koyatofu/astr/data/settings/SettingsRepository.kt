package io.github.koyatofu.astr.data.settings

import io.github.koyatofu.astr.arch.data.Repository
import kotlinx.coroutines.flow.Flow

/** 設定の値と、暗号化した API キー。 */
interface SettingsRepository : Repository {
    /** 設定の値を流す。何も保存していなければ初期値。 */
    val settings: Flow<AstrSettings>

    /** API キーが保存されているか。 */
    val hasApiKey: Flow<Boolean>

    /** 今の値をもとに、設定の値をまとめて書き換える。 */
    suspend fun update(transform: (AstrSettings) -> AstrSettings): Result<Unit>

    /** API キーを復号して返す。保存されていなければ null。失敗の理由の文には API キーを入れない。 */
    suspend fun readApiKey(): Result<String?>

    /** API キーを暗号化して保存する。使えるかの確認は、呼ぶ側が先に済ませる。 */
    suspend fun saveApiKey(apiKey: String): Result<Unit>

    suspend fun clearApiKey(): Result<Unit>
}
