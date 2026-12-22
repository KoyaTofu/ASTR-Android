package io.github.koyatofu.astr.data.crypto

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.koyatofu.astr.data.settings.EncryptedSecret
import io.github.koyatofu.astr.data.settings.FakeSecretCipher
import io.github.koyatofu.astr.data.settings.SecretCipher
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WrappedKeyTextCipherTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "text_keys.preferences_pb") }

    private fun TestScope.store() = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = backgroundScope
    ) { file }

    private suspend fun DataStore<Preferences>.keyCount() =
        data.first()[stringPreferencesKey("wrapped_keys")].orEmpty().lines()
            .count { it.isNotEmpty() }

    /** 前に包んだ鍵を開けられなくなった端末の鍵。新しく包むことはできる。 */
    private class LostKeyCipher : SecretCipher {
        private val inner = FakeSecretCipher()
        private val mine = mutableListOf<EncryptedSecret>()

        override fun encrypt(plain: ByteArray) = inner.encrypt(plain).also { mine += it }

        override fun decrypt(secret: EncryptedSecret): ByteArray {
            check(mine.any { it.data.contentEquals(secret.data) }) { "開けられない" }
            return inner.decrypt(secret)
        }
    }

    // region 文章の暗号

    /**
     * 番号：TEST-MEM-09
     * 確かめること：初めてなら鍵を作り、アプリを起動し直しても同じ鍵で読めること。
     * 成功の条件：暗号の文字列に元の文がなく、同じ文でも毎回違う。別のインスタンスで元に戻り、鍵は 1 つのまま。
     */
    @Test
    fun firstUse_makesOneKey_andSurvivesRestart() = runTest {
        val store = store()
        val cipher = WrappedKeyTextCipher(FakeSecretCipher(), store)
        val stored = cipher.encrypt("猫を飼っている")
        assertTrue(stored, stored.startsWith("v1:"))
        assertFalse(stored, "猫" in stored)
        assertNotEquals(stored, cipher.encrypt("猫を飼っている"))

        val restarted = WrappedKeyTextCipher(FakeSecretCipher(), store)
        assertEquals("猫を飼っている", restarted.decrypt(stored))
        assertEquals("", restarted.decrypt(restarted.encrypt("")))
        assertEquals(1, store.keyCount())
        assertEquals("前の版の文", restarted.decrypt("前の版の文"))
        assertEquals("v1:で始まる文", restarted.decrypt("v1:で始まる文"))
    }

    /**
     * 番号：TEST-MEM-09
     * 確かめること：前の鍵を開けられなくなったら、鍵を足して書き続けられること。
     * 成功の条件：前の文だけが読めず、新しい文は読める。前の鍵は消えない。
     */
    @Test
    fun lostKey_addsNewKey_andKeepsOld() = runTest {
        val store = store()
        val old = WrappedKeyTextCipher(FakeSecretCipher(), store).encrypt("前の文")

        val cipher = WrappedKeyTextCipher(LostKeyCipher(), store)
        assertNull(cipher.decrypt(old))
        assertEquals("新しい文", cipher.decrypt(cipher.encrypt("新しい文")))
        assertEquals(2, store.keyCount())
        assertEquals("前の文", WrappedKeyTextCipher(FakeSecretCipher(), store).decrypt(old))
    }

    /**
     * 番号：TEST-MEM-09
     * 確かめること：鍵のファイルが壊れていたら、新しい鍵から始められること。
     * 成功の条件：壊れたファイルでも暗号にでき、前の文は「読めない」になる。
     */
    @Test
    fun corruptedFile_startsWithNewKey() = runTest {
        file.writeBytes(byteArrayOf(-1, -1, -1))
        val cipher = WrappedKeyTextCipher(FakeSecretCipher(), store())
        assertNull(cipher.decrypt("v1:00000000:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
        assertEquals("新しい文", cipher.decrypt(cipher.encrypt("新しい文")))
    }

    /**
     * 番号：TEST-MEM-09
     * 確かめること：鍵のファイルを読めないだけのときは、新しい鍵を作らずに失敗すること。
     * 成功の条件：暗号にするのも戻すのも例外になり、ファイルへの書き込みがない。
     */
    @Test
    fun unreadableFile_failsWithoutNewKey() = runTest {
        var writes = 0
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("読めない") }

            override suspend fun updateData(
                transform: suspend (t: Preferences) -> Preferences
            ): Preferences {
                writes++
                return emptyPreferences()
            }
        }
        val cipher = WrappedKeyTextCipher(FakeSecretCipher(), broken)
        assertTrue(runCatching { cipher.encrypt("文") }.exceptionOrNull() is IOException)
        assertTrue(
            runCatching { cipher.decrypt("v1:00000000:AAAA") }.exceptionOrNull() is IOException
        )
        assertEquals(0, writes)
    }

    // endregion
}
