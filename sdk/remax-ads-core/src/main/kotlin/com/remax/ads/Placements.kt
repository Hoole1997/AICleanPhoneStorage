package com.remax.ads

/** Resolve business positions independently from inventory and vendor SDKs. */
internal class Placements(initial: AdConfig, val adapters: Map<Platform, AdAdapter>) {
    private var requested = initial
    // Last accepted routing for each adapter whose vendor initialization has started.
    private val bound = mutableMapOf<Platform, AdConfig>()
    var config = initial
        private set

    fun bindAccount(platform: Platform) {
        if (!platform.google) bound[platform] = requested
    }

    fun releaseFailedAccount(platform: Platform) {
        if (bound.remove(platform) != null) apply(requested)
    }

    fun apply(next: AdConfig) {
        requested = next
        val deferred = bound.filter { (platform, active) ->
            val from = active.credentials[platform] ?: Credentials()
            val to = next.credentials[platform] ?: Credentials()
            from.appId != to.appId || ((platform == Platform.TOPON || platform == Platform.MAX) && from.appKey != to.appKey)
        }
        for (platform in bound.keys - deferred.keys) bound[platform] = next
        if (deferred.isEmpty()) {
            config = next
            return
        }

        val units = next.units.filterKeys { it.platform !in deferred }.toMutableMap()
        val online = next.remoteUnitPlacements.filterTo(mutableSetOf()) { it.platform !in deferred }
        val credentials = next.credentials.toMutableMap()
        for ((platform, active) in deferred) {
            units.putAll(active.units.filterKeys { it.platform == platform })
            online.addAll(active.remoteUnitPlacements.filter { it.platform == platform })
            credentials[platform] = active.credentials[platform] ?: Credentials()
        }
        val resolver = next.resolveUnit
        val previousResolvers = deferred.mapValues { it.value.resolveUnit }.filterValues { it !== resolver }
        config = next.copy(units = units, credentials = credentials, remoteUnitPlacements = online,
            resolveUnit = if (previousResolvers.isEmpty()) resolver else { slot, platform ->
                (previousResolvers[platform] ?: resolver)(slot, platform)
            })
    }

    var blocked: Set<Platform> = emptySet()
    fun policy(unit: AdUnit): Preloading =
        if (unit.platform.google && unit.format != AdFormat.NATIVE)
            config.preload[Placement(unit.platform, unit.format)] ?: Preloading()
        else Preloading()
    fun disabled(unit: AdUnit) = unit.platform in blocked ||
        config.enabled[Placement(unit.platform, unit.format)] == false
    fun units(slot: Slot) = config.priority.distinct().filter { it in adapters }.mapNotNull { config.unit(slot, it) }
    fun slotEnabled(slot: Slot) = !config.applySlotSwitch || (config.slots?.get(slot.position) ?: config.defaultSlotEnabled)
    fun slotFields(slot: Slot): Map<String, Any> = buildMap {
        val configured = config.slots?.get(slot.position)
        put("apply_slot_switch", config.applySlotSwitch)
        put("default_slot_enabled", config.defaultSlotEnabled)
        configured?.let { put("configured_slot_enabled", it) }
        put("slot_rule", when {
            !config.applySlotSwitch -> "ignored"
            configured == null -> "default"
            else -> "configured"
        })
        put("slot_allowed", slotEnabled(slot))
    }
}
