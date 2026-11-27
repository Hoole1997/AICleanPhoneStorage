package com.example.aicleanphonestorage.app.ad

import com.example.aicleanphonestorage.BuildConfig
import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Credentials
import com.remax.ads.Placement
import com.remax.ads.Platform

/** 本地广告位沿用各渠道配置，在线覆盖与频控由 ReMax 合并。 */
internal object AdConfiguration {
    const val NATIVE_STYLE = "default"

    val base = AdConfig(
        credentials = mapOf(
            Platform.ADMOB to Credentials(appId = BuildConfig.ADMOB_APPLICATION_ID),
            Platform.PANGLE to Credentials(appId = BuildConfig.PANGLE_APPLICATION_ID),
            Platform.TOPON to Credentials(BuildConfig.TOPON_APPLICATION_ID, BuildConfig.TOPON_APP_KEY),
            Platform.MAX to Credentials(appKey = BuildConfig.MAX_SDK_KEY),
        ),
        units = buildMap {
            fun platform(platform: Platform, open: String, interstitial: String, native: String, rewarded: String) {
                put(Placement(platform, AdFormat.OPEN), open)
                put(Placement(platform, AdFormat.INTERSTITIAL), interstitial)
                put(Placement(platform, AdFormat.NATIVE), native)
                put(Placement(platform, AdFormat.REWARDED), rewarded)
            }
            platform(Platform.ADMOB, BuildConfig.ADMOB_SPLASH_ID, BuildConfig.ADMOB_INTERSTITIAL_ID,
                BuildConfig.ADMOB_NATIVE_ID, BuildConfig.ADMOB_REWARDED_ID)
            platform(Platform.GAM, BuildConfig.GAM_SPLASH_ID, BuildConfig.GAM_INTERSTITIAL_ID,
                BuildConfig.GAM_NATIVE_ID, BuildConfig.GAM_REWARDED_ID)
            platform(Platform.PANGLE, BuildConfig.PANGLE_SPLASH_ID, BuildConfig.PANGLE_INTERSTITIAL_ID,
                BuildConfig.PANGLE_NATIVE_ID, BuildConfig.PANGLE_REWARDED_ID)
            platform(Platform.TOPON, BuildConfig.TOPON_SPLASH_ID, BuildConfig.TOPON_INTERSTITIAL_ID,
                BuildConfig.TOPON_NATIVE_ID, BuildConfig.TOPON_REWARDED_ID)
            platform(Platform.MAX, BuildConfig.MAX_SPLASH_ID, BuildConfig.MAX_INTERSTITIAL_ID,
                BuildConfig.MAX_NATIVE_ID, BuildConfig.MAX_REWARDED_ID)
        }.filterValues(String::isNotBlank),
        // Slot 开关只由业务 isAdSlotEnabled 判断（AdExt.kt），SDK 内置门槛保持关闭，不要改为 true。
        // 两者读取同一份 ad_slot_switch（config.slots），未配置的位置在业务侧视为关闭。
        // 1. 关闭的位置须在业务侧提前退出：SDK 门槛会让 load 挂起等待配置，
        //    展示等待要到 5 秒超时才结束，插屏期间还会先显示加载弹窗。
        // 2. 调试预览使用固定位置 debug_ad_preview，不在线上开关中，需绕过 SDK 门槛。
        // config-remote 合并线上配置时保留此值，线上无法重新打开 SDK 门槛。
        applySlotSwitch = false,
    )
}
