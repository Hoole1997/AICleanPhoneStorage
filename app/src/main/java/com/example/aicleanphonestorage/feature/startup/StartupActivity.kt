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
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.app.CleanApplication
import com.example.aicleanphonestorage.app.ad.HotStartAdLog
import com.example.aicleanphonestorage.app.ad.AdSdkInitializer
import com.example.aicleanphonestorage.app.ad.ReMaxConsent
import com.example.aicleanphonestorage.core.permissions.PermissionCoordinator
import com.example.aicleanphonestorage.core.permissions.PermissionFlowViewModel
import com.example.aicleanphonestorage.databinding.ScreenStartupBinding
import com.example.aicleanphonestorage.feature.push.PushPermissionCoordinator
import com.example.aicleanphonestorage.feature.push.NotificationLaunchTelemetry
import com.example.aicleanphonestorage.feature.push.PushPermissionViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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
                    prepareColdAds = { awaitForeground -> AdSdkInitializer.prepareColdStartup(app, awaitForeground) },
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
    private var consentStarted = false
    private val windowFocused = MutableStateFlow(false)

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
                    if (state.completed && model.state.value.startupRequestsStarted) model.permissionFinished()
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
            StartupNavigation.returnToCaller(this, animate = renderer.transitionsEnabled)
        }
        else if (entry.uninstallRetention && model.state.value.retentionAllowed == true) {
            (application as CleanApplication).container.uninstallRetention.recordEntry()
            StartupNavigation.openRetention(this)
        }
        else if (model.state.value.newUserFlow == true && entry.launcher)
            StartupNavigation.openDeviceScan(this)
        else StartupNavigation.openHome(this, entry, animate = renderer.transitionsEnabled)
    }

    private fun advanceStartup() {
        gatherConsentIfReady()
        if (::pushPermission.isInitialized && canRequestNotificationPermission() && !model.state.value.permissionCompleted) {
            // 兼容活动重建时已保存的授权结果。请求和排队的恢复都使用同一前置条件。
            if (pushPermissionModel.state.value.completed) model.permissionFinished()
            else {
                pushPermission.onResume()
                pushPermission.drain()
            }
        }
        proceedIfReady()
    }

    private fun canRequestNotificationPermission(): Boolean =
        !model.entry().hotStart && model.state.value.startupRequestsStarted && !model.state.value.consumed &&
            !isFinishing && !isDestroyed && hasWindowFocus() &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    /**
     * UMP 检查发出即并行安排广告与通知权限，可能需要用户操作的两张表单错开。
     */
    private fun gatherConsentIfReady() {
        val state = model.state.value
        if (consentStarted || state.consentCompleted || state.consumed || !state.prepared ||
            isFinishing || isDestroyed || !hasWindowFocus() ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        consentStarted = true
        lifecycleScope.launch {
            Log.d("CleanAds", "Startup consent: started")
            val consentReady = try {
                if (model.entry().hotStart) ReMaxConsent.canRequestAds(this@StartupActivity)
                else ReMaxConsent.request(
                    this@StartupActivity,
                    CONSENT_PREPARATION_TIMEOUT_MS,
                    onCheckStarted = model::consentCheckStarted,
                    onEligibilityChanged = model::consentEligibilityChanged,
                    awaitFormWindow = ::awaitConsentFormWindow,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("CleanAds", "Startup consent invocation failed", error)
                false
            }
            currentCoroutineContext().ensureActive()
            if (!isFinishing && !isDestroyed) {
                Log.d("CleanAds", "Startup consent: ready=$consentReady")
                if (!consentReady || model.entry().hotStart) AdSdkInitializer.onStartupConsentResolved(consentReady)
                model.consentFinished(allowAds = consentReady)
            }
        }
    }

    private suspend fun awaitConsentFormWindow(): Boolean {
        combine(model.state, lifecycle.currentStateFlow, windowFocused) { state, lifecycleState, focused ->
            state.permissionCompleted && lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && focused
        }.first { it }
        return !isFinishing && !isDestroyed
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        windowFocused.value = hasFocus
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

    private companion object {
        const val CONSENT_PREPARATION_TIMEOUT_MS = 4_000L
    }
}
