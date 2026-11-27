package com.example.aicleanphonestorage.feature.onboarding

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.aicleanphonestorage.core.analytics.StartupTrace
import com.example.aicleanphonestorage.core.analytics.observeStartupDeparture
import com.example.aicleanphonestorage.core.analytics.startupLandingJourney
import com.example.aicleanphonestorage.core.analytics.whenStartupLandingVisible
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.app.CleanApplication
import com.example.aicleanphonestorage.app.ad.InterstitialActions
import com.example.aicleanphonestorage.app.ad.InterstitialPlacements
import com.example.aicleanphonestorage.databinding.ScreenDeviceScanBinding
import com.example.aicleanphonestorage.feature.startup.StartupEntry
import com.example.aicleanphonestorage.feature.startup.StartupNavigation
import io.docview.push.NotificationDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 独立竖屏 Activity；设备读取、渲染、持久化和广告分别负责，不扩充首页职责。 */
class DeviceScanActivity : AppCompatActivity() {
    private val model: DeviceScanViewModel by viewModels {
        viewModelFactory { initializer {
            val container = (application as CleanApplication).container
            DeviceScanViewModel(createSavedStateHandle(), container.deviceInfoSource, container.newUserFlow)
        } }
    }
    private lateinit var renderer: DeviceScanRenderer
    private lateinit var ads: InterstitialActions
    private var navigating = false
    private val journey by lazy { startupLandingJourney() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        journey.adopt(StartupTrace.read(intent))
        observeStartupDeparture(journey)
        // 进程死亡后从系统任务栈恢复时也回启动页，由持久化阶段决定是否再次扫描。
        // 若已进入插屏，直接恢复首页，不重放那次点击或广告。
        if (model.processRestored) {
            navigating = true
            lifecycleScope.launch {
                val pending = try { (application as CleanApplication).container.newUserFlow.eligible() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { false }
                if (pending) {
                    journey.exit("device_scan_restart", terminal = true)
                    startActivity(StartupNavigation.startupIntent(this@DeviceScanActivity,
                        StartupEntry(NotificationDestination.HOME, launcher = true, deviceScanRestore = true)))
                    finish()
                } else {
                    journey.step("device_scan_resume_home")
                    StartupNavigation.openHome(this@DeviceScanActivity, StartupEntry(NotificationDestination.HOME),
                        false, trace = journey.route("home", NotificationDestination.HOME))
                }
            }
            return
        }
        enableEdgeToEdge(SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK))
        val binding = ScreenDeviceScanBinding.inflate(layoutInflater)
        setContentView(binding.root)
        whenStartupLandingVisible { journey.land("device_scan") }
        val footerGutter = resources.getDimensionPixelSize(R.dimen.new_user_footer_horizontal_padding)
        val footerBottom = resources.getDimensionPixelSize(R.dimen.new_user_footer_bottom_padding)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // 上方视口处理状态栏，固定操作区处理导航栏；重复分发时始终从设计尺寸计算。
            binding.scanScroll.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            binding.scanFooter.updatePadding(
                left = footerGutter + bars.left,
                right = footerGutter + bars.right,
                bottom = footerBottom + bars.bottom,
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        renderer = DeviceScanRenderer(binding)
        ads = InterstitialActions(this)
        ads.register(START_CLEAN) {
            journey.step("device_scan_interstitial_released")
            model.adFinished()
        }
        binding.scanAction.setOnClickListener {
            val state = model.state.value
            if (state.engineFailed) {
                journey.step("device_scan_retry")
                model.retry()
            } else if (state.complete && !state.continuing) {
                journey.step("device_scan_start_clean")
                model.startClean()
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.state.collect {
                    renderer.render(it)
                    when {
                        it.engineFailed -> journey.step("device_scan_failed")
                        it.savingFailed -> journey.step("device_scan_save_failed")
                        it.complete -> journey.step("device_scan_ready")
                    }
                    continueIfReady()
                }
            }
        }
    }

    private fun continueIfReady() {
        if (navigating || isFinishing || isDestroyed || !hasWindowFocus() ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !this::ads.isInitialized) return
        if (model.state.value.navigateHome) {
            navigating = true
            StartupNavigation.openHome(this, StartupEntry(NotificationDestination.HOME),
                android.animation.ValueAnimator.areAnimatorsEnabled(), trace = journey.route("home", NotificationDestination.HOME))
        } else if (!ads.busy && model.takeAdRequest()) {
            journey.step("device_scan_interstitial_requested")
            ads.run(START_CLEAN, START_CLEAN, startupId = journey.activeId)
        }
    }

    override fun onResume() {
        super.onResume()
        if (this::renderer.isInitialized) {
            renderer.resumed(true)
            model.foreground()
            continueIfReady()
        }
    }

    override fun onPause() {
        if (this::renderer.isInitialized) renderer.resumed(false)
        model.background()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (this::renderer.isInitialized) {
            renderer.windowFocus(hasFocus)
            if (hasFocus) continueIfReady()
        }
    }

    override fun onDestroy() {
        if (this::renderer.isInitialized) renderer.dispose()
        super.onDestroy()
    }

    internal companion object { const val START_CLEAN = InterstitialPlacements.NEW_USER_START_CLEAN }
}
