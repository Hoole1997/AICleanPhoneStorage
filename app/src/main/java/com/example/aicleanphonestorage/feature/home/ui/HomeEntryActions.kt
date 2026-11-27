package com.example.aicleanphonestorage.feature.home.ui

import com.example.aicleanphonestorage.feature.battery.ui.BatteryEntryViewModel
import com.example.aicleanphonestorage.core.permissions.PermissionCoordinator
import com.example.aicleanphonestorage.feature.appmanager.ui.AppManagerEntryViewModel
import com.example.aicleanphonestorage.feature.filecleaner.data.CleanupFeature
import com.example.aicleanphonestorage.feature.filecleaner.ui.CleanupEntryViewModel
import com.example.aicleanphonestorage.feature.networktraffic.ui.NetworkTrafficViewModel
import com.example.aicleanphonestorage.feature.notifications.ui.NotificationCleanerViewModel

/** 首页点击与通知入口共享互斥规则；先取消旧入口，再启动一个功能，避免重复授权/扫描。 */
internal class HomeEntryActions(
    private val permissions: PermissionCoordinator,
    private val traffic: NetworkTrafficViewModel,
    private val notifications: NotificationCleanerViewModel,
    private val cleanup: CleanupEntryViewModel,
    private val apps: AppManagerEntryViewModel,
    private val battery: BatteryEntryViewModel,
    private val malware: com.example.aicleanphonestorage.feature.malware.ui.MalwareEntryCoordinator,
    private val cancelPendingAd: () -> Unit,
    private val openSettings: () -> Unit,
    // 测网速没有首页加载/授权步骤，直接打开功能页即视为真正进入。
    private val openSpeedTest: () -> Unit,
    private val sceneHints: com.example.aicleanphonestorage.feature.push.SceneNotificationHints? = null,
) : HomeUiActions {
    fun cancelPending() {
        cancelPendingAd()
        sceneHints?.replace(null)
        malware.cancel()
        permissions.cancel()
        traffic.cancelEntry()
        notifications.cancelEntry()
        cleanup.cancel()
        apps.cancel()
        battery.cancel()
    }

    override fun onMalwareScan() { cancelPending(); malware.begin() }
    override fun onSettings() { cancelPending(); openSettings() }
    fun onFlaggedApkCleanup(runId: String?) {
        cancelPending()
        cleanup.begin(CleanupFeature.SMART_CLEAN, runId)
    }
    override fun onSmartClean() = onSmartClean(null)
    fun onSmartClean(scene: io.docview.push.scene.SceneLandingData?) { cancelPending(); sceneHints?.replace(scene); cleanup.begin(CleanupFeature.SMART_CLEAN) }
    override fun onToolSelected(tool: HomeTool) = onToolSelected(tool, null)
    fun onToolSelected(tool: HomeTool, scene: io.docview.push.scene.SceneLandingData?) {
        cancelPending()
        sceneHints?.replace(scene)
        when (tool) {
            HomeTool.Network -> traffic.beginEntry()
            HomeTool.Notifications -> notifications.beginEntry()
            HomeTool.Apps -> apps.begin()
            HomeTool.Compress -> cleanup.begin(CleanupFeature.PHOTO_COMPRESS)
            HomeTool.LargeFiles -> cleanup.begin(CleanupFeature.LARGE_FILES)
            HomeTool.UnusedFiles -> cleanup.begin(CleanupFeature.UNUSED_FILES)
            HomeTool.Screenshots -> cleanup.begin(CleanupFeature.SCREENSHOTS)
            HomeTool.Videos -> cleanup.begin(CleanupFeature.VIDEOS)
            HomeTool.Similar -> cleanup.begin(CleanupFeature.SIMILAR_PHOTOS)
            HomeTool.Battery -> battery.begin()
            HomeTool.SpeedTest -> openSpeedTest()
        }
    }
}
