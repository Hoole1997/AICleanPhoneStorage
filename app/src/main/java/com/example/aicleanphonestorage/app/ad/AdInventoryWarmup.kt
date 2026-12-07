package com.example.aicleanphonestorage.app.ad

import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Placement
import com.remax.ads.SlotPolicy

/** 主线程使用。当前项目按平台和广告类型共用单元 ID，仅在出现新的可用单元时重新预热对应类型。 */
internal class AdInventoryWarmup {
    private val requestedUnits = mutableMapOf<AdFormat, Map<Placement, List<String>>>()

    /** 归因渠道切换时清空已记录的预热集合，让放宽频控或调整点位后的格式重新评估补拉（已有库存由 SDK 幂等跳过）。 */
    fun reset() {
        requestedUnits.clear()
    }

    fun request(config: AdConfig, load: (AdFormat, String) -> Boolean): Set<AdFormat> {
        val submitted = mutableSetOf<AdFormat>()
        val switch = config.slotPolicy as? SlotPolicy.Switch
        val enabledPositions = switch?.overrides.orEmpty().filterValues { it }.keys
        val allowUnconfigured = switch == null || switch.defaultEnabled

        // 未配置时用已接入的业务点位启动共享库存，明确关闭的点位不登记预热。
        fun defaultPosition(positions: Iterable<String>): String? =
            if (allowUnconfigured) positions.firstOrNull { !config.isSlotExplicitlyDisabled(it) } else null

        fun submit(format: AdFormat, position: String?) {
            if (position == null) {
                requestedUnits.remove(format)
                return
            }
            val units = config.priority.distinct().mapNotNull { platform ->
                val placement = Placement(platform, format)
                if (config.enabled[placement] == false) return@mapNotNull null
                // alpha04 支持多条 AdMob ID，追加备用 ID 也是库存变化。
                config.configuredIds(placement).takeIf { it.isNotEmpty() }?.let { placement to it }
            }.toMap()
            if (units.isEmpty()) {
                requestedUnits.remove(format)
                return
            }
            val previous = requestedUnits[format].orEmpty()
            if (units.any { (placement, ids) -> ids.any { it !in previous[placement].orEmpty() } }) {
                if (!load(format, position)) return
                submitted += format
            }
            requestedUnits[format] = units
        }

        submit(AdFormat.OPEN, "splash".takeIf(enabledPositions::contains) ?: defaultPosition(listOf("splash")))
        submit(AdFormat.NATIVE, enabledPositions.firstOrNull { it == NativeAdPlacements.HOME }
            ?: enabledPositions.firstOrNull {
                it == NativeAdPlacements.SCAN_DIALOG || it.startsWith("native_feature_") || it.startsWith("native_result_")
            }
            ?: defaultPosition(listOf(NativeAdPlacements.HOME, NativeAdPlacements.SCAN_DIALOG)))
        submit(AdFormat.INTERSTITIAL, enabledPositions.firstOrNull(::isInterstitialPosition)
            ?: defaultPosition(defaultInterstitialPositions))
        // 激励暂无业务入口。线上显式启用对应位置且有单元 ID 时，可以预热其共享库存。
        submit(AdFormat.REWARDED, enabledPositions.firstOrNull { it == "rewarded" || it.startsWith("rewarded_") })
        return submitted
    }

    private companion object {
        val defaultInterstitialPositions = listOf(
            InterstitialPlacements.NETWORK_SCAN,
            InterstitialPlacements.NEW_USER_START_CLEAN,
            InterstitialPlacements.UNINSTALL_ANYWAY,
        ) + InterstitialPlacements.homeExits
    }

    private fun isInterstitialPosition(position: String): Boolean =
        position == InterstitialPlacements.NEW_USER_START_CLEAN ||
            position == InterstitialPlacements.UNINSTALL_ANYWAY ||
            position in InterstitialPlacements.homeExits ||
            position.startsWith("scan_complete_") ||
            (position.startsWith("clean_confirm_") && position != InterstitialPlacements.NETWORK_CONFIRM)
}
