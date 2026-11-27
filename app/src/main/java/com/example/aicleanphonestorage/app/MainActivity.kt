package com.example.aicleanphonestorage.app

import com.example.aicleanphonestorage.feature.battery.ui.BatteryEntryViewModel
import com.example.aicleanphonestorage.feature.battery.ui.BatteryEntryCoordinator
import com.example.aicleanphonestorage.feature.battery.ui.BatteryEntryState
import com.example.aicleanphonestorage.app.analytics.FeatureTelemetry
import com.example.aicleanphonestorage.app.ad.HomeEntryInterstitials
import com.example.aicleanphonestorage.app.ad.HomeExitAdCoordinator

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.aicleanphonestorage.core.permissions.*
import com.example.aicleanphonestorage.core.ui.loading.observeEntryState
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.databinding.ScreenHomeBinding
import com.example.aicleanphonestorage.feature.appmanager.ui.*
import com.example.aicleanphonestorage.feature.filecleaner.ui.*
import com.example.aicleanphonestorage.feature.home.data.HomeBadge
import com.example.aicleanphonestorage.feature.home.preview.HomePreviewSupport
import com.example.aicleanphonestorage.core.analytics.*
import com.example.aicleanphonestorage.feature.home.ui.HomeUiActions
import com.example.aicleanphonestorage.feature.home.ui.HomeRenderer
import com.example.aicleanphonestorage.feature.home.ui.HomeTool
import com.example.aicleanphonestorage.feature.home.ui.HomeEntryActions
import com.example.aicleanphonestorage.feature.home.ui.HomeStartupJourney
import com.example.aicleanphonestorage.feature.home.ui.startupDestination
import com.example.aicleanphonestorage.feature.home.ui.HomeViewModel
import com.example.aicleanphonestorage.feature.networktraffic.ui.NetworkTrafficActivity
import com.example.aicleanphonestorage.feature.networktraffic.ui.NetworkTrafficEntryCoordinator
import com.example.aicleanphonestorage.feature.networktraffic.ui.NetworkTrafficViewModel
import com.example.aicleanphonestorage.feature.notifications.ui.NotificationCleanerActivity
import com.example.aicleanphonestorage.feature.notifications.ui.NotificationCleanerViewModel
import com.example.aicleanphonestorage.feature.notifications.ui.NotificationEntryCoordinator
import kotlinx.coroutines.launch
import com.example.aicleanphonestorage.feature.rating.*
import com.example.aicleanphonestorage.feature.push.NotificationNavigation
import com.example.aicleanphonestorage.feature.push.NotificationLaunchTelemetry
import com.example.aicleanphonestorage.feature.push.PushPermissionCoordinator
import com.example.aicleanphonestorage.feature.push.PushPermissionViewModel
import io.docview.push.NotificationDestination
import com.example.aicleanphonestorage.feature.startup.StartupNavigation

/** 只负责窗口和生命周期。系统状态栏由 Android 绘制，不用设计稿的 iOS 图标/时间冒充。 */
class MainActivity : AppCompatActivity() {
    private val launchJourney by lazy { startupLandingJourney() }
    private val homeStartup by lazy { HomeStartupJourney(launchJourney) }
    private val sceneHints: com.example.aicleanphonestorage.feature.push.SceneNotificationHints by viewModels {
        viewModelFactory { initializer { com.example.aicleanphonestorage.feature.push.SceneNotificationHints(createSavedStateHandle()) } }
    }
    private val homeViewModel: HomeViewModel by viewModels {
        viewModelFactory {
            initializer {
                HomeViewModel((application as CleanApplication).container.homeOverviewRepository,
                    (application as CleanApplication).homeCleaning.state,
                    (application as CleanApplication).container.homeBadges)
            }
        }
    }
    private val permissionFlow: PermissionFlowViewModel by viewModels {
        viewModelFactory {
            initializer {
                PermissionFlowViewModel(
                    (application as CleanApplication).container.permissionAccess,
                    createSavedStateHandle(),
                )
            }
        }
    }
    private val pushPermissionModel: PushPermissionViewModel by viewModels {
        viewModelFactory { initializer { PushPermissionViewModel(createSavedStateHandle()) } }
    }
    private var redirectedToStartup = false
    private val ratingModel: RatingPromptViewModel by viewModels {
        viewModelFactory { initializer {
            RatingPromptViewModel((application as CleanApplication).container.ratingPromptStore, createSavedStateHandle())
        } }
    }
    private lateinit var rating: RatingPromptCoordinator
    private lateinit var homeEntryAds: HomeEntryInterstitials
    private lateinit var homeExitAds: HomeExitAdCoordinator
    private val malwareEntryModel: com.example.aicleanphonestorage.feature.malware.ui.MalwareEntryViewModel by viewModels {
        viewModelFactory { initializer {
            val container = (application as CleanApplication).container
            com.example.aicleanphonestorage.feature.malware.ui.MalwareEntryViewModel(
                container.malwareConsent, container.permissionAccess,
                if (android.os.Build.VERSION.SDK_INT >= 30) PermissionKind.ALL_FILES else PermissionKind.READ_FILES,
                createSavedStateHandle(),
            )
        } }
    }
    private lateinit var malwareEntry: com.example.aicleanphonestorage.feature.malware.ui.MalwareEntryCoordinator
    private lateinit var homeActions: HomeEntryActions
    private lateinit var pushPermission: PushPermissionCoordinator
    private lateinit var permissions: PermissionCoordinator
    private lateinit var renderer: HomeRenderer
    private var previewSelection: String? = null
    private val trafficEntry: NetworkTrafficViewModel by viewModels {
        viewModelFactory {
            initializer {
                NetworkTrafficViewModel(
                    (application as CleanApplication).container.networkTrafficRepository,
                    createSavedStateHandle(),
                    entryMode = true,
                )
            }
        }
    }
    private val notificationEntry: NotificationCleanerViewModel by viewModels {
        viewModelFactory {
            initializer {
                val container = (application as CleanApplication).container
                NotificationCleanerViewModel(
                    container.notificationAppsRepository,
                    container.notificationConnection.connected,
                    createSavedStateHandle(),
                    entry = true,
                )
            }
        }
    }
    private val cleanupEntry: CleanupEntryViewModel by viewModels {
        viewModelFactory {
            initializer {
                CleanupEntryViewModel(
                    (application as CleanApplication).container.fileScanRepository,
                    createSavedStateHandle(),
                )
            }
        }
    }
    private val appManagerEntry: AppManagerEntryViewModel by viewModels {
        viewModelFactory {
            initializer {
                AppManagerEntryViewModel(
                    (application as CleanApplication).container.appManagerRepository
                )
            }
        }
    }
    private val batteryEntry: BatteryEntryViewModel by viewModels {
        viewModelFactory {
            initializer {
                BatteryEntryViewModel((application as CleanApplication).container.batteryRepository)
            }
        }
    }
    private lateinit var batteryCoordinator: BatteryEntryCoordinator
    private lateinit var appManagerCoordinator: AppManagerEntryCoordinator
    private lateinit var cleanupCoordinator: CleanupEntryCoordinator
    private lateinit var notificationCoordinator: NotificationEntryCoordinator
    private lateinit var trafficEntryCoordinator: NetworkTrafficEntryCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 直接进首页的通知已计数时，进程/页面重建不能再次消费系统保存的原始 Intent。
        if (savedInstanceState?.getBoolean(NotificationLaunchTelemetry.ENTRY_CONSUMED) == true)
            intent.putExtra(NotificationLaunchTelemetry.ENTRY_CONSUMED, true)
        // 兼容升级前已经存在的、仍指向 MainActivity 的通知 PendingIntent。
        if (StartupNavigation.needsStartup(intent)) {
            redirectedToStartup = true
            startActivity(StartupNavigation.startupIntent(this, StartupNavigation.read(intent)))
            finish()
            return
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK),
        )
        val binding = ScreenHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        homeStartup.accept(intent, replaceMissing = savedInstanceState == null)
        observeStartupDeparture(launchJourney)
        whenStartupLandingVisible { homeStartup.reached() }
        // 真正到达首页才结束未完成引导（包括远程关闭后的原有启动路径）。
        lifecycleScope.launch {
            try { (application as CleanApplication).container.newUserFlow.homeReached() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("NewUserFlow", "Unable to persist home arrival", error) }
        }
        ViewCompat.setAccessibilityHeading(binding.pageTitle, true)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            binding.homeContent.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        permissions =
            PermissionCoordinator(
                this,
                permissionFlow,
                (application as CleanApplication).container.permissionAccess,
            )
        homeEntryAds = HomeEntryInterstitials(this, startupIdFor = homeStartup::interstitialRequested)
        trafficEntryCoordinator =
            NetworkTrafficEntryCoordinator(
                this,
                trafficEntry,
                (application as CleanApplication).container.trafficSnapshotTransfer,
                permissions,
                homeEntryAds,
                decorateIntent = { decorateStartupFeature(NotificationDestination.NETWORK, it) },
                onOpened = { homeViewModel.onFeatureEntered(HomeBadge.NetworkTraffic) },
            )
        notificationCoordinator =
            NotificationEntryCoordinator(
                this,
                notificationEntry,
                (application as CleanApplication).container.notificationCatalogTransfer,
                permissions,
                homeEntryAds,
                decorateIntent = { homeStartup.forward(NotificationDestination.NOTIFICATION_CLEANER, it) },
                onOpened = { homeViewModel.onFeatureEntered(HomeBadge.ClearNotifications) },
            )
        cleanupCoordinator = CleanupEntryCoordinator(this, cleanupEntry, permissions, homeEntryAds,
            decorateIntent = { feature, target ->
                val destination = feature.startupDestination()
                val sceneDestination = when (destination) {
                    NotificationDestination.SCREENSHOTS, NotificationDestination.LARGE_FILES -> destination
                    else -> NotificationDestination.CLEAN
                }
                sceneHints.transfer(sceneDestination, target)
                homeStartup.forward(destination, target)
            },
            onOpened = { feature -> homeViewModel.onFeatureEntered(HomeBadge.of(feature)) })
        observeEntryState(cleanupEntry.state) { homeStartup.observe(it); cleanupCoordinator.render(it) }
        appManagerCoordinator =
            AppManagerEntryCoordinator(
                this,
                appManagerEntry,
                (application as CleanApplication).container.appManagerTransfer,
                homeEntryAds,
                decorateIntent = { decorateStartupFeature(NotificationDestination.APP_MANAGER, it) },
                onOpened = { homeViewModel.onFeatureEntered(HomeBadge.AppManager) },
            )
        observeEntryState(appManagerEntry.state) { homeStartup.observe(it); appManagerCoordinator.render(it) }
        batteryCoordinator = BatteryEntryCoordinator(
            this,
            batteryEntry,
            (application as CleanApplication).container.batteryTransfer,
            decorateIntent = { decorateStartupFeature(NotificationDestination.BATTERY, it) },
            onOpened = { homeViewModel.onFeatureEntered(HomeBadge.BatteryInfo) },
        )
        observeEntryState(batteryEntry.state) { homeStartup.observe(it); batteryCoordinator.render(it) }
        malwareEntry = com.example.aicleanphonestorage.feature.malware.ui.MalwareEntryCoordinator(this, malwareEntryModel, permissions,
            decorateIntent = { homeStartup.forward(NotificationDestination.MALWARE, it) },
            onOpened = { homeViewModel.onFeatureEntered(HomeBadge.MalwareScan) })
        observeEntryState(malwareEntryModel.state) { homeStartup.observe(it); malwareEntry.render(it) }
        homeActions = HomeEntryActions(
            permissions, trafficEntry, notificationEntry, cleanupEntry, appManagerEntry, batteryEntry, malwareEntry,
            cancelPendingAd = homeEntryAds::cancelPending,
            sceneHints = sceneHints,
            openSettings = {
                startActivity(Intent(this, com.example.aicleanphonestorage.feature.settings.SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            },
            openSpeedTest = {
                startActivity(Intent(this, com.example.aicleanphonestorage.feature.speedtest.ui.SpeedTestActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
                homeViewModel.onFeatureEntered(HomeBadge.SpeedTest)
            },
        )
        val nativeHome = layoutInflater.inflate(R.layout.view_native_ad_slot, binding.homeContent, false) as android.view.ViewGroup
        val app = application as CleanApplication
        val trackedActions = object : HomeUiActions by homeActions {
            override fun onSettings() {
                homeStartup.leave()
                homeActions.onSettings()
            }
            override fun onMalwareScan(homeBadgeVisible: Boolean) {
                homeStartup.leave()
                if (previewSelection == null) FeatureTelemetry.entry(app, "malware", homeBadgeVisible)
                homeActions.onMalwareScan()
            }
            override fun onSmartClean(homeBadgeVisible: Boolean) {
                homeStartup.leave()
                if (previewSelection == null) {
                    BusinessTelemetry.emit(MetricEvent.CLEAN_NOW_CLICK, mapOf("state" to if (app.homeCleaning.state.value.dirty) "dirty" else "cleaned"))
                    FeatureTelemetry.entry(app, "junk", homeBadgeVisible)
                }
                homeActions.onSmartClean()
            }
            override fun onToolSelected(tool: HomeTool, homeBadgeVisible: Boolean) {
                homeStartup.leave()
                val entry = when (tool) {
                    HomeTool.Network -> "traffic"; HomeTool.Notifications -> "notify"; HomeTool.Apps -> "apps"
                    HomeTool.Compress -> "photo"; HomeTool.LargeFiles -> "large"; HomeTool.UnusedFiles -> "unused"; HomeTool.Screenshots -> "screenshots"; HomeTool.Videos -> "video"; HomeTool.Similar -> "duplicate"; HomeTool.Battery -> "battery"; HomeTool.SpeedTest -> "speedtest"
                }
                if (previewSelection == null) FeatureTelemetry.entry(app, entry, homeBadgeVisible)
                homeActions.onToolSelected(tool)
            }
        }
        renderer = HomeRenderer(binding, trackedActions, nativeHome)
        PageTelemetry.attach(this, "home")
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onResume(owner: androidx.lifecycle.LifecycleOwner) = trackHomeState()
        })
        com.example.aicleanphonestorage.app.ad.NativeAdCoordinator(
            this,
            nativeHome,
            com.example.aicleanphonestorage.app.ad.NativeAdPlacements.HOME,
            retainResultOnDetach = true,
        )
        homeExitAds = HomeExitAdCoordinator(this, binding.root)
        if (homeExitAds.accept(intent)) homeActions.cancelPending()
        if (intent.getBooleanExtra(StartupNavigation.PERMISSION_COMPLETED, false))
            pushPermissionModel.completeFromPreviousHost()
        pushPermission = PushPermissionCoordinator.attach(this,
            (application as CleanApplication).notificationRuntime, pushPermissionModel, permissions,
            position = com.example.aicleanphonestorage.feature.push.PushPermissionPosition.HOME,
            beforeSettings = homeActions::cancelPending)
        binding.retryButton.setOnClickListener { homeViewModel.retry() }
        previewSelection = HomePreviewSupport.initialSelection(intent, savedInstanceState)
        HomePreviewSupport.attach(binding.pageTitle) { selection ->
            previewSelection = selection
            renderCurrentState()
        }
        renderCurrentState()
        handleNotificationIntent(intent)
        if (intent.getBooleanExtra(com.example.aicleanphonestorage.feature.malware.ui.MalwareScanActivity.EXTRA_CLEAN_APK, false)) {
            intent.removeExtra(com.example.aicleanphonestorage.feature.malware.ui.MalwareScanActivity.EXTRA_CLEAN_APK)
            val riskRun = intent.getStringExtra(com.example.aicleanphonestorage.core.data.risk.ApkRiskNavigation.EXTRA_RUN)
            intent.removeExtra(com.example.aicleanphonestorage.core.data.risk.ApkRiskNavigation.EXTRA_RUN)
            homeActions.onFlaggedApkCleanup(riskRun)
        }
        if (intent.getBooleanExtra(NetworkTrafficActivity.EXTRA_REENTER, false)) {
            intent.removeExtra(NetworkTrafficActivity.EXTRA_REENTER)
            trafficEntry.beginEntry()
        }
        if (intent.getBooleanExtra(NotificationCleanerActivity.EXTRA_REENTER, false)) {
            intent.removeExtra(NotificationCleanerActivity.EXTRA_REENTER)
            notificationEntry.beginEntry()
        }
        observeEntryState(notificationEntry.state) { homeStartup.observe(it.phase); notificationCoordinator.render(it) }
        observeEntryState(trafficEntry.state) { homeStartup.observe(it.status); trafficEntryCoordinator.render(it) }
        rating = RatingPromptCoordinator(this, binding.root, ratingModel, ready = {
            val push = pushPermissionModel.state.value
            push.completed && push.ratingAllowed && !push.requesting && !push.guideVisible && !permissions.pending && previewSelection == null &&
                cleanupEntry.state.value == CleanupEntryState.Idle &&
                appManagerEntry.state.value == AppManagerEntryState.Idle &&
                batteryEntry.state.value == BatteryEntryState.Idle &&
                malwareEntryModel.state.value == com.example.aicleanphonestorage.feature.malware.ui.MalwareEntryPhase.IDLE &&
                trafficEntry.state.value.status == com.example.aicleanphonestorage.feature.networktraffic.ui.TrafficStatus.Idle &&
                notificationEntry.state.value.phase == com.example.aicleanphonestorage.feature.notifications.ui.NotificationPhase.Idle
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                pushPermissionModel.state.collect { rating.drain() }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                homeViewModel.uiState.collect { state ->
                    renderer.render(state, HomePreviewSupport.content(previewSelection))
                    trackHomeState()
                }
            }
        }
    }

    private val homeExposure by viewModels<HomeExposureState>()

    private fun trackHomeState() {
        if (previewSelection != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            homeViewModel.uiState.value !is com.example.aicleanphonestorage.feature.home.ui.HomeUiState.Ready) return
        val params = FeatureTelemetry.homeState((application as CleanApplication).homeCleaning.state.value)
        if (params != homeExposure.last) {
            homeExposure.last = params
            BusinessTelemetry.emit(MetricEvent.HOME_STATE_SHOW, params)
        }
    }

    private fun renderCurrentState() =
        renderer.render(homeViewModel.uiState.value, HomePreviewSupport.content(previewSelection))

    override fun onResume() {
        super.onResume()
        if (redirectedToStartup) return
        homeStartup.foregrounded()
        (application as CleanApplication).homeCleaning.check()
        // 每次回到首页按设备本地日期判断是否跨过 0 点；前台跨天无需重启也会恢复全部角标。
        homeViewModel.refreshBadges()
        renderer.setResumed(true)
        trackHomeState()
        pushPermission.onResume()
        if (!permissions.pending) {
            trafficEntry.onForeground()
            notificationEntry.onForeground()
            cleanupEntry.onForeground()
        }
    }

    override fun onPause() {
        if (this::renderer.isInitialized) renderer.setResumed(false)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (this::renderer.isInitialized) renderer.setWindowFocused(hasFocus)
        if (this::homeExitAds.isInitialized) homeExitAds.onWindowFocusChanged(hasFocus)
        if (this::rating.isInitialized) rating.windowFocusChanged(hasFocus)
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        if (redirectedToStartup) return
        trafficEntryCoordinator.render(trafficEntry.state.value)
        notificationCoordinator.render(notificationEntry.state.value)
        cleanupCoordinator.render(cleanupEntry.state.value)
        appManagerCoordinator.render(appManagerEntry.state.value)
        batteryCoordinator.render(batteryEntry.state.value)
        malwareEntry.render()
        pushPermission.drain()
        if (this::rating.isInitialized) rating.drain()
    }

    override fun onStop() {
        if (!isChangingConfigurations) homeExposure.last = null
        if (!redirectedToStartup && !isChangingConfigurations) {
            trafficEntry.onBackground()
            notificationEntry.onBackground()
            cleanupEntry.onBackground()
            appManagerEntry.cancel()
            batteryEntry.cancel()
            malwareEntry.onBackground()
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (redirectedToStartup) return
        if (permissions.onReturnIntent(intent)) return
        if (StartupNavigation.needsStartup(intent)) {
            homeStartup.leave()
            homeActions.cancelPending()
            startActivity(StartupNavigation.startupIntent(this, StartupNavigation.read(intent)))
            return
        }
        setIntent(intent)
        homeStartup.accept(intent)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            homeStartup.foregrounded()
            if (hasWindowFocus()) homeStartup.reached()
        }
        if (intent.getBooleanExtra(StartupNavigation.PERMISSION_COMPLETED, false))
            pushPermissionModel.completeFromPreviousHost()
        if (homeExitAds.accept(intent)) {
            homeActions.cancelPending()
            return
        }
        handleNotificationIntent(intent)
        if (intent.getBooleanExtra(com.example.aicleanphonestorage.feature.malware.ui.MalwareScanActivity.EXTRA_CLEAN_APK, false)) {
            intent.removeExtra(com.example.aicleanphonestorage.feature.malware.ui.MalwareScanActivity.EXTRA_CLEAN_APK)
            val riskRun = intent.getStringExtra(com.example.aicleanphonestorage.core.data.risk.ApkRiskNavigation.EXTRA_RUN)
            intent.removeExtra(com.example.aicleanphonestorage.core.data.risk.ApkRiskNavigation.EXTRA_RUN)
            homeActions.onFlaggedApkCleanup(riskRun)
        }
        if (intent.getBooleanExtra(NetworkTrafficActivity.EXTRA_REENTER, false)) {
            homeEntryAds.cancelPending()
            permissions.cancel()
            notificationEntry.cancelEntry()
            trafficEntry.beginEntry()
        }
        if (intent.getBooleanExtra(NotificationCleanerActivity.EXTRA_REENTER, false)) {
            homeEntryAds.cancelPending()
            permissions.cancel()
            trafficEntry.cancelEntry()
            notificationEntry.beginEntry()
        }
    }

    private fun handleNotificationIntent(intent: Intent) {
        NotificationLaunchTelemetry.entered(intent)
        val scene = io.docview.push.scene.SceneLandingData.read(intent)
        io.docview.push.scene.SceneLandingData.clear(intent)
        val destination = NotificationNavigation.consume(intent) ?: return
        homeStartup.requested(destination)
        when (destination) {
            NotificationDestination.HOME -> homeActions.cancelPending()
            NotificationDestination.CLEAN -> homeActions.onSmartClean(scene)
            NotificationDestination.NETWORK -> homeActions.onToolSelected(HomeTool.Network, scene)
            NotificationDestination.PHOTOS -> homeActions.onToolSelected(HomeTool.Compress)
            NotificationDestination.UNUSED_FILES -> homeActions.onToolSelected(HomeTool.UnusedFiles)
            NotificationDestination.SCREENSHOTS -> homeActions.onToolSelected(HomeTool.Screenshots, scene)
            NotificationDestination.LARGE_FILES -> homeActions.onToolSelected(HomeTool.LargeFiles, scene)
            NotificationDestination.NOTIFICATION_CLEANER -> homeActions.onToolSelected(HomeTool.Notifications)
            NotificationDestination.APP_MANAGER -> homeActions.onToolSelected(HomeTool.Apps, scene)
            NotificationDestination.VIDEOS -> homeActions.onToolSelected(HomeTool.Videos)
            NotificationDestination.DUPLICATE_PHOTOS -> homeActions.onToolSelected(HomeTool.Similar)
            NotificationDestination.MALWARE -> homeActions.onMalwareScan()
            NotificationDestination.BATTERY -> homeActions.onToolSelected(HomeTool.Battery, scene)
        }
    }

    private fun decorateStartupFeature(destination: NotificationDestination, intent: Intent) {
        sceneHints.transfer(destination, intent)
        homeStartup.forward(destination, intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val notificationConsumed = NotificationLaunchTelemetry.ENTRY_CONSUMED
        outState.putBoolean(notificationConsumed, intent.getBooleanExtra(notificationConsumed, false))
        // Bundle 只保存小型预览模式标记，滚动位置交给 RecyclerView，绝不存入列表或位图。
        HomePreviewSupport.saveSelection(outState, previewSelection)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (this::renderer.isInitialized) renderer.dispose()
        super.onDestroy()
    }
}
