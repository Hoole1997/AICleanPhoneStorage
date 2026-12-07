package com.example.aicleanphonestorage.app.ad

import com.example.aicleanphonestorage.BuildConfig
import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Credentials
import com.remax.ads.Placement
import com.remax.ads.Platform
import com.remax.ads.SlotPolicy

/** 本地广告位沿用各渠道配置，在线覆盖与频控由 ReMax 合并。 */
internal object AdConfiguration {
    const val NATIVE_STYLE = "default"

    val base = AdConfig(
        credentials = mapOf(
            Platform.ADMOB to Credentials.forGoogle(BuildConfig.ADMOB_APPLICATION_ID),
            Platform.PANGLE to Credentials.forPangle(BuildConfig.PANGLE_APPLICATION_ID),
            Platform.TOPON to Credentials.forTopOn(BuildConfig.TOPON_APPLICATION_ID, BuildConfig.TOPON_APP_KEY),
            Platform.MAX to Credentials.forMax(BuildConfig.MAX_SDK_KEY),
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
        }.filterValues(String::isNotBlank).mapValues { listOf(it.value) },
        // ReMax 执行加载和展示门槛。空表和缺失位置沿用默认开启，显式关闭在 SDK 内生效。
        // 远程配置只合并位置表，保留这两个宿主参数。
        slotPolicy = SlotPolicy.Switch(defaultEnabled = true),
    )
}

/** 供预热选点、界面反馈和埋点使用，实际加载与展示由 ReMax 判定。 */
internal fun AdConfig.isSlotExplicitlyDisabled(position: String): Boolean =
    (slotPolicy as? SlotPolicy.Switch)?.overrides?.get(position) == false
