package com.example.aicleanphonestorage.app.ad

import androidx.annotation.MainThread
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime

internal object HotStartAdEligibility {
    @MainThread
    suspend fun rejection(): AdEntrySkip? {
        val ads = AdSdkInitializer.ads ?: return AdEntrySkip.SDK_UNAVAILABLE
        val slot = ads.appOpen("splash")
        // SDK 的 readiness 同时检查实际库存及当前平台/频控。无库存时只补货，不打开热启动页。
        val reason = if (slot.isReady()) {
            DeviceRiskRuntime.awaitInitialDecision()
            when {
                ads.config.isSlotExplicitlyDisabled("splash") -> AdEntrySkip.SLOT_DISABLED
                !slot.isReady() -> AdEntrySkip.HOT_START_NOT_READY
                else -> null
            }
        } else if (ads.config.isSlotExplicitlyDisabled("splash")) {
            AdEntrySkip.SLOT_DISABLED
        } else {
            slot.load()
            AdEntrySkip.HOT_START_NOT_READY
        }
        HotStartAdLog.event("eligibility_decision slot=splash ready=${reason == null}")
        return reason
    }
}
