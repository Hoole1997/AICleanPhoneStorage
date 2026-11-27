package com.remax.ads

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import java.util.UUID

/** One SDK instance per application. Call public methods on the main thread. */
class ReMax private constructor(
    private val context: Context, initial: AdConfig, sink: EventSink,
    adapters: List<AdAdapter>, private val renderers: Map<String, NativeRenderer>, testDevices: TestDevices,
) {
    companion object {
        /** Controls ReMax SDK Logcat output independently of EventSink. */
        @Volatile var logEnabled: Boolean = false
        /** Optional process-wide diagnostics. Invoked on the thread where the operation runs. */
        @Volatile var diagnosticSink: DiagnosticSink? = null
        const val VERSION = BuildConfig.REMAX_VERSION
        fun initialize(context: Context, config: AdConfig, events: EventSink,
                       renderers: Map<String, NativeRenderer> = emptyMap(),
                       adapters: List<AdAdapter> = discover(context)): ReMax =
            initialize(context, config, events, TestDevices(), renderers, adapters)

        fun initialize(context: Context, config: AdConfig, events: EventSink, testDevices: TestDevices,
                       renderers: Map<String, NativeRenderer> = emptyMap(),
                       adapters: List<AdAdapter> = discover(context)): ReMax {
            requireMain()
            require(adapters.map { it.platform }.distinct().size == adapters.size)
            return ReMax(context.applicationContext, config, events, adapters, renderers.toMap(), testDevices)
        }
        @Suppress("DEPRECATION")
        private fun discover(context: Context): List<AdAdapter> {
            val metadata = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData
            return metadata?.keySet().orEmpty().filter { metadata?.get(it) == "com.remax.ads.ADAPTER" }.map {
                Class.forName(it, true, context.classLoader).asSubclass(AdAdapter::class.java).getDeclaredConstructor().newInstance()
            }
        }
        @Suppress("DEPRECATION")
        private fun hostGoogleAppId(context: Context, config: AdConfig): String {
            val key = "com.google.android.gms.ads.APPLICATION_ID"
            val metadata = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData
            val manifestId = when (val value = metadata?.get(key)) {
                is String -> value
                is Int -> context.resources.getString(value)
                else -> null
            }
            val id = listOf(manifestId, config.credentials[Platform.ADMOB]?.appId, config.credentials[Platform.GAM]?.appId)
                .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
            if (id == null) {
                Diagnostics.ad("adapter_initialization_failed") { mapOf("reason" to "missing_host_google_app_id", "manifest_key" to key) }
                throw IllegalArgumentException("Missing host Google App ID for AdMob/GAM. Set $key in AndroidManifest.xml or supply AdConfig.credentials.")
            }
            return id
        }

        private fun requireMain() = check(Looper.myLooper() == Looper.getMainLooper()) { "Call ReMax on the main thread" }
    }
    private val googleAppId = if (adapters.any { it.platform.google }) hostGoogleAppId(context, initial) else null

    private fun withHostIdentity(config: AdConfig): AdConfig {
        val id = googleAppId ?: return config
        val google = Credentials(appId = id)
        return config.copy(credentials = config.credentials + mapOf(Platform.ADMOB to google, Platform.GAM to google))
    }

    private val routes = Placements(withHostIdentity(initial), adapters.associateBy { it.platform })
    val config: AdConfig get() = routes.config
    private val handler = Handler(Looper.getMainLooper())
    private val events = Events(sink)
    private val inventory = Inventory()
    private val loadCallbacks = LoadCallbacks(handler)
    private val showReadinessCallbacks = LoadCallbacks(handler)
    private val pools = Pools(events, ::main, { handler.post(it) }, ::inventoryChanged)
    private val frequency = Frequency(context.getSharedPreferences("remax.frequency", Context.MODE_PRIVATE))
    private val loader = PlatformLoader(context, routes, frequency, inventory, pools, events, testDevices, ::inventoryChanged)
    private val nativeSessions = mutableMapOf<ViewGroup, () -> Unit>()
    private fun main(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else handler.post(action)
    }
    private fun inventoryChanged() {
        loadCallbacks.changed()
        showReadinessCallbacks.changed()
    }
    fun applyConfig(value: AdConfig) {
        requireMain()
        val old = config
        routes.apply(withHostIdentity(value))
        val active = config
        fun stale(unit: AdUnit): Boolean {
            val key = Placement(unit.platform, unit.format)
            return (key in active.remoteUnitPlacements || old.units[key] == unit.id) && active.units[key] != unit.id
        }
        inventory.prune(::stale)
        pools.prune { unit, _, _ -> stale(unit) }
        prune()
        loader.configApplied()
        inventoryChanged()
    }
    fun blockPlatforms(platforms: Set<Platform>) { requireMain(); routes.blocked = platforms.toSet(); prune(); inventoryChanged() }
    fun targetingConfigResult(result: String, errorCode: String) {
        requireMain()
        events.send(Event.TARGETING, null, mapOf("result" to result, "error_code" to errorCode))
    }
    private fun prune() {
        inventory.prune { config.enabled[Placement(it.platform, it.format)] == false }
        pools.prune { unit, size, rule ->
            routes.disabled(unit) || !routes.policy(unit).enabled || routes.policy(unit).capacity != size ||
                (unit.platform == Platform.ADMOB && rule != config.targeting[unit.id]) || frequency.reason(unit, config, loading = true) != null
        }
    }
    fun interstitial(position: String) = AdSlot(this, Slot(AdFormat.INTERSTITIAL, position))
    fun appOpen(position: String) = AdSlot(this, Slot(AdFormat.OPEN, position))
    fun rewarded(position: String) = AdSlot(this, Slot(AdFormat.REWARDED, position))
    fun native(position: String) = AdSlot(this, Slot(AdFormat.NATIVE, position))
    fun release(container: ViewGroup) { requireMain(); nativeSessions.remove(container)?.invoke() }

    private fun deniedEverywhere(units: List<AdUnit>, excludedPlatforms: Set<Platform>): Boolean {
        val usable = units.filterNot { it.platform in excludedPlatforms || routes.disabled(it) }
        return usable.isNotEmpty() && usable.all { frequency.reason(it, config) != null }
    }
    private fun candidates(units: List<AdUnit>) = units.mapNotNull {
        inventory.peek(it) ?: pools.candidate(it)
    }
    private fun eligible(candidate: Candidate) = !routes.disabled(candidate.unit) && frequency.reason(candidate.unit, config) == null
    internal fun ready(slot: Slot): Boolean = readyForShow(slot, emptySet())

    internal fun readyForShow(slot: Slot, excludedPlatforms: Set<Platform>): Boolean {
        requireMain()
        return routes.slotEnabled(slot) && candidates(routes.units(slot).filterNot {
            it.platform in excludedPlatforms
        }).any(::eligible)
    }
    private fun loadState(slot: Slot, since: Long, excludedPlatforms: Set<Platform>): LoadState =
        if (readyForShow(slot, excludedPlatforms)) LoadState.READY else loader.waiting(slot, since, excludedPlatforms)

    internal fun observeReadyForShow(slot: Slot, excludedPlatforms: Set<Platform>, listener: LoadListener): LoadSubscription {
        requireMain()
        val exclusions = excludedPlatforms.toSet()
        return showReadinessCallbacks.register(pools.version, listener) { since -> loadState(slot, since, exclusions) }
    }

    internal fun load(slot: Slot, listener: LoadListener): LoadSubscription {
        requireMain()
        val subscription = loadCallbacks.register(pools.version, listener) { since -> loadState(slot, since, emptySet()) }
        try {
            loader.load(slot, "warmup")
        } catch (e: Exception) {
            subscription.cancel()
            throw e
        }
        return subscription
    }
    internal fun load(slot: Slot, trigger: String = "warmup") {
        requireMain()
        loader.load(slot, trigger)
    }
    internal fun show(slot: Slot, activity: Activity, container: ViewGroup?, style: String?, listener: ShowListener?): ShowResult =
        show(slot, activity, container, style, emptySet(), listener)

    internal fun show(
        slot: Slot,
        activity: Activity,
        container: ViewGroup?,
        style: String?,
        excludedPlatforms: Set<Platform>,
        listener: ShowListener?,
    ): ShowResult {
        requireMain()
        val exclusions = excludedPlatforms.toSet()
        val id = UUID.randomUUID().toString()
        val fields = mapOf("position" to slot.position, "session_id" to id)
        val units = routes.units(slot)
        val ready = candidates(units)
        // Filter before taking inventory. This per-show set never reaches the loader or the pool policy.
        val allowed = if (routes.slotEnabled(slot)) ready.filter {
            it.unit.platform !in exclusions && eligible(it)
        } else emptyList()
        val options = allowed.toMutableList()
        val rejection = when {
            !routes.slotEnabled(slot) -> "slot_disabled"
            activity.isFinishing || activity.isDestroyed -> "activity_unavailable"
            slot.format == AdFormat.NATIVE && container == null -> "container_required"
            style != null && style !in renderers -> "unknown_native_style"
            units.isNotEmpty() && units.all { platformBlocked(it.platform, exclusions) } -> "platform_blocked"
            options.isEmpty() && deniedEverywhere(units, exclusions) -> "frequency_capped"
            options.isEmpty() && ready.any { !platformBlocked(it.unit.platform, exclusions) && frequency.reason(it.unit, config) != null } -> "frequency_capped"
            options.isEmpty() && ready.isNotEmpty() && ready.all { platformBlocked(it.unit.platform, exclusions) } -> "platform_blocked"
            else -> null
        }
        // Claim before dispatching to a host sink, which may synchronously call show again.
        var selected: Choice? = null
        var ad: ReadyAd? = null
        while (rejection == null && options.isNotEmpty() && ad == null) {
            selected = choose(options)
            options.remove(selected.candidate)
            ad = selected.candidate.take()
        }
        val reservation = if (ad != null) frequency.reserve(selected!!.candidate.unit) else null
        Diagnostics.ad("show_decision") {
            val winner = selected?.takeIf { ad != null }
            buildMap {
                putAll(fields)
                put("ad_format", slot.format.wire)
                putAll(routes.slotFields(slot))
                put("configured_units", units.map { it.fields() })
                put("candidates", ready.map { candidate ->
                    candidate.bidFields() + ("eligibility" to when {
                        !routes.slotEnabled(slot) -> "slot_disabled"
                        candidate in allowed -> "eligible"
                        candidate.unit.platform in exclusions -> "presentation_excluded"
                        routes.disabled(candidate.unit) -> "platform_disabled"
                        else -> "frequency_capped"
                    })
                })
                put("winner", winner?.candidate?.unit?.platform?.wire.orEmpty())
                put("reason", winner?.reason ?: rejection ?: "no_inventory")
            }
        }
        events.send(Event.POSITION, slot.format, fields + mapOf("ready_platform_count" to ready.size, "eligible_platform_count" to allowed.size))
        if (ad == null || selected == null || reservation == null) {
            val reason = rejection ?: "no_inventory"
            events.send(Event.SHOW_FAIL, slot.format, fields + ("reason" to reason))
            runCatching { listener?.onError(reason) }.onFailure { Diagnostics.error("show_listener_failed", it) }
            return if (rejection == null) ShowResult.NoInventory else ShowResult.Rejected(reason)
        }
        val candidate = selected.candidate
        lateinit var session: DisplaySession
        lateinit var unregister: () -> Unit
        session = DisplaySession(slot, candidate, selected.reason, id, ad, listener, events, handler,
            confirm = { frequency.confirm(reservation); prune() }, release = { frequency.release(reservation) },
            click = { frequency.click(candidate.unit); prune() },
            cleanup = { unregister() })
        val dispose = session::dispose
        val detach = whenDestroyed(activity, dispose)
        unregister = {
            detach()
            if (container != null) nativeSessions.remove(container, dispose)
        }
        if (container != null && slot.format == AdFormat.NATIVE) {
            release(container)
            nativeSessions[container] = dispose
        }
        try {
            ad.present(Presentation(activity, container, renderers[style] ?: NativeRenderer.Default), session)
        } catch (e: Exception) {
            session.failed("platform_show_error", (e as? AdError)?.code)
        }
        handler.post { load(slot, "refill") }
        return session.failure?.let { ShowResult.Rejected(it) } ?: ShowResult.Submitted(id)
    }

    private fun platformBlocked(platform: Platform, excludedPlatforms: Set<Platform>): Boolean =
        platform in routes.blocked || platform in excludedPlatforms
}
class AdSlot internal constructor(private val sdk: ReMax, private val slot: Slot) {
    fun load() = sdk.load(slot)
    fun load(listener: LoadListener): LoadSubscription = sdk.load(slot, listener)
    fun isReady() = sdk.ready(slot)
    fun show(activity: Activity, listener: ShowListener? = null) = sdk.show(slot, activity, null, null, listener)
    fun show(activity: Activity, container: ViewGroup, style: String? = null, listener: ShowListener? = null) =
        sdk.show(slot, activity, container, style, listener)

    /** Checks stock currently eligible for presentation without applying a load policy. */
    fun isReadyForShow(excludedPlatforms: Set<Platform>): Boolean = sdk.readyForShow(slot, excludedPlatforms)

    /**
     * Reports eligible inventory or `no_inventory` once. Start any needed load separately in the
     * same main-thread turn so its pending demand can satisfy this observation.
     */
    fun observeReadyForShow(excludedPlatforms: Set<Platform>, listener: LoadListener): LoadSubscription =
        sdk.observeReadyForShow(slot, excludedPlatforms, listener)

    fun show(activity: Activity, excludedPlatforms: Set<Platform>, listener: ShowListener? = null): ShowResult =
        sdk.show(slot, activity, null, null, excludedPlatforms, listener)

    fun show(
        activity: Activity,
        container: ViewGroup,
        style: String?,
        excludedPlatforms: Set<Platform>,
        listener: ShowListener? = null,
    ): ShowResult = sdk.show(slot, activity, container, style, excludedPlatforms, listener)
}
