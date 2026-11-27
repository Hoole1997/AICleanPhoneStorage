package com.remax.ads

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

internal class PlatformLoader(
    private val context: Context, private val routes: Placements, private val frequency: Frequency,
    private val inventory: Inventory, private val pools: Pools, private val events: Events,
    private val testDevices: TestDevices, private val changed: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val rotation = TargetingRotation()
    private val inFlight = mutableSetOf<AdUnit>()
    private val initializing = mutableMapOf<Platform, MutableSet<Demand>>()
    private val initialized = mutableSetOf<Platform>()
    private data class Demand(val slot: Slot, val platform: Platform)
    // Main-thread only. Remove before dispatch, including requests that later fail or return no fill.
    private val pending = linkedMapOf<Demand, String>()
    private val config get() = routes.config

    fun load(slot: Slot, trigger: String) {
        for (platform in config.priority.distinct().filter { it in routes.adapters }) {
            val demand = Demand(slot, platform)
            pending[demand] = trigger
            advance(demand)
        }
    }

    fun waiting(slot: Slot, since: Long, excludedPlatforms: Set<Platform>): LoadState {
        // This only inspects existing demand. A presentation observer never changes the pending queue.
        val pendingConfig = pending.keys.any {
            it.slot == slot && it.platform !in routes.blocked && it.platform !in excludedPlatforms
        }
        var waiting = pendingConfig
        for (unit in routes.units(slot)) {
            if (unit.platform in excludedPlatforms || routes.disabled(unit) || frequency.reason(unit, config) != null) continue
            if (unit in inFlight) waiting = true
            when (pools.waiting(unit, since)) {
                LoadState.WAITING_LEGACY_POOL -> return LoadState.WAITING_LEGACY_POOL
                LoadState.WAITING -> waiting = true
                else -> Unit
            }
        }
        return if (waiting) LoadState.WAITING else LoadState.UNAVAILABLE
    }

    fun configApplied() {
        for (demand in pending.keys.toList()) {
            if (demand !in pending) continue
            pending[demand] = "config_update"
            advance(demand)
        }
    }

    private fun advance(demand: Demand) {
        val trigger = pending[demand] ?: return
        val (slot, platform) = demand
        fun decision(reason: String, waiting: Boolean = false, unit: AdUnit? = null) {
            initializing[platform]?.remove(demand)
            if (!waiting) pending.remove(demand)
            Diagnostics.ad("load_decision") {
                mapOf("format" to slot.format.wire, "position" to slot.position, "trigger" to trigger,
                    "ad_platform" to platform.wire, "reason" to reason, "waiting_for_config" to waiting) +
                    unit?.fields().orEmpty() + routes.slotFields(slot)
            }
        }
        if (!routes.slotEnabled(slot)) {
            decision("slot_disabled", waiting = true)
            return
        }
        if (platform !in config.priority || platform in routes.blocked) {
            decision("platform_disabled")
            return
        }
        if (config.enabled[Placement(platform, slot.format)] == false) {
            decision("platform_disabled", waiting = true)
            return
        }
        val unit = config.unit(slot, platform)
        if (unit == null) { decision("missing_unit_id", waiting = true); return }
        val skip = frequency.reason(unit, config, loading = true) ?: when {
            inventory.peek(unit) != null -> "already_ready"
            pools.active(unit) -> "pool_active"
            unit in inFlight -> "load_in_progress"
            else -> null
        }
        if (skip != null) { decision(skip, unit = unit); return }
        val adapter = routes.adapters.getValue(platform)
        if (platform !in initialized) {
            initializing[platform]?.let { waiters ->
                waiters.add(demand)
                return
            }
            val credentials = config.credentials[platform] ?: Credentials()
            val missing = (adapter as? AdapterCredentials)?.missingCredential(credentials)
            if (missing != null) { decision(missing, waiting = true, unit = unit); return }
            initialize(adapter, credentials, demand)
            return
        }

        inFlight.add(unit)
        decision("prepare", unit = unit)
        scope.launch {
            try {
                val rule = if (platform == Platform.ADMOB) config.targeting[unit.id] else null
                val spec = LoadSpec(unit, rotation.next(unit.id, rule))
                val policy = routes.policy(unit)
                if (policy.enabled) pools.start(adapter, spec, policy.capacity, rule)
                else loadRegular(slot, adapter, spec, policy, trigger)
            } catch (e: Exception) {
                Diagnostics.error("prepare_failed", e, unit.fields())
            } finally { inFlight.remove(unit); changed() }
        }
    }

    private fun initialize(adapter: AdAdapter, credentials: Credentials, demand: Demand) {
        val platform = adapter.platform
        val waiters = mutableSetOf(demand)
        initializing[platform] = waiters
        routes.bindAccount(platform)
        scope.launch {
            val started = SystemClock.elapsedRealtime()
            Diagnostics.ad("adapter_init_start") { mapOf("ad_platform" to platform.wire) }
            try {
                if (adapter is TestDeviceAdapter) adapter.initialize(context, credentials, testDevices)
                else adapter.initialize(context, credentials)
                initialized.add(platform)
            } catch (e: Exception) {
                routes.releaseFailedAccount(platform)
                if (credentials == (config.credentials[platform] ?: Credentials())) {
                    pending.keys.removeAll(waiters)
                } else {
                    pending.keys.filterTo(waiters) { it.platform == platform }
                }
                Diagnostics.error("adapter_initialization_failed", e,
                    mapOf("ad_platform" to platform.wire, "reason" to ((e as? AdError)?.reason ?: "init_failed")))
            } finally { initializing.remove(platform) }
            if (platform in initialized) Diagnostics.ad("adapter_init_ready") {
                mapOf("ad_platform" to platform.wire, "latency_ms" to SystemClock.elapsedRealtime() - started)
            }
            waiters.toList().forEach(::advance)
            changed()
        }
    }

    private suspend fun loadRegular(slot: Slot, adapter: AdAdapter, spec: LoadSpec, policy: Preloading, trigger: String) {
        val unit = spec.unit
        val requestId = UUID.randomUUID().toString()
        val fields = buildMap<String, Any?> {
            putAll(unit.fields()); put("request_id", requestId); put("position", slot.position)
            put("load_trigger", trigger)
            if (unit.platform.google) { put("Is_Preloading", false); put("ad_buff_size", policy.capacity) }
        }
        val start = SystemClock.elapsedRealtime()
        events.send(Event.START, slot.format, fields)
        val result = try {
            Result.success(adapter.load(context, spec))
        } catch (error: Exception) {
            Result.failure(error)
        }
        val elapsed = SystemClock.elapsedRealtime() - start
        val timing = fields + mapOf("latency_ms" to elapsed, "pass_time" to ((elapsed + 999) / 1000).toInt())
        result.fold({ ad ->
            val source = ad.source
            val stale = routes.disabled(unit) || config.unit(slot, unit.platform) != unit
            if (stale) ad.destroy() else inventory.put(unit, ad, requestId)
            Diagnostics.ad("inventory_write") {
                unit.fields() + mapOf("request_id" to requestId, "result" to if (stale) "discarded_config_changed" else "stored")
            }
            events.send(Event.LOADED, slot.format, timing + ("ad_source" to source))
        }, { error ->
            val failure = error as? AdError
            events.send(Event.LOAD_FAIL, slot.format, timing + mapOf("reason" to (failure?.reason ?: "platform_error"), "sdk_error_code" to failure?.code))
        })
    }
}
