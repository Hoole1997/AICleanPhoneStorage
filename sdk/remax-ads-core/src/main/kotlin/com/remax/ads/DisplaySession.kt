package com.remax.ads

import android.os.Handler
import android.os.Looper

internal class DisplaySession(
    private val slot: Slot, private val candidate: Candidate, selection: String, id: String,
    private val ad: ReadyAd, private val listener: ShowListener?, private val events: Events,
    private val handler: Handler, confirm: () -> Unit, release: () -> Unit,
    private val click: () -> Unit, private val cleanup: () -> Unit,
) : AdCallbacks {
    private val common = buildMap<String, Any?> {
        putAll(candidate.unit.fields()); put("session_id", id); put("position", slot.position)
        put("request_id", candidate.requestId)
        if (candidate.unit.platform.google) put("Is_Preloading", candidate.pooled)
    }
    private val choice = mapOf("selection_reason" to selection)
    private val targeting = ad.targeting.attributes()
    private var disposed = false
    private var earned = false
    private var destroyed = false
    var failure: String? = null
        private set
    private val settlement = Settlement(
        { task -> handler.postDelayed(task, 2000) }, confirm,
        { money, status ->
            val source = ad as? AdRevenueSource
            emit(Event.IMPRESSION, choice + targeting + mapOf(
                "value" to money.value,
                "currency" to money.currency,
                "revenue_status" to status,
                "ad_source_placement" to source?.sourcePlacement?.takeIf { it.isNotBlank() },
                "ad_source_id" to source?.sourceId?.takeIf { it.isNotBlank() },
            ))
            notify { onImpression(money) }
            if (disposed) destroyOnce()
        },
        { reason, code ->
            failure = reason
            release()
            emit(Event.SHOW_FAIL, choice + mapOf("reason" to reason, "sdk_error_code" to code))
            notify { onError(reason) }
        },
    )
    private fun emit(event: Event, extra: Map<String, Any?> = emptyMap()) {
        val fields = common + ("ad_source" to ad.source) + extra
        events.send(event, slot.format, if (event == Event.REWARD) fields - "Is_Preloading" else fields)
    }
    private fun notify(action: ShowListener.() -> Unit) {
        try { listener?.action() } catch (e: RuntimeException) { Diagnostics.error("show_listener_failed", e) }
    }
    private fun main(action: () -> Unit) {
        if (Looper.myLooper() == handler.looper) action() else handler.post(action)
    }
    private fun callback(name: String, amount: Money? = null) {
        Diagnostics.ad("platform_callback") {
            buildMap {
                common.forEach { (key, value) -> if (value != null) put(key, value) }
                put("callback", name)
                put("settlement_before", settlement.status)
                put("disposed", disposed)
                if (amount != null) {
                    put("value", amount.value)
                    put("currency", amount.currency)
                }
            }
        }
    }
    override fun impression() = main { callback("impression"); if (!disposed) settlement.impression() }
    override fun paid(amount: Money) = main { callback("paid", amount); settlement.paid(amount) }
    override fun failed(reason: String, code: String?) = main { settlement.fail(reason, code); dispose() }
    override fun clicked() = main { if (!disposed) { click(); emit(Event.CLICK, targeting); notify { onClick() } } }
    override fun rewarded(label: String, amount: Int) = main {
        if (!earned && failure == null) {
            earned = true
            emit(Event.REWARD, mapOf("reward_label" to label, "reward_amount" to amount))
            notify { onReward(label, amount) }
        }
    }
    override fun closed() = main {
        if (!disposed) {
            settlement.fail("closed_before_impression", null)
            emit(Event.CLOSE); dispose(); notify { onClose() }
        }
    }
    fun dispose() {
        if (disposed) return
        disposed = true
        settlement.fail("released_before_impression", null)
        cleanup()
        ad.detach()
        if (!settlement.awaitingRevenue) destroyOnce()
    }
    private fun destroyOnce() {
        if (destroyed) return
        destroyed = true
        ad.destroy()
    }
}
