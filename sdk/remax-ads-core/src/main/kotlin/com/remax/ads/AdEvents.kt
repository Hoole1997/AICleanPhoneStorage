package com.remax.ads


enum class Event(val wire: String) {
    POSITION("ad_position"), IMPRESSION("ad_impression"), SHOW_FAIL("ad_show_fail"),
    START("ad_start_load"), LOADED("ad_loaded"), LOAD_FAIL("ad_load_fail"),
    CLICK("ad_click"), CLOSE("ad_close"), REWARD("ad_reward_earned"),
    POOL_START("ad_preloading_start"), POOL_STOP("ad_preloading_stop"),
    EXHAUSTED("ad_cache_exhausted"), CAPACITY("ad_cache_buffer_size_set"), TARGETING("ad_targeting_config_fetch")
}
fun interface EventSink { fun record(name: String, attributes: Map<String, Any>) }
internal class Events(private val sink: EventSink) {
    fun send(event: Event, format: AdFormat?, values: Map<String, Any?>) {
        val fields = buildMap<String, Any> {
            put("remax_sdk_version", ReMax.VERSION)
            format?.let { put("ad_format", it.wire) }
            values.forEach { (key, value) -> if (value != null) put(key, value) }
        }
        try { sink.record(event.wire, fields) }
        catch (e: RuntimeException) { Diagnostics.error("event_sink_failed", e, mapOf("event" to event.wire)) }
        Diagnostics.ad(event.wire) { fields.mapValues { (_, value) -> if (value is List<*>) value.toList() else value } }
    }
}
internal fun AdUnit.fields() = mapOf("ad_platform" to platform.wire, "ad_unit_name" to id)
sealed interface ShowResult {
    data class Submitted(val sessionId: String) : ShowResult
    data object NoInventory : ShowResult
    data class Rejected(val reason: String) : ShowResult
}
interface ShowListener {
    fun onImpression(value: Money) {}
    fun onError(reason: String) {}
    fun onClick() {}
    fun onClose() {}
    fun onReward(label: String, amount: Int) {}
}
