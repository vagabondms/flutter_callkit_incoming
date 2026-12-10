package com.hiennv.flutter_callkit_incoming

/**
 * Raw string slot that holds the persisted ACTIVE_CALLS value.
 *
 * Kept free of Android types so [ActiveCallsStore] can be unit-tested on the JVM.
 */
internal interface ActiveCallsStorage {
    fun get(): String?
    fun put(value: String)
    fun remove()
}

/**
 * Encrypts the ACTIVE_CALLS JSON before it reaches disk.
 *
 * Implementations throw on any failure (missing key, tampered ciphertext, keystore error);
 * [ActiveCallsStore] decides how to recover.
 */
internal interface ActiveCallsCipher {
    fun encrypt(plainText: String): String
    fun decrypt(cipherText: String): String
}

/**
 * Persists the active call list without leaving its JSON (which carries the app's `extra`,
 * including call and media tokens) in plain text.
 *
 * - Writes are stored as [ENCRYPTED_PREFIX] + ciphertext.
 * - A plain-text value left by an older plugin version is re-encrypted on first read, so the
 *   original JSON does not stay on disk after an upgrade.
 * - A value that cannot be decrypted (for example after the keystore key was lost) is removed
 *   and read as "no active calls" instead of crashing.
 * - When no cipher is available or encryption fails, nothing is written to disk; the list is
 *   kept in process memory only.
 */
internal class ActiveCallsStore(
    private val storage: ActiveCallsStorage,
    private val cipher: ActiveCallsCipher?,
    private val log: (String) -> Unit = {},
) {
    private var memoryOnlyJson: String? = null

    /** Returns the stored JSON, or [EMPTY_JSON] when nothing readable is stored. */
    @Synchronized
    fun readJson(): String {
        memoryOnlyJson?.let { return it }
        val stored = storage.get() ?: return EMPTY_JSON
        if (!stored.startsWith(ENCRYPTED_PREFIX)) {
            log("ACTIVE_CALLS stored as plain text — re-encrypting")
            writeJson(stored)
            return stored
        }
        val activeCipher = cipher
        if (activeCipher == null) {
            log("ACTIVE_CALLS is encrypted but no cipher is available — clearing")
            storage.remove()
            return EMPTY_JSON
        }
        return try {
            activeCipher.decrypt(stored.substring(ENCRYPTED_PREFIX.length))
        } catch (e: Exception) {
            log("ACTIVE_CALLS could not be decrypted — clearing: ${e.javaClass.simpleName}")
            storage.remove()
            EMPTY_JSON
        }
    }

    @Synchronized
    fun writeJson(json: String) {
        val encrypted = try {
            cipher?.encrypt(json)
        } catch (e: Exception) {
            log("ACTIVE_CALLS could not be encrypted — keeping in memory only: ${e.javaClass.simpleName}")
            null
        }
        if (encrypted == null) {
            storage.remove()
            memoryOnlyJson = json
            return
        }
        memoryOnlyJson = null
        storage.put(ENCRYPTED_PREFIX + encrypted)
    }

    @Synchronized
    fun clear() {
        memoryOnlyJson = null
        storage.remove()
    }

    companion object {
        const val ENCRYPTED_PREFIX = "enc:v1:"
        const val EMPTY_JSON = "[]"
    }
}
