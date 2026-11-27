package com.example.aicleanphonestorage.app.ad

import android.content.Context
import androidx.annotation.MainThread
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime

internal object HotStartAdEligibility {
    @MainThread
    suspend fun allowed(context: Context): Boolean {
        if (!ReMaxConsent.canRequestAds(context) || !isAdSlotEnabled("splash")) return false
        val ads = AdSdkInitializer.ads ?: return false
        val slot = ads.appOpen("splash")
        // SDK 的 readiness 同时检查实际库存及当前平台/频控。无库存时只补货，不打开热启动页。
        val ready = if (slot.isReady()) {
            DeviceRiskRuntime.awaitInitialDecision()
            ReMaxConsent.canRequestAds(context) && isAdSlotEnabled("splash") &&
                slot.isReadyForShow(DeviceRiskRuntime.blockedPlatforms.value)
        } else {
            slot.load()
            false
        }
        HotStartAdLog.event("eligibility_decision slot=splash ready=$ready")
        return ready
    }
}
