package com.example.aicleanphonestorage.app.ad

import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Placement

/** 主线程使用。当前项目按平台和广告类型共用单元 ID，仅在出现新的可用单元时重新预热对应类型。 */
internal class AdInventoryWarmup {
    private val requestedUnits = mutableMapOf<AdFormat, Map<Placement, String>>()

    fun request(config: AdConfig, load: (AdFormat, String) -> Boolean): Set<AdFormat> {
        val submitted = mutableSetOf<AdFormat>()
        val slots = config.slots.orEmpty()
        val enabledPositions = slots.filterValues { it }.keys
        val enabledUnits = config.units.filter { (placement, id) ->
            id.isNotBlank() && placement.platform in config.priority && config.enabled[placement] != false
        }

        fun submit(format: AdFormat, position: String?) {
            val units = enabledUnits.filterKeys { it.format == format }
            if (position == null || units.isEmpty()) {
                requestedUnits.remove(format)
                return
            }
            val previous = requestedUnits[format].orEmpty()
            if (units.any { (placement, id) -> previous[placement] != id }) {
                if (!load(format, position)) return
                submitted += format
            }
            requestedUnits[format] = units
        }

        submit(AdFormat.OPEN, "splash".takeIf(enabledPositions::contains))
        submit(AdFormat.NATIVE, enabledPositions.firstOrNull { it == NativeAdPlacements.HOME }
            ?: enabledPositions.firstOrNull {
                it == NativeAdPlacements.SCAN_DIALOG || it.startsWith("native_feature_") || it.startsWith("native_result_")
            })
        submit(AdFormat.INTERSTITIAL, enabledPositions.firstOrNull(::isInterstitialPosition))
        // 激励暂无业务入口。线上显式启用对应位置且有单元 ID 时，可以预热其共享库存。
        submit(AdFormat.REWARDED, enabledPositions.firstOrNull { it == "rewarded" || it.startsWith("rewarded_") })
        return submitted
    }

    private fun isInterstitialPosition(position: String): Boolean =
        position == InterstitialPlacements.NEW_USER_START_CLEAN ||
            position == InterstitialPlacements.UNINSTALL_ANYWAY ||
            position in InterstitialPlacements.homeExits ||
            position.startsWith("scan_complete_") ||
            (position.startsWith("clean_confirm_") && position != InterstitialPlacements.NETWORK_CONFIRM)
}
