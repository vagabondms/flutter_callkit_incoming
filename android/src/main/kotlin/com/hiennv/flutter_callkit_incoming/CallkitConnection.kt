package com.hiennv.flutter_callkit_incoming

import android.content.Intent
import android.media.AudioManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.Bundle
import android.telecom.Connection
import android.telecom.DisconnectCause
import android.telecom.TelecomManager
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-managed Telecom [Connection] implementation for flutter_callkit_incoming.
 *
 * Hosts the call in the Android Telecom framework with `PROPERTY_SELF_MANAGED` so
 * the OS treats it as a first-party phone call — granting it keyguard-bypass /
 * full-screen-intent priority on strict OEMs (Samsung Knox, Xiaomi, etc.) that
 * otherwise ignore [android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED]
 * on ordinary Activities.
 *
 * Lifecycle:
 *  1. [CallkitConnectionService.onCreateIncomingConnection] returns a
 *     ringing Connection instance.
 *  2. User taps Accept in our notification → plugin's BroadcastReceiver maps the
 *     broadcast to the matching connection via [find] and calls [setActive].
 *  3. User taps Decline / End → [setDisconnected] + [destroy] → unregister.
 *
 * Connection lookup uses a process-wide [ConcurrentHashMap] keyed by the call id
 * (the plugin's existing `Data.id` field). The OS holds the Connection object in
 * the Telecom framework; we keep a parallel reference so our BroadcastReceiver
 * can drive state transitions.
 */
@RequiresApi(Build.VERSION_CODES.M)
class CallkitConnection(
    context: Context,
    val callId: String,
    val bundle: Bundle,
) : Connection() {

    private val appContext = context.applicationContext
    private val acceptRouted = AtomicBoolean(false)
    private val terminalRouted = AtomicBoolean(false)

    @Volatile
    private var accepted = false

    companion object {
        private const val TAG = "CallkitConnection"
        private const val RESUME_POLL_GRACE_MS = 2000L
        private const val RESUME_POLL_INTERVAL_MS = 1000L

        /** Bundle key — pass the full call Data bundle through Telecom extras. */
        const val EXTRA_CALL_BUNDLE = "com.hiennv.flutter_callkit_incoming.CALL_BUNDLE"

        private val activeConnections = ConcurrentHashMap<String, CallkitConnection>()

        fun find(callId: String): CallkitConnection? = activeConnections[callId]

        fun register(callId: String, conn: CallkitConnection) {
            activeConnections[callId] = conn
        }

        fun unregister(callId: String) {
            activeConnections.remove(callId)
        }

        /** For testing / cleanup — release all refs (Connection objects already destroyed by OS). */
        fun clearAll() {
            activeConnections.clear()
        }

        fun activeCount(): Int = activeConnections.size
    }

    init {
        connectionProperties = PROPERTY_SELF_MANAGED
        audioModeIsVoip = true
        // CAPABILITY_HOLD ("can be held right now") and CAPABILITY_SUPPORT_HOLD
        // ("hold feature exists") are distinct flags and Telecom requires BOTH:
        // when the user answers another call, CallsManager only holds the active
        // call if it has CAPABILITY_HOLD — otherwise onHold() is never invoked
        // and the call is disconnected or left running unheld.
        connectionCapabilities = CAPABILITY_MUTE or CAPABILITY_HOLD or CAPABILITY_SUPPORT_HOLD
        register(callId, this)
        Log.d(TAG, "Connection created id=$callId active=${activeCount()}")
    }

    // -------------------------------------------------------------------------
    // Telecom → app lifecycle callbacks
    //
    // These fire when the user interacts with the OS-level call UI (system
    // dialer, car Bluetooth, watch, etc.). In our app-driven model we still
    // handle the primary Accept/Decline via our own notification buttons, but
    // the OS can also trigger these — we must honor both paths.
    // -------------------------------------------------------------------------

    override fun onAnswer() {
        super.onAnswer()
        Log.d(TAG, "onAnswer id=$callId")
        setActive()
        routeAccept("telecom_on_answer")
    }

    override fun onReject() {
        super.onReject()
        Log.d(TAG, "onReject id=$callId")
        routeTerminal(
            CallkitConstants.ACTION_CALL_DECLINE,
            "telecom_on_reject",
            DisconnectCause.REJECTED,
        )
    }

    override fun onDisconnect() {
        super.onDisconnect()
        val wasAccepted = accepted
        Log.d(TAG, "onDisconnect id=$callId accepted=$wasAccepted")
        if (wasAccepted) {
            routeTerminal(
                CallkitConstants.ACTION_CALL_ENDED,
                "telecom_on_disconnect_after_accept",
                DisconnectCause.LOCAL,
            )
        } else {
            routeTerminal(
                CallkitConstants.ACTION_CALL_TIMEOUT,
                "telecom_on_disconnect_before_accept",
                DisconnectCause.MISSED,
            )
        }
    }

    override fun onAbort() {
        super.onAbort()
        val wasAccepted = accepted
        Log.d(TAG, "onAbort id=$callId accepted=$wasAccepted")
        if (wasAccepted) {
            routeTerminal(
                CallkitConstants.ACTION_CALL_ENDED,
                "telecom_on_abort_after_accept",
                DisconnectCause.UNKNOWN,
            )
        } else {
            routeTerminal(
                CallkitConstants.ACTION_CALL_TIMEOUT,
                "telecom_on_abort_before_accept",
                DisconnectCause.UNKNOWN,
            )
        }
    }

    // Telecom holds this self-managed connection when another call takes over
    // the audio (e.g. the user dials or answers a cellular call). Forward the
    // transition to Dart so the app can pause its media — mirrors what iOS
    // does via CXSetHeldCallAction.
    //
    // Telecom does NOT unhold self-managed calls when the other call ends —
    // the self-managed contract is that the app resumes its own call. So on
    // hold we start a watcher that polls for the managed call's presence and
    // self-resumes once it is gone (see resumeWhenManagedCallEnds).
    override fun onHold() {
        super.onHold()
        Log.d(TAG, "onHold id=$callId")
        setOnHold()
        FlutterCallkitIncomingPlugin.sendEvent(
            CallkitConstants.ACTION_CALL_TOGGLE_HOLD,
            mapOf("id" to callId, "isOnHold" to true),
        )
        startResumeWatcher()
    }


    override fun onUnhold() {
        super.onUnhold()
        Log.d(TAG, "onUnhold id=$callId")
        resume()
    }

    private fun resume() {
        stopResumeWatcher()
        setActive()
        FlutterCallkitIncomingPlugin.sendEvent(
            CallkitConstants.ACTION_CALL_TOGGLE_HOLD,
            mapOf("id" to callId, "isOnHold" to false),
        )
    }

    // -------------------------------------------------------------------------
    // Self-resume watcher
    // -------------------------------------------------------------------------

    private val watcherHandler = Handler(Looper.getMainLooper())
    private var resumeWatcher: Runnable? = null

    private fun startResumeWatcher() {
        stopResumeWatcher()
        val watcher = object : Runnable {
            override fun run() {
                if (state != STATE_HOLDING) {
                    resumeWatcher = null
                    return
                }
                if (isManagedCallActive()) {
                    watcherHandler.postDelayed(this, RESUME_POLL_INTERVAL_MS)
                    return
                }
                Log.d(TAG, "managed call gone — self-resuming id=$callId")
                resumeWatcher = null
                resume()
            }
        }
        resumeWatcher = watcher
        // Grace delay before the first check: at the instant Telecom holds us
        // the native call may still be setting up, so an immediate poll could
        // read "no managed call" and resume prematurely.
        watcherHandler.postDelayed(watcher, RESUME_POLL_GRACE_MS)
    }

    private fun stopResumeWatcher() {
        resumeWatcher?.let { watcherHandler.removeCallbacks(it) }
        resumeWatcher = null
    }

    /**
     * Is a managed (carrier/telephony) call ringing, dialing or active?
     *
     * Primary signal: [TelecomManager.isInManagedCall] — precise, counts only
     * managed calls (never our own self-managed one), but needs the
     * READ_PHONE_STATE runtime permission. Fallback when not granted: the
     * audio mode, which telephony sets to MODE_IN_CALL (active) or
     * MODE_RINGTONE (ringing) for the lifetime of a native call.
     */
    private fun isManagedCallActive(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val telecom =
                appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            if (telecom != null) {
                try {
                    return telecom.isInManagedCall
                } catch (e: SecurityException) {
                    Log.d(TAG, "isInManagedCall needs READ_PHONE_STATE — audio-mode fallback")
                }
            }
        }
        val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        return audio.mode == AudioManager.MODE_IN_CALL ||
            audio.mode == AudioManager.MODE_RINGTONE
    }

    // -------------------------------------------------------------------------
    // App → Telecom driving helpers (invoked by the plugin's BroadcastReceiver)
    // -------------------------------------------------------------------------

    /** Mark the call as answered — user accepted via app notification. */
    fun markAccepted() {
        Log.d(TAG, "markAccepted id=$callId")
        accepted = true
        acceptRouted.compareAndSet(false, true)
        setActive()
    }

    /** Mark the call as declined/ended — user declined via app notification. */
    fun markDeclined(context: Context) {
        Log.d(TAG, "markDeclined id=$callId")
        terminalRouted.compareAndSet(false, true)
        // Do not launch the app on decline. End the self-managed Telecom call
        // immediately so declining from the notification/lock screen leaves a
        // backgrounded or terminated app closed (3.0.0 behavior).
        finishWithCause(DisconnectCause.REJECTED)
    }

    /** Mark the call as terminated — call ended (either side hung up). */
    fun markEnded() {
        Log.d(TAG, "markEnded id=$callId")
        terminalRouted.compareAndSet(false, true)
        finishWithCause(DisconnectCause.LOCAL)
    }

    /** Mark the call as missed — timeout without answer. */
    fun markMissed() {
        Log.d(TAG, "markMissed id=$callId")
        terminalRouted.compareAndSet(false, true)
        finishWithCause(DisconnectCause.MISSED)
    }

    // -------------------------------------------------------------------------
    // Telecom → app routing
    //
    // OS-driven transitions (BT headset/hearing aid keys, watch, car, cellular
    // preemption) only reach the Telecom callbacks above — upstream mutates
    // Telecom state and tells the app nothing. Re-dispatch them through the
    // plugin's standard broadcasts so they flow into the same Dart/native
    // event pipeline as our own notification buttons. The mark*() entry points
    // pre-claim the AtomicBooleans so app-driven transitions do not
    // re-broadcast themselves when Telecom's own callback follows.
    // -------------------------------------------------------------------------

    private fun routeAccept(source: String) {
        accepted = true
        if (!acceptRouted.compareAndSet(false, true)) {
            Log.d(TAG, "accept already routed id=$callId source=$source")
            return
        }
        routeToReceiver(CallkitConstants.ACTION_CALL_ACCEPT, source)
    }

    private fun routeTerminal(action: String, source: String, disconnectCause: Int) {
        if (terminalRouted.compareAndSet(false, true)) {
            routeToReceiver(action, source)
        } else {
            Log.d(TAG, "terminal already routed id=$callId source=$source")
        }
        finishWithCause(disconnectCause)
    }

    private fun routeToReceiver(action: String, source: String) {
        val data = Bundle(bundle)
        val intent = when (action) {
            CallkitConstants.ACTION_CALL_ACCEPT ->
                CallkitIncomingBroadcastReceiver.getIntentAccept(appContext, data)
            CallkitConstants.ACTION_CALL_DECLINE ->
                CallkitIncomingBroadcastReceiver.getIntentDecline(appContext, data)
            CallkitConstants.ACTION_CALL_ENDED ->
                CallkitIncomingBroadcastReceiver.getIntentEnded(appContext, data)
            CallkitConstants.ACTION_CALL_TIMEOUT ->
                CallkitIncomingBroadcastReceiver.getIntentTimeout(appContext, data)
            else -> return
        }.apply {
            putExtra(CallkitIncomingBroadcastReceiver.EXTRA_CALLKIT_EVENT_SOURCE, source)
        }
        try {
            appContext.sendBroadcast(intent)
            Log.d(TAG, "routed action=$action id=$callId source=$source")
        } catch (e: Exception) {
            Log.w(TAG, "routeToReceiver failed action=$action id=$callId: ${e.message}")
        }
    }

    private fun finishWithCause(cause: Int) {
        stopResumeWatcher()
        try {
            setDisconnected(DisconnectCause(cause))
        } catch (e: Exception) {
            Log.w(TAG, "setDisconnected failed: ${e.message}")
        }
        unregister(callId)
        try {
            destroy()
        } catch (e: Exception) {
            Log.w(TAG, "destroy failed: ${e.message}")
        }
    }
}
