package com.hiennv.flutter_callkit_incoming

import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import androidx.core.content.ContextCompat

// WSD-349 fork: this file does not exist upstream. Keep upstream files limited to a
// one-line call into this helper so the fork can be rebased on new upstream releases.

/**
 * Registers [receiver] so that only this app (and the system) can deliver to it, on
 * every API level. Below API 33 a plain registerReceiver() is exported, so any app
 * could send it a broadcast; ContextCompat guards that path with a signature permission.
 */
internal fun registerInternalReceiver(
    context: Context,
    receiver: BroadcastReceiver,
    filter: IntentFilter,
) {
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
}
