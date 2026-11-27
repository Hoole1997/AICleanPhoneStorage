package com.example.aicleanphonestorage.app.ad

import com.android.common.bill.BillConfig
import com.android.common.bill.BillConfig.adLoadingDialogRenderer
import com.android.common.bill.BillConfig.admob
import com.android.common.bill.BillConfig.admobFullScreenNativeRenderer
import com.android.common.bill.BillConfig.admobNativeRenderer
import com.android.common.bill.BillConfig.gam
import com.android.common.bill.BillConfig.gamFullScreenNativeRenderer
import com.android.common.bill.BillConfig.gamNativeRenderer
import com.android.common.bill.BillConfig.googleMobileAds
import com.android.common.bill.BillConfig.max
import com.android.common.bill.BillConfig.maxFullScreenNativeRenderer
import com.android.common.bill.BillConfig.maxNativeRenderer
import com.android.common.bill.BillConfig.pangle
import com.android.common.bill.BillConfig.pangleFullScreenNativeRenderer
import com.android.common.bill.BillConfig.pangleNativeRenderer
import com.android.common.bill.BillConfig.topon
import com.android.common.bill.BillConfig.toponFullScreenNativeRenderer
import com.android.common.bill.BillConfig.toponNativeRenderer
import com.android.common.bill.ads.log.AdLogger
import com.android.common.bill.ui.NativeAdStyle
import com.android.common.bill.ui.max.MaxNativeAdStyle
import com.android.common.bill.ui.pangle.PangleNativeAdStyle
import com.android.common.bill.ui.topon.ToponNativeAdStyle
import com.example.aicleanphonestorage.BuildConfig
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.app.ad.renderer.DefaultAdLoadingDialogRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultAdmobFullScreenNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultAdmobNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultGamFullScreenNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultGamNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultMaxFullScreenNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultMaxNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultPangleFullScreenNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultPangleNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultToponFullScreenNativeAdRenderer
import com.example.aicleanphonestorage.app.ad.renderer.DefaultToponNativeAdRenderer

/** 本地配置与渲染器由 SDK 初始化回调安装；云端广告 ID 的获取及覆盖由 SDK 负责。 */
internal object AdConfiguration {
    fun install() {
        // Bill AAR 以 release 构建，初始化时显式开启调试日志。
        AdLogger.setLogEnabled(true)
        // SDK 联调包没有 Firebase：使用已有本地测试 ID，避免为在线 ID 额外等待初始化。
        if (BuildConfig.BUILD_TYPE == "riskDebug") BillConfig.skipRuntimeAdIdConfig = true
        googleMobileAds = BillConfig.GoogleMobileAdsConfig(
            applicationId = BuildConfig.ADMOB_APPLICATION_ID
        )
        admob = BillConfig.AdmobConfig(
            splashId = BuildConfig.ADMOB_SPLASH_ID,
            bannerId = BuildConfig.ADMOB_BANNER_ID,
            interstitialId = BuildConfig.ADMOB_INTERSTITIAL_ID,
            nativeId = BuildConfig.ADMOB_NATIVE_ID,
            fullNativeId = BuildConfig.ADMOB_FULL_NATIVE_ID,
            rewardedId = BuildConfig.ADMOB_REWARDED_ID,
            nativeStyleStandard = NativeAdStyle(R.layout.layout_native_ad_admob, "normal"),
            nativeStyleLarge = NativeAdStyle(R.layout.layout_native_ad_admob, "card"),
        )
        gam = BillConfig.GamConfig(
            splashId = BuildConfig.GAM_SPLASH_ID,
            bannerId = BuildConfig.GAM_BANNER_ID,
            interstitialId = BuildConfig.GAM_INTERSTITIAL_ID,
            nativeId = BuildConfig.GAM_NATIVE_ID,
            fullNativeId = BuildConfig.GAM_FULL_NATIVE_ID,
            rewardedId = BuildConfig.GAM_REWARDED_ID,
            nativeStyleStandard = NativeAdStyle(R.layout.layout_native_ad_admob, "normal"),
            nativeStyleLarge = NativeAdStyle(R.layout.layout_native_ad_admob, "card"),
        )
        pangle = BillConfig.PangleConfig(
            applicationId = BuildConfig.PANGLE_APPLICATION_ID,
            splashId = BuildConfig.PANGLE_SPLASH_ID,
            bannerId = BuildConfig.PANGLE_BANNER_ID,
            interstitialId = BuildConfig.PANGLE_INTERSTITIAL_ID,
            nativeId = BuildConfig.PANGLE_NATIVE_ID,
            fullNativeId = BuildConfig.PANGLE_FULL_NATIVE_ID,
            rewardedId = BuildConfig.PANGLE_REWARDED_ID,
            nativeStyleStandard = PangleNativeAdStyle(R.layout.layout_native_ad_pangle),
            nativeStyleLarge = PangleNativeAdStyle(R.layout.layout_native_ad_pangle),
        )
        topon = BillConfig.ToponConfig(
            applicationId = BuildConfig.TOPON_APPLICATION_ID,
            appKey = BuildConfig.TOPON_APP_KEY,
            interstitialId = BuildConfig.TOPON_INTERSTITIAL_ID,
            rewardedId = BuildConfig.TOPON_REWARDED_ID,
            nativeId = BuildConfig.TOPON_NATIVE_ID,
            splashId = BuildConfig.TOPON_SPLASH_ID,
            fullNativeId = BuildConfig.TOPON_FULL_NATIVE_ID,
            bannerId = BuildConfig.TOPON_BANNER_ID,
            nativeStyleStandard = ToponNativeAdStyle(
                R.layout.layout_native_ad_topon,
                "normal",
                72
            ),
            nativeStyleLarge = ToponNativeAdStyle(
                R.layout.layout_native_ad_topon,
                "large",
                146
            ),
        )
            max = BillConfig.MaxConfig(
                sdkKey = BuildConfig.MAX_SDK_KEY,
                splashId = BuildConfig.MAX_SPLASH_ID,
                interstitialId = BuildConfig.MAX_INTERSTITIAL_ID,
                rewardedId = BuildConfig.MAX_REWARDED_ID,
                nativeId = BuildConfig.MAX_NATIVE_ID,
                fullNativeId = BuildConfig.MAX_FULL_NATIVE_ID,
                bannerId = BuildConfig.MAX_BANNER_ID,
                nativeStyleStandard = MaxNativeAdStyle(
                    R.layout.layout_native_ad_max,
                ),
                nativeStyleLarge = MaxNativeAdStyle(
                    R.layout.layout_native_ad_max_large
                )
            )
        admobNativeRenderer = DefaultAdmobNativeAdRenderer()
        admobFullScreenNativeRenderer = DefaultAdmobFullScreenNativeAdRenderer()
        gamNativeRenderer = DefaultGamNativeAdRenderer()
        gamFullScreenNativeRenderer = DefaultGamFullScreenNativeAdRenderer()
        pangleNativeRenderer = DefaultPangleNativeAdRenderer()
        pangleFullScreenNativeRenderer = DefaultPangleFullScreenNativeAdRenderer()
        toponNativeRenderer = DefaultToponNativeAdRenderer()
        toponFullScreenNativeRenderer = DefaultToponFullScreenNativeAdRenderer()
        // MAX 由 style 选择普通/大卡资源，全屏原生使用独立媒体布局；资源不跨广告平台混用。
        maxNativeRenderer = DefaultMaxNativeAdRenderer()
        maxFullScreenNativeRenderer = DefaultMaxFullScreenNativeAdRenderer()
        adLoadingDialogRenderer = DefaultAdLoadingDialogRenderer()
    }

}
