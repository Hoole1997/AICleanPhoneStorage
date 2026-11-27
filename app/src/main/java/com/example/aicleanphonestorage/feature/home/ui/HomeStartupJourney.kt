package com.example.aicleanphonestorage.feature.home.ui

import android.content.Intent
import com.example.aicleanphonestorage.app.ad.InterstitialPlacements
import com.example.aicleanphonestorage.core.analytics.StartupJourney
import com.example.aicleanphonestorage.core.analytics.StartupTrace
import com.example.aicleanphonestorage.feature.appmanager.ui.AppManagerEntryState
import com.example.aicleanphonestorage.feature.battery.ui.BatteryEntryState
import com.example.aicleanphonestorage.feature.filecleaner.data.CleanupFeature
import com.example.aicleanphonestorage.feature.filecleaner.ui.CleanupEntryState
import com.example.aicleanphonestorage.feature.malware.ui.MalwareEntryPhase
import com.example.aicleanphonestorage.feature.networktraffic.ui.TrafficStatus
import com.example.aicleanphonestorage.feature.notifications.ui.NotificationPhase
import io.docview.push.NotificationDestination

/** 首页中转只跟踪本次启动明确请求的功能，禁止把之后的手动功能点击归给这次通知。 */
internal class HomeStartupJourney(private val journey: StartupJourney) {
    fun accept(intent: Intent, replaceMissing: Boolean = true) {
        val trace = StartupTrace.read(intent)
        if (trace != null) journey.adopt(trace)
        else if (replaceMissing) leave()
    }

    fun foregrounded() = journey.step("home_resumed", updateStage = false)

    fun reached() {
        val terminal = journey.trace?.destination == NotificationDestination.HOME
        journey.land("home", terminal = terminal, preserveStage = !terminal)
    }

    fun requested(target: NotificationDestination) {
        if (target != NotificationDestination.HOME) phase(target, "feature_requested")
    }

    fun leave() = journey.exit("superseded", terminal = true)

    fun forward(target: NotificationDestination, intent: Intent) {
        if (journey.trace?.destination == target) journey.route("feature")?.write(intent)
    }

    fun interstitialRequested(position: String): String? {
        val target = entryInterstitials[position] ?: return null
        if (journey.trace?.destination != target) return null
        val id = journey.activeId ?: return null
        journey.step("feature_interstitial_requested")
        return id
    }

    fun observe(state: CleanupEntryState) {
        when (state) {
            is CleanupEntryState.Checking -> phase(state.feature.startupDestination(), "feature_checking_access")
            is CleanupEntryState.Permission -> phase(state.feature.startupDestination(), "feature_permission")
            is CleanupEntryState.Awaiting -> phase(state.feature.startupDestination(), "feature_permission")
            is CleanupEntryState.Loading -> phase(state.feature.startupDestination(), "feature_loading")
            is CleanupEntryState.Ready -> phase(state.handle.feature.startupDestination(), "feature_ready")
            is CleanupEntryState.Failed -> phase(state.feature.startupDestination(), "feature_failed")
            CleanupEntryState.Idle -> Unit
        }
    }

    fun observe(state: TrafficStatus) = phase(NotificationDestination.NETWORK, when (state) {
        TrafficStatus.CheckingAccess -> "feature_checking_access"
        TrafficStatus.NeedsAccess, TrafficStatus.AwaitingPermission -> "feature_permission"
        is TrafficStatus.Loading -> "feature_loading"
        TrafficStatus.Ready -> "feature_ready"
        is TrafficStatus.Failed -> "feature_failed"
        TrafficStatus.Idle, TrafficStatus.Paused -> null
    })

    fun observe(state: NotificationPhase) = phase(NotificationDestination.NOTIFICATION_CLEANER, when (state) {
        NotificationPhase.CheckingAccess -> "feature_checking_access"
        NotificationPhase.NeedsAccess, NotificationPhase.AwaitingAccess -> "feature_permission"
        is NotificationPhase.Loading -> "feature_loading"
        NotificationPhase.Ready -> "feature_ready"
        NotificationPhase.Failed -> "feature_failed"
        NotificationPhase.Idle -> null
    })

    fun observe(state: MalwareEntryPhase) = phase(NotificationDestination.MALWARE, when (state) {
        MalwareEntryPhase.DECLARATION, MalwareEntryPhase.SAVING -> "feature_declaration"
        MalwareEntryPhase.PERMISSION, MalwareEntryPhase.WAITING -> "feature_permission"
        MalwareEntryPhase.FAILED -> "feature_failed"
        else -> null
    })

    fun observe(state: AppManagerEntryState) = phase(NotificationDestination.APP_MANAGER, when (state) {
        is AppManagerEntryState.Loading -> "feature_loading"
        is AppManagerEntryState.Ready -> "feature_ready"
        AppManagerEntryState.Failed -> "feature_failed"
        AppManagerEntryState.Idle -> null
    })

    fun observe(state: BatteryEntryState) = phase(NotificationDestination.BATTERY, when (state) {
        is BatteryEntryState.Loading -> "feature_loading"
        is BatteryEntryState.Ready -> "feature_ready"
        BatteryEntryState.Failed -> "feature_failed"
        BatteryEntryState.Idle -> null
    })

    private fun phase(target: NotificationDestination, stage: String?) {
        if (stage != null && journey.trace?.destination == target) journey.step(stage)
    }

    private companion object {
        val entryInterstitials = CleanupFeature.entries.associate {
            InterstitialPlacements.scan(it) to it.startupDestination()
        } + mapOf(
            InterstitialPlacements.NETWORK_SCAN to NotificationDestination.NETWORK,
            InterstitialPlacements.NOTIFICATIONS_SCAN to NotificationDestination.NOTIFICATION_CLEANER,
            InterstitialPlacements.APPS_SCAN to NotificationDestination.APP_MANAGER,
        )
    }
}

internal fun CleanupFeature.startupDestination() = when (this) {
    CleanupFeature.SMART_CLEAN -> NotificationDestination.CLEAN
    CleanupFeature.PHOTO_COMPRESS -> NotificationDestination.PHOTOS
    CleanupFeature.LARGE_FILES -> NotificationDestination.LARGE_FILES
    CleanupFeature.UNUSED_FILES -> NotificationDestination.UNUSED_FILES
    CleanupFeature.SCREENSHOTS -> NotificationDestination.SCREENSHOTS
    CleanupFeature.VIDEOS -> NotificationDestination.VIDEOS
    CleanupFeature.SIMILAR_PHOTOS -> NotificationDestination.DUPLICATE_PHOTOS
}
