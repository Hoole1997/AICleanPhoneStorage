package com.remax.ads

/** Access on the main thread. Evidence of an impression wins immediately, including paid-first callbacks. */
internal class Settlement(
    private val delayRevenue: ((() -> Unit) -> Unit),
    private val confirm: () -> Unit,
    private val send: (Money, String) -> Unit,
    private val reject: (String, String?) -> Unit,
) {
    private var seen = false
    private var terminal = false
    val status: String get() = when {
        terminal -> "finished"
        seen -> "waiting_for_revenue"
        else -> "waiting_for_impression"
    }
    val awaitingRevenue: Boolean get() = seen && !terminal
    fun impression() {
        if (seen || terminal) return
        seen = true
        confirm()
        delayRevenue { settle(Money(0.0, ""), "timeout_zero") }
    }
    fun paid(value: Money) {
        if (terminal) return
        if (!seen) { seen = true; confirm() }
        settle(value, "reported")
    }
    fun fail(reason: String, code: String?) {
        if (terminal || seen) return
        terminal = true
        reject(reason, code)
    }
    private fun settle(value: Money, status: String) {
        if (terminal) return
        terminal = true
        send(value, status)
    }
}
