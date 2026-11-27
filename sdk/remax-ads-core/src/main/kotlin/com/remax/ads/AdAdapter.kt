package com.remax.ads

import android.app.Activity
import android.content.Context
import android.view.ViewGroup

data class Money(val value: Double, val currency: String)
class AdError(val reason: String, val code: String? = null) : Exception(reason)
data class LoadSpec(val unit: AdUnit, val targeting: Targeting)
data class Presentation(val activity: Activity, val container: ViewGroup?, val renderer: NativeRenderer)
interface AdCallbacks {
    fun impression()
    fun paid(amount: Money)
    fun failed(reason: String, code: String? = null)
    fun clicked()
    fun closed()
    fun rewarded(label: String, amount: Int)
}
interface ReadyAd {
    val source: String? get() = null
    /** Comparable, normalized USD eCPM. Unknown remains null. */
    val price: Double? get() = null
    val targeting: Targeting get() = Targeting()
    fun available(): Boolean = true
    fun present(target: Presentation, callbacks: AdCallbacks)
    fun detach() {}
    fun destroy() {}
}
/** Optional downstream identifiers of the displayed ad, read when its impression settles. */
interface AdRevenueSource {
    val sourcePlacement: String?
    val sourceId: String?
}
interface ManagedPool {
    fun ready(): Boolean
    val price: Double? get() = null
    fun take(): ReadyAd?
    fun stop()
}
/** Pool adapters can signal the result of individual preloads without consuming an ad. */
interface ObservablePoolAdapter {
    fun openPool(spec: LoadSpec, capacity: Int, onExhausted: () -> Unit, onLoadResult: (Boolean) -> Unit): ManagedPool?
}

/** Optional preflight for adapters that require application credentials before initialization. */
interface AdapterCredentials {
    fun missingCredential(credentials: Credentials): String?
}

interface AdAdapter {
    val platform: Platform
    suspend fun initialize(context: Context, credentials: Credentials)
    suspend fun load(context: Context, spec: LoadSpec): ReadyAd
    fun openPool(spec: LoadSpec, capacity: Int, onExhausted: () -> Unit): ManagedPool? = null
}
