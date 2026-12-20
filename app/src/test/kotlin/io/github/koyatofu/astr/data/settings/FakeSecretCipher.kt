package io.github.koyatofu.astr.data.settings

/** テスト用の暗号化。バイトを反転するだけ。[failing] にすると、例外の文に値を入れて失敗する。 */
class FakeSecretCipher(var failing: Boolean = false) : SecretCipher {
    override fun encrypt(plain: ByteArray): EncryptedSecret {
        if (failing) error("暗号化できない: ${plain.decodeToString()}")
        return EncryptedSecret(
            iv = byteArrayOf(1, 2, 3),
            data = plain.map {
                it.toInt().inv().toByte()
            }.toByteArray()
        )
    }

    override fun decrypt(secret: EncryptedSecret): ByteArray {
        val plain = secret.data.map { it.toInt().inv().toByte() }.toByteArray()
        if (failing) error("復号できない: ${plain.decodeToString()}")
        return plain
    }
}
