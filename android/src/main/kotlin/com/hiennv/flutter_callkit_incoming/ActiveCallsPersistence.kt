package com.hiennv.flutter_callkit_incoming

import android.content.Context
import android.util.Log

// WSD-342 fork: wiring between SharedPreferencesUtils.kt and the encrypted ActiveCallsStore.
// Kept in its own file so upstream SharedPreferencesUtils.kt only needs one-line call swaps
// (marked `// WSD-342 fork`). See FORK_CHANGES.md.

// Must match CALLKIT_PREFERENCES_FILE_NAME in SharedPreferencesUtils.kt.
private const val ACTIVE_CALLS_PREFERENCES_FILE_NAME = "flutter_callkit_incoming"
private const val ACTIVE_CALLS_KEY = "ACTIVE_CALLS"
private const val ACTIVE_CALLS_LOG_TAG = "CallkitSharedPrefs"

private var activeCallsStore: ActiveCallsStore? = null

/**
 * ACTIVE_CALLS carries each call's `extra`, which apps may fill with call credentials, so it is
 * only persisted encrypted with an Android Keystore key. See [ActiveCallsStore].
 */
@Synchronized
private fun activeCallsStore(context: Context): ActiveCallsStore {
    activeCallsStore?.let { return it }
    val appPrefs = context.applicationContext
        .getSharedPreferences(ACTIVE_CALLS_PREFERENCES_FILE_NAME, Context.MODE_PRIVATE)
    val storage = object : ActiveCallsStorage {
        override fun get(): String? = appPrefs.getString(ACTIVE_CALLS_KEY, null)
        override fun put(value: String) {
            appPrefs.edit().putString(ACTIVE_CALLS_KEY, value).commit()
        }
        override fun remove() {
            appPrefs.edit().remove(ACTIVE_CALLS_KEY).commit()
        }
    }
    return ActiveCallsStore(
        storage,
        KeystoreActiveCallsCipher.createOrNull(),
    ) { message -> Log.w(ACTIVE_CALLS_LOG_TAG, message) }.also { activeCallsStore = it }
}

/** Decrypted ACTIVE_CALLS JSON, or "[]" when nothing readable is stored. */
internal fun readActiveCallsJson(context: Context?): String {
    if (context == null) return ActiveCallsStore.EMPTY_JSON
    return activeCallsStore(context).readJson()
}

internal fun writeActiveCallsJson(context: Context?, json: String) {
    if (context == null) return
    activeCallsStore(context).writeJson(json)
}

internal fun clearActiveCalls(context: Context?) {
    if (context == null) return
    activeCallsStore(context).clear()
}
