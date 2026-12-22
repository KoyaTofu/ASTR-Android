package io.github.koyatofu.astr.data.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject

/** 秘密の値（API キー）を暗号化する。テストではフェイクに差し替える。 */
interface SecretCipher {
    fun encrypt(plain: ByteArray): EncryptedSecret

    fun decrypt(secret: EncryptedSecret): ByteArray
}

/** 暗号文と、暗号化に使った初期化ベクトル。 */
class EncryptedSecret(val iv: ByteArray, val data: ByteArray)

/**
 * Android Keystore の鍵（AES-GCM）で暗号化する。鍵そのものは端末の外に出せない。
 *
 * 例外の文には、暗号化する値を入れない。
 */
internal class KeystoreSecretCipher @Inject constructor() : SecretCipher {
    override fun encrypt(plain: ByteArray): EncryptedSecret {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return EncryptedSecret(iv = cipher.iv, data = cipher.doFinal(plain))
    }

    override fun decrypt(secret: EncryptedSecret): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, secret.iv))
        return cipher.doFinal(secret.data)
    }

    // 同時に作ると、後の鍵が前の鍵を上書きし、前の鍵で書いたものを読めなくなる
    private fun key(): SecretKey = synchronized(KEY_LOCK) { findOrMakeKey() }

    private fun findOrMakeKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or
                    KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        val KEY_LOCK = Any()
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "astr_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val KEY_BITS = 256
    }
}
