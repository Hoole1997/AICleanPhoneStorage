package com.example.aicleanphonestorage.app.ad

import com.example.aicleanphonestorage.feature.filecleaner.data.CleanupFeature

/** 与需求总表同步；只描述触发来源，请求资格、频次和填充继续由 AdExt/SDK 处理。 */
internal object InterstitialPlacements {
    const val NEW_USER_START_CLEAN = "new_user_start_clean"
    const val UNINSTALL_ANYWAY = "uninstall_anyway"
    const val MALWARE_EXIT = "back_home_malware"
    const val MALWARE_SCAN = "scan_complete_virus"
    const val NOTIFICATIONS_SCAN = "scan_complete_notify"
    const val APPS_SCAN = "scan_complete_apps"
    const val NETWORK_SCAN = "scan_complete_network"
    const val NOTIFICATIONS_EXIT = "back_home_notify"
    const val APPS_EXIT = "back_home_apps"
    const val NETWORK_EXIT = "back_home_network"
    // 流量页目前没有确认操作，仅保留总表 Key，不配置或请求此广告位。
    const val NETWORK_CONFIRM = "clean_confirm_network"
    // 测网速（用户 2026-10-12 指定）：Slot 开关 Key 与 position name 相同。
    const val SPEED_TEST_EXIT = "back_home_speedtest"
    const val SPEED_TEST_SCAN = "scan_complete_speedtest"

    val homeExits: Set<String> = CleanupFeature.entries.mapNotNull(::exit).toSet() +
        setOf(NOTIFICATIONS_EXIT, APPS_EXIT, NETWORK_EXIT, MALWARE_EXIT, SPEED_TEST_EXIT)

    fun clean(feature: CleanupFeature?): String? = suffix(feature)?.let { "clean_confirm_$it" }

    /** 仅由真实扫描成功出口调用；空结果也是成功，失败/取消不调用。 */
    fun scan(feature: CleanupFeature): String = "scan_complete_${requireNotNull(suffix(feature))}"

    /** 功能页退出与完成页退出共用一个 Key；未知来源不生成总表以外的广告位。 */
    fun exit(feature: CleanupFeature?): String? = suffix(feature)?.let { "back_home_$it" }

    private fun suffix(feature: CleanupFeature?): String? = when (feature) {
        CleanupFeature.SMART_CLEAN -> "junk"
        CleanupFeature.SIMILAR_PHOTOS -> "duplicate"
        CleanupFeature.VIDEOS -> "video"
        CleanupFeature.SCREENSHOTS -> "screenshots"
        CleanupFeature.PHOTO_COMPRESS -> "photo"
        CleanupFeature.LARGE_FILES -> "large"
        CleanupFeature.UNUSED_FILES -> "unused"
        null -> null
    }
}
