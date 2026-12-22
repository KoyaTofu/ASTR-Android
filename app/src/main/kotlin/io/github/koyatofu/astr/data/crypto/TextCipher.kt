package io.github.koyatofu.astr.data.crypto

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.koyatofu.astr.data.settings.EncryptedSecret
import io.github.koyatofu.astr.data.settings.SecretCipher
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 議事録や記憶の文章を、保存する前に暗号にする（C4-2）。 */
interface TextCipher {
    suspend fun encrypt(plain: String): String

    /**
     * 元の文に戻す。暗号にする前の版で書いた文は、そのまま返す。
     *
     * 鍵がないか、鍵を開けられなければ null。鍵の置き場を読めないだけなら、例外を投げる。
     */
    suspend fun decrypt(stored: String): String?

    companion object {
        /** 暗号の文字列の頭。ConversationDao の SQL も、この後の鍵の番号までの形を書いている。 */
        const val MARK = "v1:"
    }
}

/** 文章の鍵だけを置く DataStore。 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class TextKeyStore

/**
 * 文章用の鍵で暗号にする。鍵は、端末の鍵（[SecretCipher]）で包んで DataStore に置く。
 *
 * 1 件ごとに Android Keystore を呼ぶと遅いので、開けた鍵はメモリに持つ。
 * いちばん新しい鍵を開けられなければ、鍵を足す。前の鍵は消さない。
 */
@Singleton
internal class WrappedKeyTextCipher @Inject constructor(
    private val wrapper: SecretCipher,
    @param:TextKeyStore private val store: DataStore<Preferences>
) : TextCipher {
    private class TextKey(val id: String, val secret: SecretKey)

    private val opened = ConcurrentHashMap<String, SecretKey>()
    private val lock = Mutex()

    @Volatile
    private var writing: TextKey? = null

    override suspend fun encrypt(plain: String): String {
        val key = writing ?: lock.withLock { writing ?: writingKey().also { writing = it } }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key.secret)
        val body = cipher.iv + cipher.doFinal(plain.toByteArray())
        return "${TextCipher.MARK}${key.id}:${body.toBase64()}"
    }

    override suspend fun decrypt(stored: String): String? {
        val (id, body) = FORMAT.matchEntire(stored)?.destructured ?: return stored
        val key = opened[id] ?: lock.withLock {
            opened[id] ?: readKeys().find { it.id == id }?.let(::open)
        } ?: return null
        return try {
            val bytes = Base64.getDecoder().decode(body)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private suspend fun writingKey(): TextKey {
        val last = readKeys().lastOrNull()
        val secret = last?.let(::open)
        return if (last != null && secret != null) TextKey(last.id, secret) else addKey()
    }

    private suspend fun addKey(): TextKey {
        val raw = ByteArray(KEY_BYTES).also(RANDOM::nextBytes)
        val id = ByteArray(ID_BYTES).also(RANDOM::nextBytes)
            .joinToString("") { "%02x".format(it) }
        val wrapped = wrapper.encrypt(raw)
        val line = "$id:${wrapped.iv.toBase64()}:${wrapped.data.toBase64()}"
        store.edit { it[KEYS] = listOfNotNull(it[KEYS], line).joinToString("\n") }
        return TextKey(id, raw.toKey()).also { opened[id] = it.secret }
    }

    private class WrappedKey(val id: String, val secret: EncryptedSecret)

    // 1 行だけおかしくても、ほかの鍵は使う
    private suspend fun readKeys(): List<WrappedKey> =
        store.data.first()[KEYS].orEmpty().lines().mapNotNull { line ->
            val parts = line.split(':')
            try {
                val (id, iv, data) = parts
                val decoder = Base64.getDecoder()
                WrappedKey(id, EncryptedSecret(decoder.decode(iv), decoder.decode(data)))
            } catch (_: RuntimeException) {
                null
            }
        }

    // Keystore は端末ごとにいろいろな例外を投げるので、開けられないものはどれも同じに扱う
    private fun open(key: WrappedKey): SecretKey? = try {
        wrapper.decrypt(key.secret).toKey().also { opened[key.id] = it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun ByteArray.toKey() = SecretKeySpec(this, "AES")

    private fun ByteArray.toBase64(): String = Base64.getEncoder().encodeToString(this)

    private companion object {
        val KEYS = stringPreferencesKey("wrapped_keys")
        val FORMAT = Regex("v1:([0-9a-f]{8}):([A-Za-z0-9+/=]+)")
        val RANDOM = SecureRandom()
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BYTES = 32
        const val ID_BYTES = 4
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
