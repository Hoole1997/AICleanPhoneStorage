package com.example.aicleanphonestorage.app.ad

import com.remax.ads.AdConfig
import com.remax.ads.AdFormat

/** 主线程使用。当前项目按平台和广告类型共用单元 ID，每种类型只提交一次预请求。 */
internal class AdInventoryWarmup {
    private val requested = mutableSetOf<AdFormat>()

    fun request(config: AdConfig, load: (AdFormat, String) -> Unit): Set<AdFormat> {
        val submitted = mutableSetOf<AdFormat>()
        val slots = config.slots.orEmpty()
        val enabledPositions = slots.filterValues { it }.keys
        val configuredFormats = config.units.asSequence()
            .filter { (placement, id) -> id.isNotBlank() && config.enabled[placement] != false }
            .map { (placement, _) -> placement.format }
            .toSet()

        fun submit(format: AdFormat, position: String?) {
            if (position == null || format !in configuredFormats || !requested.add(format)) return
            load(format, position)
            submitted += format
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
