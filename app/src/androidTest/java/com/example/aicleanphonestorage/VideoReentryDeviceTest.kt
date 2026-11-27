package com.example.aicleanphonestorage

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.example.aicleanphonestorage.app.CleanApplication
import com.example.aicleanphonestorage.app.ad.HomeEntryInterstitials
import com.example.aicleanphonestorage.app.ad.InterstitialActions
import com.example.aicleanphonestorage.core.permissions.PermissionCoordinator
import com.example.aicleanphonestorage.core.permissions.PermissionFlowViewModel
import com.example.aicleanphonestorage.core.ui.loading.LoadingUiState
import com.example.aicleanphonestorage.core.ui.loading.TaskLoadingDialogFragment
import com.example.aicleanphonestorage.feature.filecleaner.data.CleanupFeature
import com.example.aicleanphonestorage.feature.filecleaner.data.ScanHandle
import com.example.aicleanphonestorage.feature.filecleaner.ui.*
import com.example.aicleanphonestorage.feature.settings.AboutActivity
import com.example.aicleanphonestorage.testing.NoHotStartAdsRule
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 用共享广告状态及可控回调复现回首页后再次扫描；只使用空测试索引，不读取用户媒体。 */
@RunWith(AndroidJUnit4::class)
class VideoReentryDeviceTest {
    @get:Rule val noHotAds = NoHotStartAdsRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val container = (instrumentation.targetContext.applicationContext as CleanApplication).container

    @Test fun completedScanResumesWhenHomeExitAdReleasesWithoutLifecycleChange() = verify(paused = false)
    @Test fun completedScanWaitsUntilHostResumesAndDoesNotNavigateTwice() = verify(paused = true)

    @Test fun cancelledEntryIsNotReopenedWhenTheQueueBecomesAvailable() = verify(paused = false, cancelled = true)

    @Test fun completedScanWaitsForFocusAfterDismissingTheScanningDialog() {
        val index = container.fileScanRepository.index
        val id = index.start(CleanupFeature.VIDEOS)
        val handle = ScanHandle(id, CleanupFeature.VIDEOS, 0, "Window focus test")
        val destinations = mutableListOf<Intent>()
        // 拦住目标页，验证真实导航 Intent，同时避免目标页主动加载原生广告。
        val navigation = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.component?.className != FileCleanupActivity::class.java.name) return null
                destinations += Intent(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(navigation)
        try {
            index.finishScan(handle)
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                lateinit var entry: CleanupEntryViewModel
                lateinit var coordinator: CleanupEntryCoordinator
                lateinit var loading: TaskLoadingDialogFragment
                lateinit var finishScan: (Boolean) -> Unit
                val positions = mutableListOf<String>()
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity { activity ->
                    entry = CleanupEntryViewModel(container.fileScanRepository, SavedStateHandle())
                    val permissions = PermissionCoordinator(activity,
                        PermissionFlowViewModel(container.permissionAccess, SavedStateHandle()), container.permissionAccess)
                    val actions = InterstitialActions(activity) { position, callback ->
                        assertTrue("Host must regain window focus before requesting the ad", activity.hasWindowFocus())
                        assertFalse(loading.dialog?.isShowing == true)
                        positions += position
                        finishScan = callback
                    }
                    coordinator = CleanupEntryCoordinator(activity, entry, permissions, HomeEntryInterstitials(activity, actions))
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { activity ->
                    loading = TaskLoadingDialogFragment.newInstance(LoadingUiState(id, "Scanning", "Preparing videos", showAd = false))
                    loading.showNow(activity.supportFragmentManager, "cleanup.entry.loading")
                }
                waitUntil("Scanning dialog did not take focus from its host") {
                    var dialogFocused = false
                    scenario.onActivity { activity ->
                        dialogFocused = !activity.hasWindowFocus() && loading.dialog?.window?.decorView?.hasWindowFocus() == true
                    }
                    dialogFocused
                }
                scenario.onActivity { activity ->
                    assertFalse(activity.hasWindowFocus())
                    val ready = CleanupEntryState.Ready(handle)
                    entryState(entry).value = ready
                    coordinator.render(ready)
                    assertTrue(positions.isEmpty())
                    assertEquals(ready, entry.state.value)
                    assertTrue(destinations.isEmpty())
                }
                // 此后只观察真实窗口与生产回调，不手动重画，也不伪造焦点事件。
                waitUntil("Scan-complete ad was not requested after focus returned") {
                    var requested = false
                    scenario.onActivity { requested = positions.isNotEmpty() }
                    requested
                }
                scenario.onActivity {
                    assertEquals(listOf("scan_complete_video"), positions)
                    assertTrue(destinations.isEmpty())
                    finishScan(false)
                    finishScan(true)
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    assertEquals(listOf("scan_complete_video"), positions)
                    assertEquals(1, destinations.size)
                    assertEquals(id, destinations.single().getLongExtra(FileCleanupActivity.EXTRA_SCAN, -1))
                    assertEquals(CleanupFeature.VIDEOS.name, destinations.single().getStringExtra(FileCleanupActivity.EXTRA_FEATURE))
                }
            }
        } finally {
            instrumentation.removeMonitor(navigation)
            index.discard(id)
        }
    }

    private fun verify(paused: Boolean, cancelled: Boolean = false) {
        val index = container.fileScanRepository.index
        val id = index.start(CleanupFeature.VIDEOS)
        val handle = ScanHandle(id, CleanupFeature.VIDEOS, 0, "Reentry test")
        index.finishScan(handle)
        try {
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                lateinit var entry: CleanupEntryViewModel
                lateinit var coordinator: CleanupEntryCoordinator
                lateinit var finishExit: (Boolean) -> Unit
                lateinit var finishScan: (Boolean) -> Unit
                var scanRequests = 0
                var exitCompletions = 0
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity { activity ->
                    entry = CleanupEntryViewModel(container.fileScanRepository, SavedStateHandle())
                    val permissions = PermissionCoordinator(activity,
                        PermissionFlowViewModel(container.permissionAccess, SavedStateHandle()), container.permissionAccess)
                    // 与首页一致：不同协调器拥有独立处理器，但共用 Activity 级广告队列。
                    val exitAds = InterstitialActions(activity) { _, callback -> finishExit = callback }
                    exitAds.register("test.home.exit") { exitCompletions++ }
                    val entryAds = InterstitialActions(activity) { position, callback ->
                        assertEquals("scan_complete_video", position)
                        scanRequests++
                        finishScan = callback
                    }
                    coordinator = CleanupEntryCoordinator(activity, entry, permissions, HomeEntryInterstitials(activity, entryAds))
                    exitAds.run("test.home.exit", "back_home_video")
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity {
                    val state = entryState(entry)
                    state.value = CleanupEntryState.Ready(handle)
                    coordinator.render(state.value)
                    assertEquals(0, scanRequests)
                    assertEquals(CleanupEntryState.Ready(handle), entry.state.value)
                }
                if (cancelled) scenario.onActivity { entry.cancel() }
                if (paused) scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity { finishExit(false) }
                if (paused) {
                    scenario.onActivity {
                        assertEquals(0, scanRequests)
                        assertEquals(0, exitCompletions)
                    }
                    scenario.moveToState(Lifecycle.State.RESUMED)
                }
                if (cancelled) {
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        assertEquals(1, exitCompletions)
                        assertEquals(0, scanRequests)
                        assertEquals(CleanupEntryState.Idle, entry.state.value)
                    }
                    return@use
                }
                // 关键回归：不手动再次调用 render，也不要求用户点第三次或切后台。
                waitUntil {
                    var requested = false
                    scenario.onActivity { requested = scanRequests == 1 }
                    requested
                }
                scenario.onActivity {
                    assertEquals(1, exitCompletions)
                    assertEquals(CleanupEntryState.Idle, entry.state.value)
                    finishScan(false)
                    finishScan(false) // SDK 重复回调不能打开两份视频页。
                }
                waitUntil {
                    var opened = false
                    instrumentation.runOnMainSync {
                        val pages = ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(Stage.RESUMED).filterIsInstance<FileCleanupActivity>()
                        opened = pages.singleOrNull()?.intent?.getLongExtra(FileCleanupActivity.EXTRA_SCAN, -1) == id
                    }
                    opened
                }
                instrumentation.runOnMainSync {
                    val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                    val pages = listOf(Stage.RESUMED, Stage.STARTED, Stage.PAUSED, Stage.STOPPED)
                        .flatMap { monitor.getActivitiesInStage(it) }.filterIsInstance<FileCleanupActivity>()
                        .filter { !it.isFinishing }
                    assertEquals(1, pages.size)
                    pages.single().finish()
                    entry.cancel()
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                listOf(Stage.RESUMED, Stage.STARTED, Stage.PAUSED, Stage.STOPPED)
                    .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it).toList() }
                    .filterIsInstance<FileCleanupActivity>().forEach { it.finish() }
            }
            index.discard(id)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun entryState(entry: CleanupEntryViewModel): MutableStateFlow<CleanupEntryState> =
        CleanupEntryViewModel::class.java.getDeclaredField("current").apply { isAccessible = true }
            .get(entry) as MutableStateFlow<CleanupEntryState>

    private fun waitUntil(
        failure: String = "Completed video scan did not resume navigation after the advertising queue became available",
        condition: () -> Boolean,
    ) {
        val end = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(40)
        }
        fail(failure)
    }
}
