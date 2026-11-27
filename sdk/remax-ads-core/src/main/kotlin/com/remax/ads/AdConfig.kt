package com.remax.ads

enum class Platform(val wire: String) { ADMOB("Admob"), GAM("GAM"), PANGLE("Pangle"), TOPON("TopOn"), MAX("MAX");
    val google: Boolean get() = this == ADMOB || this == GAM
}
enum class AdFormat(val wire: String) { OPEN("Splash"), INTERSTITIAL("Interstitial"), REWARDED("Rewarded"), NATIVE("Native") }
data class Slot(val format: AdFormat, val position: String)
data class Placement(val platform: Platform, val format: AdFormat)
data class AdUnit(val platform: Platform, val format: AdFormat, val id: String)
data class Credentials(val appId: String = "", val appKey: String = "")
data class Limit(val shows: Int = Int.MAX_VALUE, val clicks: Int = Int.MAX_VALUE, val intervalSeconds: Long = 0)
data class Preloading(val enabled: Boolean = false, val capacity: Int = 1) {
    init { require(capacity >= 1) }
}
data class AdConfig(
    val credentials: Map<Platform, Credentials> = emptyMap(),
    val units: Map<Placement, String> = emptyMap(),
    val resolveUnit: (Slot, Platform) -> String? = { _, _ -> null },
    val priority: List<Platform> = Platform.entries,
    val slots: Map<String, Boolean>? = null,
    val enabled: Map<Placement, Boolean> = emptyMap(),
    val totals: Map<AdFormat, Limit> = emptyMap(),
    val limits: Map<Placement, Limit> = emptyMap(),
    val preload: Map<Placement, Preloading> = emptyMap(),
    val targeting: Map<String, TargetingRule> = emptyMap(),
    val applySlotSwitch: Boolean = true,
    val defaultSlotEnabled: Boolean = true,
    /** Placements with an online unit ID in [units], taking precedence over the host resolver. */
    val remoteUnitPlacements: Set<Placement> = emptySet(),
) {
    internal fun unit(slot: Slot, platform: Platform): AdUnit? {
        val placement = Placement(platform, slot.format)
        if (enabled[placement] == false) return null
        val id = if (placement in remoteUnitPlacements) units[placement] else resolveUnit(slot, platform) ?: units[placement]
        return id?.takeIf { it.isNotBlank() }?.let { AdUnit(platform, slot.format, it) }
    }
}
data class KeywordGroup(val id: String, val keywords: List<String>)
data class TargetingRule(val groups: List<KeywordGroup>, val contentUrl: String, val neighbors: List<String>)
data class Targeting(val group: KeywordGroup? = null, val contentUrl: String = "", val neighbors: List<String> = emptyList()) {
    fun attributes(): Map<String, Any> = if (group == null && contentUrl.isEmpty() && neighbors.isEmpty()) emptyMap() else mapOf(
        "keyword_group_id" to group?.id.orEmpty(), "keyword_list" to group?.keywords.orEmpty(),
        "content_url" to contentUrl, "neighboring_content_urls" to neighbors,
    )
}
internal class TargetingRotation {
    private data class Cursor(val rule: TargetingRule, var next: Int)
    private val cursors = mutableMapOf<String, Cursor>()
    fun next(id: String, rule: TargetingRule?): Targeting {
        if (rule == null) { cursors.remove(id); return Targeting() }
        val cursor = cursors[id]?.takeIf { it.rule == rule } ?: Cursor(rule, 0).also { cursors[id] = it }
        val group = rule.groups.getOrNull(cursor.next)
        if (group != null) cursor.next = (cursor.next + 1) % rule.groups.size
        return Targeting(group, rule.contentUrl, rule.neighbors)
    }
}
