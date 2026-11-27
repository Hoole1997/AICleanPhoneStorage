package com.example.aicleanphonestorage.feature.startup

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.aicleanphonestorage.core.analytics.observeStartupDeparture
import com.example.aicleanphonestorage.core.analytics.whenStartupLandingVisible
import com.example.aicleanphonestorage.core.lifecycle.ForegroundTransitionGuard
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.app.CleanApplication
import com.example.aicleanphonestorage.app.ad.HotStartAdLog
import com.example.aicleanphonestorage.app.ad.AdSdkInitializer
import com.example.aicleanphonestorage.core.permissions.PermissionCoordinator
import com.example.aicleanphonestorage.core.permissions.PermissionFlowViewModel
import com.example.aicleanphonestorage.databinding.ScreenStartupBinding
import com.example.aicleanphonestorage.feature.push.PushPermissionCoordinator
import com.example.aicleanphonestorage.feature.push.NotificationLaunchTelemetry
import com.example.aicleanphonestorage.feature.push.PushPermissionViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.corekit.core.utils.ConfigRemoteManager

/** 冷启动/通知进入首页；热启动在广告结束后仅关闭自身，恢复原 Activity。 */
class StartupActivity : AppCompatActivity() {
    private val model: StartupViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = application as CleanApplication
                StartupViewModel(createSavedStateHandle(), resolveNewUserFlow = {
                    app.container.newUserFlow.eligible() && withContext(Dispatchers.IO) {
                        val key = "new_user_flow_config"
                        try {
                            // SDK 未下发参数时会返回静态 false；先判存在，保持默认开启。
                            // 配置本身是 Boolean，直接调用 getBoolean，不再增加配置包装类。
                            if (!ConfigRemoteManager.isInitialized() || ConfigRemoteManager.getString(key, "").isNullOrEmpty()) true
                            else ConfigRemoteManager.getBoolean(key, true) ?: true
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { true }
                    }
                }, resolveRetention = { app.container.uninstallRetention.checkNow() },
                    prepareColdAds = { awaitForeground -> AdSdkInitializer.prepareColdStartup(awaitForeground) },
                    prepare = { app.languages.ready.await() })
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
    private lateinit var permissions: PermissionCoordinator
    private lateinit var pushPermission: PushPermissionCoordinator
    private lateinit var renderer: StartupRenderer
    private lateinit var ads: StartupAdCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK),
        )
        com.example.aicleanphonestorage.feature.push.ResidentClickTelemetry.consume(intent)
        val incoming = StartupNavigation.read(intent)
        // 在创建 SavedStateHandle 前规范化 Intent，仅允许有界自家通知埋点字段进入状态。
        setIntent(StartupNavigation.startupIntent(this, incoming))
        val binding = ScreenStartupBinding.inflate(layoutInflater)
        setContentView(binding.root)
        renderer = StartupRenderer(binding)
        lifecycleScope.launch {
            val appResources = applicationContext.resources
            val image =
                withContext(Dispatchers.IO) {
                    appResources.getDrawable(R.drawable.startup_background, null)
                }
            binding.startupBackground.setImageDrawable(image)
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            renderer.insets(
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        if (!model.hasEntry()) model.accept(incoming)
        val startupModel = model
        observeStartupDeparture(startupModel.journey, adSubmitted = { startupModel.adSubmitted },
            externalTransition = { ForegroundTransitionGuard.blockedExcept("splash:splash") })
        whenStartupLandingVisible { model.journey.step("splash_visible", updateStage = false) }
        reportNotificationEntry()
        if (model.entry().hotStart) {
            HotStartAdLog.event("startup_created mode=hot restored=${savedInstanceState != null}")
            model.permissionFinished()
        }
        val app = application as CleanApplication
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AdSdkInitializer.groupingConfigReady.collect { revision ->
                    if (revision > 0) try {
                        app.container.groupingReporter.reportCurrent()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { Log.w("BusinessMetrics", "Grouping 分组上报失败，下次启动重试", error) }
                }
            }
        }
        permissions = PermissionCoordinator(this, permissionFlow, app.container.permissionAccess)
        pushPermission =
            PushPermissionCoordinator.attach(
                this,
                app.notificationRuntime,
                pushPermissionModel,
                permissions,
                position = com.example.aicleanphonestorage.feature.push.PushPermissionPosition.SPLASH,
                allowGuide = false,
                canRun = ::canRequestNotificationPermission,
            )
        ads = StartupAdCoordinator(this, binding.root, model)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                pushPermissionModel.state.collect { state ->
                    if (state.completed) model.permissionFinished()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.state.collect { state ->
                    renderer.render(state)
                    if (state.consumed && !isFinishing) finish() else advanceStartup()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 权限返回只恢复当前流程，不能把原通知目标重置为 HOME 或开启另一轮广告。
        if (permissions.onReturnIntent(intent)) return
        com.example.aicleanphonestorage.feature.push.ResidentClickTelemetry.consume(intent)
        val incoming = StartupNavigation.read(intent)
        setIntent(StartupNavigation.startupIntent(this, incoming))
        model.accept(incoming)
        reportNotificationEntry()
        if (incoming.hotStart) model.permissionFinished()
        proceedIfReady()
    }

    private fun reportNotificationEntry() {
        NotificationLaunchTelemetry.entered(model.consumeNotificationEntry())
        // Intent 与 SavedStateHandle 同步清除已消费的埋点快照，只把业务路由交给首页。
        setIntent(StartupNavigation.startupIntent(this, model.entry()))
    }

    private fun proceedIfReady() {
        if (
            isFinishing ||
                !hasWindowFocus() ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        )
            return
        val entry = model.consume() ?: return
        if (entry.hotStart) {
            HotStartAdLog.event("startup_finished destination=caller")
            StartupHotReturn.dispatched(entry.hotReturnKey, model.journey.route("return_to_caller"))
            StartupNavigation.returnToCaller(this, animate = renderer.transitionsEnabled)
        }
        else if (entry.uninstallRetention && model.state.value.retentionAllowed == true) {
            (application as CleanApplication).container.uninstallRetention.recordEntry()
            StartupNavigation.openRetention(this, model.journey.route("retention_offer"))
        }
        else if (model.state.value.newUserFlow == true && entry.launcher)
            StartupNavigation.openDeviceScan(this, model.journey.route("device_scan"))
        else StartupNavigation.openHome(this, entry, animate = renderer.transitionsEnabled,
            trace = model.journey.route("home", entry.destination))
    }

    private fun advanceStartup() {
        if (::pushPermission.isInitialized && canRequestNotificationPermission() && !model.state.value.permissionCompleted) {
            model.journey.step("splash_permission_waiting")
            // 兼容活动重建时已保存的授权结果。请求和排队的恢复都使用同一前置条件。
            if (pushPermissionModel.state.value.completed) model.permissionFinished()
            else {
                pushPermission.onResume()
                pushPermission.drain()
            }
        }
        if (model.state.value.prepared && model.state.value.permissionCompleted) model.startAdPreparation()
        proceedIfReady()
    }

    private fun canRequestNotificationPermission(): Boolean =
        !model.entry().hotStart && model.state.value.prepared && !model.state.value.consumed &&
            !isFinishing && !isDestroyed && hasWindowFocus() &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (this::renderer.isInitialized) {
            renderer.windowFocusChanged(hasFocus)
            if (this::ads.isInitialized) ads.windowFocusChanged(hasFocus)
            if (hasFocus) advanceStartup()
        }
    }

    override fun onResume() {
        super.onResume()
        renderer.start()
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        pushPermission.drain()
    }

    override fun onPause() {
        renderer.stop()
        super.onPause()
    }

    override fun onDestroy() {
        renderer.dispose()
        super.onDestroy()
    }

}
