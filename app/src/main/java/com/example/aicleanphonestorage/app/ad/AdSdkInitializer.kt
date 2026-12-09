package com.example.aicleanphonestorage.app.ad

import android.app.Application
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.aicleanphonestorage.BuildConfig
import com.example.aicleanphonestorage.app.CleanApplication
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime
import com.google.firebase.FirebaseApp
import com.remax.ads.AdFormat
import com.remax.ads.Platform
import com.remax.ads.ReMax
import com.remax.config.remote.ConfigSource
import com.remax.config.remote.FirebaseSource
import com.remax.config.remote.RemoteConfig
import io.docview.push.NotificationRuntimeOwner
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import net.corekit.core.controller.ChannelUserController
import net.corekit.core.utils.ConfigRemoteManager
import java.util.concurrent.atomic.AtomicBoolean

internal enum class AdInitializationState { IDLE, INITIALIZING, READY, FAILED, CANCELLED }

/** 应用进程持有 ReMax 实例；UI 只负责按位置请求库存和展示。 */
internal object AdSdkInitializer {
    private const val TAG = "CleanAds"
    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow(AdInitializationState.IDLE)
    val state = current.asStateFlow()
    var ads: ReMax? = null
        private set
    private var debugBlockedPlatforms: Set<Platform> = emptySet()
    private val blockedPlatforms = MutableStateFlow<Set<Platform>>(emptySet())
    private val paid = MutableStateFlow(false)
    private val warmup = AdInventoryWarmup()
    private val appliedConfig = MutableStateFlow(0L)
    private val remoteRevision = MutableStateFlow(0L)
    // 只在 SDK 激活远程参数后发出版本，启动页订阅；不新增 SDK 回调、不轮询、不触发后台上报。
    val groupingConfigReady = combine(remoteRevision, AdAnalytics.ready) { revision, ready ->
        if (ready) revision else 0L
    }

    fun initialize(application: Application) {
        if (started.getAndSet(true)) {
            Log.i(TAG, "SDK initialization: already started, state=${current.value}")
            return
        }
        current.value = AdInitializationState.INITIALIZING
        Log.i(TAG, "SDK initialization: STARTED (${BuildConfig.FLAVOR}/${BuildConfig.BUILD_TYPE})")
        val telemetryReady = kotlinx.coroutines.CompletableDeferred<Boolean>()
        scope.launch {
            var ready = false
            try {
                AdAnalytics.initialize(application)
                ready = AdAnalytics.isThinkingDataReady()
                Log.i(TAG, "Analytics initialization: READY")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                Log.w(TAG, "Analytics initialization unavailable")
            } finally {
                telemetryReady.complete(ready)
            }
        }
        DeviceRiskRuntime.initialize(application, telemetryReady, ::applyPlatformRestrictions)
        scope.launch {
            try {
                withTimeoutOrNull(5_000L) { telemetryReady.await() }
                ChannelUserController.setDefaultChannel(BuildConfig.DEFAULT_USER_CHANNEL)
                ChannelUserController.addChannelChangeListener(object : ChannelUserController.ChannelChangeListener {
                    override fun onChannelChanged(
                        oldChannel: ChannelUserController.UserChannelType,
                        newChannel: ChannelUserController.UserChannelType,
                    ) {
                        paid.value = newChannel == ChannelUserController.UserChannelType.PAID
                    }
                })
                paid.value = ChannelUserController.isPaidChannel()
                val firebase = if (FirebaseApp.getApps(application).isNotEmpty()) FirebaseSource(application) else null
                if (firebase != null) {
                    // Core 负责唯一一次 Firebase 拉取；ReMax 读取同一份已激活的配置。
                    ConfigRemoteManager.setOnConfigUpdatedCallback { refreshConfiguration(application) }
                    ConfigRemoteManager.initialize()
                }
                refreshConfiguration(application)

                ReMax.logEnabled = BuildConfig.DEBUG
                val base = AdConfiguration.base
                var appliedPaid = paid.value
                val remote = RemoteConfig(
                    application,
                    base = base,
                    paid = appliedPaid,
                    source = object : ConfigSource {
                        override fun read(key: String): String? = firebase?.read(key)
                        override suspend fun refresh() {
                            // 没有 Firebase 时，ReMax 的后台刷新走失败回退，保留此前的有效缓存。
                            checkNotNull(firebase) { "Firebase Remote Config unavailable" }
                            if (ConfigRemoteManager.isInitialized()) return
                            // 失败或超时保留 ReMax 缓存，不把激活前缺失的值误认为线上清空。
                            check(withTimeoutOrNull(5_000L) { remoteRevision.first { it > 0 } } != null) {
                                "Core Firebase config not activated"
                            }
                        }
                    },
                )
                remote.start()
                applyPlatformRestrictions(DeviceRiskRuntime.blockedPlatforms.value)
                val combinedConfig = combine(remote.config, blockedPlatforms) { cfg, blocked ->
                    if (cfg.blockedPlatforms == blocked) cfg else cfg.copy(blockedPlatforms = blocked)
                }.stateIn(
                    scope,
                    SharingStarted.Eagerly,
                    remote.config.value.copy(blockedPlatforms = blockedPlatforms.value),
                )
                val sdk = ReMax.initialize(
                    application,
                    combinedConfig,
                    ReMaxEventSink(application),
                )
                ads = sdk
                current.value = AdInitializationState.READY
                Log.i(TAG, "SDK initialization: READY ReMax ${ReMax.VERSION}")
                startWarmup(sdk)
                // 回调可能在初始化过程中到达，收集最新版本也覆盖该时间段。
                combine(remoteRevision, paid) { revision, channel -> revision to channel }.collect { (revision, channel) ->
                    try {
                        val channelChanged = channel != appliedPaid
                        if (revision > 0) remote.apply(channel)
                        else if (channelChanged) remote.refresh(paid = channel)
                        else return@collect
                        appliedPaid = channel
                        if (channelChanged) warmup.reset()
                        appliedConfig.value++
                    }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { Log.w(TAG, "SDK remote configuration not applied", error) }
                }
            } catch (error: CancellationException) {
                current.value = AdInitializationState.CANCELLED
                Log.w(TAG, "SDK initialization: CANCELLED", error)
                throw error
            } catch (error: Exception) {
                current.value = AdInitializationState.FAILED
                Log.e(TAG, "SDK initialization: FAILED", error)
            }
        }
    }

    private fun startWarmup(sdk: ReMax) {
        scope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // 远程配置晚于初始化时，重新评估各类型的可用单元。回前台沿用已请求的库存。
                appliedConfig.collectLatest {
                    // 让启动页先处理已就绪状态，再调度 SDK 自己的异步库存加载。
                    yield()
                    requestWarmup(sdk)
                }
            }
        }
    }

    /** 前台启动时提交各类型预请求。开屏展示阶段观察已有库存。 */
    suspend fun prepareColdStartup(awaitForeground: suspend () -> Unit): AdEntrySkip? {
        val sdk = awaitReady() ?: return AdEntrySkip.SDK_UNAVAILABLE
        // ReMax 先应用本地配置与缓存，缺省点位立即具备加载资格。
        awaitForeground()
        currentCoroutineContext().ensureActive()

        val submitted = requestWarmup(sdk)
        val slot = sdk.appOpen("splash")
        // 已明确关闭的位置无需向 SDK 登记等待重开的预请求。
        if (sdk.config.isSlotExplicitlyDisabled("splash")) return AdEntrySkip.SLOT_DISABLED
        if (AdFormat.OPEN !in submitted && !slot.isReady()) slot.load()
        Log.d(TAG, "Startup splash: early request dispatched")
        return null
    }

    private fun requestWarmup(sdk: ReMax): Set<AdFormat> = warmup.request(sdk.config) { format, position ->
        try {
            val slot = when (format) {
                AdFormat.OPEN -> sdk.appOpen(position)
                AdFormat.INTERSTITIAL -> sdk.interstitial(position)
                AdFormat.NATIVE -> sdk.native(position)
                AdFormat.REWARDED -> sdk.rewarded(position)
                AdFormat.BANNER -> return@request false
            }
            slot.load()
            Log.d(TAG, "Ad warmup requested: format=${format.wire} slot=$position")
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Ad warmup failed: format=${format.wire} slot=$position", error)
            false
        }
    }

    suspend fun awaitReady(): ReMax? {
        state.first { it != AdInitializationState.IDLE && it != AdInitializationState.INITIALIZING }
        return ads
    }

    fun setDebugBlockedPlatforms(platforms: Set<Platform>) {
        val blocked = platforms.toSet()
        if (blocked == debugBlockedPlatforms) return
        debugBlockedPlatforms = blocked
        applyPlatformRestrictions(DeviceRiskRuntime.blockedPlatforms.value)
    }

    // ReMax 替换整组屏蔽平台。XM、调试筛选和 SDK 初始化均在主线程使用同一出口。
    private fun applyPlatformRestrictions(riskBlocked: Set<Platform>) {
        val blocked = riskBlocked + debugBlockedPlatforms
        blockedPlatforms.value = blocked
        ads?.updateConfig { current ->
            if (current.blockedPlatforms == blocked) current else current.copy(blockedPlatforms = blocked)
        }
    }

    private fun refreshConfiguration(application: Application) {
        scope.launch {
            if (ConfigRemoteManager.isInitialized()) remoteRevision.value += 1
            DeviceRiskRuntime.refreshPolicy(application)
            val push = (application as? NotificationRuntimeOwner)?.notificationRuntime
            push?.refreshScenePushConfig()
            (application as? CleanApplication)?.container?.uninstallRetention?.refresh()
            push?.refreshAlarmSchedule()
        }
    }
}
