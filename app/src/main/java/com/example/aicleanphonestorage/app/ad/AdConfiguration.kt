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
        // 业务在预热、展示等待及提交前检查同一份位置配置，关闭的入口可提前退出并记录原因。
        // 调试预览直接调用 SDK，允许使用线上未配置的 debug_ad_preview。
        applySlotSwitch = false,
    )
}

/** 正式业务位置须在当前渠道的配置中明确开启。 */
internal fun AdConfig.allowsBusinessPosition(position: String): Boolean = slots?.get(position) == true
