package io.github.koyatofu.astr.data.crypto

/** テスト用の暗号化。文字を逆に並べて印を付けるだけ。[lost] にした文は読めなくなる。 */
class FakeTextCipher(var lost: Set<String> = emptySet()) : TextCipher {
    override suspend fun encrypt(plain: String): String = HEAD + plain.reversed()

    override suspend fun decrypt(stored: String): String? {
        if (!stored.startsWith(HEAD)) return stored
        return stored.removePrefix(HEAD).reversed().takeIf { it !in lost }
    }

    private companion object {
        const val HEAD = "${TextCipher.MARK}00000000:"
    }
}
