package com.remax.ads

import android.os.SystemClock

internal data class Candidate(
    val unit: AdUnit, val quote: () -> Double?, val pooled: Boolean, val requestId: String?,
    val take: () -> ReadyAd?,
) {
    private val quoted = lazy(LazyThreadSafetyMode.NONE, quote)
    val price by quoted
    fun bidFields(): Map<String, Any> = buildMap {
        putAll(unit.fields())
        put("inventory", if (pooled) "preloader" else "regular")
        requestId?.let { put("request_id", it) }
        val value = if (quoted.isInitialized()) price else null
        put("quote_status", when {
            !quoted.isInitialized() -> "not_read"
            value == null || !value.isFinite() -> "unavailable"
            else -> "available"
        })
        if (value != null && value.isFinite()) put("price", value)
    }
}
internal data class Choice(val candidate: Candidate, val reason: String)
internal fun choose(candidates: List<Candidate>): Choice {
    require(candidates.isNotEmpty())
    if (candidates.size == 1) return Choice(candidates.first(), "only_candidate")
    if (candidates.all { it.price?.isFinite() == true }) {
        val highest = candidates.maxOf { requireNotNull(it.price) }
        val best = candidates.filter { it.price == highest }
        return Choice(best.first(), if (best.size == 1) "highest_price" else "priority_fallback")
    }
    return Choice(candidates.first(), "priority_fallback")
}
internal class Inventory {
    private data class Entry(val ad: ReadyAd, val requestId: String, val expires: Long)
    private val ads = mutableMapOf<AdUnit, Entry>()
    fun put(unit: AdUnit, ad: ReadyAd, requestId: String) {
        ads.put(unit, Entry(ad, requestId, SystemClock.elapsedRealtime() + 60 * 60_000L))?.ad?.destroy()
    }
    fun peek(unit: AdUnit): Candidate? {
        val entry = ads[unit] ?: return null
        if (entry.expires <= SystemClock.elapsedRealtime() || !entry.ad.available()) {
            ads.remove(unit)?.ad?.destroy()
            Diagnostics.ad("inventory_removed") {
                unit.fields() + mapOf("request_id" to entry.requestId,
                    "reason" to if (entry.expires <= SystemClock.elapsedRealtime()) "expired" else "platform_unavailable")
            }
            return null
        }
        return Candidate(unit, { entry.ad.price }, false, entry.requestId) {
            if (ads[unit] !== entry) return@Candidate null
            ads.remove(unit)
            if (entry.ad.available() && entry.expires > SystemClock.elapsedRealtime()) entry.ad
            else { entry.ad.destroy(); null }
        }
    }
    fun prune(remove: (AdUnit) -> Boolean) {
        ads.keys.filter(remove).forEach { ads.remove(it)?.ad?.destroy() }
    }
}
