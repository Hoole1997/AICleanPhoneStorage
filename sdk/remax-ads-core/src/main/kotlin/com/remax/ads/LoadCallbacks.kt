package com.remax.ads

import android.os.Handler
import android.os.Looper

/** One main-thread notification for this request or observation. Ready inventory is shared across callers. */
fun interface LoadListener {
    fun onReady()
    fun onError(reason: String) {}
}

/** Stop waiting for the notification. The shared platform loads continue. Call on the main thread. */
fun interface LoadSubscription {
    fun cancel()
}

internal enum class LoadState { READY, WAITING, WAITING_LEGACY_POOL, UNAVAILABLE }

internal class LoadCallbacks(private val handler: Handler) {
    private data class Watch(
        val poolVersion: Long,
        val listener: LoadListener,
        val state: (Long) -> LoadState,
    )
    private val watches = mutableMapOf<Long, Watch>()
    private var nextId = 0L
    private var scheduled = false
    private val dispatch = Runnable { dispatch() }

    fun register(poolVersion: Long, listener: LoadListener, state: (Long) -> LoadState): LoadSubscription {
        val id = ++nextId
        watches[id] = Watch(poolVersion, listener, state)
        changed()
        return LoadSubscription {
            check(Looper.myLooper() == handler.looper) { "Cancel on the main thread" }
            watches.remove(id)
        }
    }

    fun changed() {
        if (watches.isEmpty() || scheduled) return
        scheduled = true
        handler.removeCallbacks(dispatch)
        handler.post(dispatch)
    }

    private fun dispatch() {
        scheduled = false
        var poll = false
        for (id in watches.keys.toList()) {
            val watch = watches[id] ?: continue
            val result = try {
                watch.state(watch.poolVersion)
            } catch (e: RuntimeException) {
                Diagnostics.error("load_state_failed", e)
                LoadState.UNAVAILABLE
            }
            when (result) {
                LoadState.WAITING -> continue
                LoadState.WAITING_LEGACY_POOL -> { poll = true; continue }
                else -> Unit
            }
            if (watches.remove(id) !== watch) continue
            try {
                if (result == LoadState.READY) watch.listener.onReady() else watch.listener.onError("no_inventory")
            } catch (e: RuntimeException) {
                Diagnostics.error("load_listener_failed", e)
            }
        }
        // Only legacy third-party pools lack a readiness signal.
        if (poll && !scheduled && watches.isNotEmpty()) handler.postDelayed(dispatch, 250)
    }
}
