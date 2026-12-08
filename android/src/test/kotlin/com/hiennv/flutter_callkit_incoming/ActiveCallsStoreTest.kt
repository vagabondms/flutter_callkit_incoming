package com.hiennv.flutter_callkit_incoming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ActiveCallsStoreTest {

    private val activeCallsJson =
        """[{"id":"call-1","extra":{"token":"call-token-secret","livekitToken":"livekit-token-secret"}}]"""

    @Test
    fun `write stores ciphertext without token plain text and read returns original json`() {
        val storage = FakeStorage()
        val store = ActiveCallsStore(storage, JvmAesGcmCipher())

        store.writeJson(activeCallsJson)

        val stored = storage.value!!
        assertTrue(stored.startsWith(ActiveCallsStore.ENCRYPTED_PREFIX))
        assertNoTokens(stored)
        assertEquals(activeCallsJson, store.readJson())
    }

    @Test
    fun `legacy plain text value is re-encrypted on first read`() {
        val storage = FakeStorage(activeCallsJson)
        val cipher = JvmAesGcmCipher()

        val json = ActiveCallsStore(storage, cipher).readJson()

        assertEquals(activeCallsJson, json)
        val stored = storage.value!!
        assertTrue(stored.startsWith(ActiveCallsStore.ENCRYPTED_PREFIX))
        assertNoTokens(stored)
        // A fresh store (e.g. after process restart) still reads the migrated value.
        assertEquals(activeCallsJson, ActiveCallsStore(storage, cipher).readJson())
    }

    @Test
    fun `legacy plain text is removed from disk when encryption fails`() {
        val storage = FakeStorage(activeCallsJson)
        val store = ActiveCallsStore(storage, FailingCipher())

        assertEquals(activeCallsJson, store.readJson())

        assertNull(storage.value)
        assertEquals(activeCallsJson, store.readJson())
    }

    @Test
    fun `undecryptable value is cleared and read as no active calls`() {
        val storage = FakeStorage()
        ActiveCallsStore(storage, JvmAesGcmCipher()).writeJson(activeCallsJson)

        // A different key simulates a lost or regenerated keystore key.
        val json = ActiveCallsStore(storage, JvmAesGcmCipher()).readJson()

        assertEquals(ActiveCallsStore.EMPTY_JSON, json)
        assertNull(storage.value)
    }

    @Test
    fun `corrupted ciphertext is cleared and read as no active calls`() {
        val storage = FakeStorage(ActiveCallsStore.ENCRYPTED_PREFIX + "not-base64!!")

        val json = ActiveCallsStore(storage, JvmAesGcmCipher()).readJson()

        assertEquals(ActiveCallsStore.EMPTY_JSON, json)
        assertNull(storage.value)
    }

    @Test
    fun `encrypted value without available cipher is cleared`() {
        val storage = FakeStorage(ActiveCallsStore.ENCRYPTED_PREFIX + "abc")

        val json = ActiveCallsStore(storage, null).readJson()

        assertEquals(ActiveCallsStore.EMPTY_JSON, json)
        assertNull(storage.value)
    }

    @Test
    fun `without cipher nothing is written to disk and value lives in memory`() {
        val storage = FakeStorage()
        val store = ActiveCallsStore(storage, null)

        store.writeJson(activeCallsJson)

        assertNull(storage.value)
        assertEquals(activeCallsJson, store.readJson())
    }

    @Test
    fun `clear removes stored and in-memory values`() {
        val storage = FakeStorage()
        val store = ActiveCallsStore(storage, JvmAesGcmCipher())
        store.writeJson(activeCallsJson)

        store.clear()

        assertNull(storage.value)
        assertEquals(ActiveCallsStore.EMPTY_JSON, store.readJson())
    }

    @Test
    fun `missing value reads as no active calls`() {
        assertEquals(
            ActiveCallsStore.EMPTY_JSON,
            ActiveCallsStore(FakeStorage(), JvmAesGcmCipher()).readJson(),
        )
    }

    private fun assertNoTokens(stored: String) {
        assertFalse(stored.contains("call-token-secret"))
        assertFalse(stored.contains("livekit-token-secret"))
    }

    private class FakeStorage(var value: String? = null) : ActiveCallsStorage {
        override fun get(): String? = value
        override fun put(value: String) {
            this.value = value
        }
        override fun remove() {
            value = null
        }
    }

    /** Same AES-GCM layout as [KeystoreActiveCallsCipher], with an in-memory JCE key. */
    private class JvmAesGcmCipher : ActiveCallsCipher {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun encrypt(plainText: String): String {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plainText.toByteArray()))
        }

        override fun decrypt(cipherText: String): String {
            val bytes = Base64.getDecoder().decode(cipherText)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            return String(cipher.doFinal(bytes, 12, bytes.size - 12))
        }
    }

    private class FailingCipher : ActiveCallsCipher {
        override fun encrypt(plainText: String): String = throw IllegalStateException("no key")
        override fun decrypt(cipherText: String): String = throw IllegalStateException("no key")
    }
}
