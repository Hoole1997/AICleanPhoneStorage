package com.example.aicleanphonestorage.feature.startup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.aicleanphonestorage.app.ad.AdEntryAttempt
import com.example.aicleanphonestorage.app.ad.AdEntrySkip
import com.example.aicleanphonestorage.core.analytics.BusinessTelemetry
import com.example.aicleanphonestorage.core.analytics.EventSink
import com.example.aicleanphonestorage.core.analytics.StartupJourney
import com.example.aicleanphonestorage.core.analytics.StartupSource
import com.remax.ads.AdFormat
import io.docview.push.NotificationDestination
import com.example.aicleanphonestorage.feature.push.NotificationClickContext
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

internal data class StartupEntry(
    val destination: NotificationDestination,
    val previewMode: String? = null,
    val hotStart: Boolean = false,
    val notification: NotificationClickContext? = null,
    val launcher: Boolean = false,
    val uninstallRetention: Boolean = false,
    val scene: io.docview.push.scene.SceneLandingData? = null,
    val notificationEntry: Boolean = false,
    val deviceScanRestore: Boolean = false,
    val hotReturnKey: String? = null,
) {
    fun source() = when {
        hotStart -> StartupSource.HOT_SPLASH
        uninstallRetention -> StartupSource.RETENTION
        deviceScanRestore -> StartupSource.SCAN_RESTORE
        notification?.origin == "resident" -> StartupSource.RESIDENT
        notificationEntry || notification != null -> StartupSource.NOTIFICATION
        launcher -> StartupSource.LAUNCHER
        else -> StartupSource.OTHER
    }
}

internal data class StartupState(
    val prepared: Boolean = false,
    val permissionCompleted: Boolean = false,
    /** SDK 已完成前置接线并提交加载，或本轮无需加载。 */
    val adPreparationCompleted: Boolean = false,
    val adCompleted: Boolean = false,
    val minimumStayComplete: Boolean = false,
    val consumed: Boolean = false,
    val adWaitDeadline: StartupAdWaitDeadline? = null,
    val newUserFlow: Boolean? = false,
    val retentionAllowed: Boolean? = false,
) {
    val ready: Boolean
        get() = prepared && permissionCompleted && adPreparationCompleted && adCompleted && minimumStayComplete
}

internal enum class StartupAdWaitEnd { OFFLINE, TIME_LIMIT, HOST_PAUSED }

internal data class StartupAdWaitDeadline(val requestId: Long, val reason: StartupAdWaitEnd)

/** 冷启动协调广告准备与通知权限；全屏展示在窗口恢复后提交。 */
internal class StartupViewModel(
    private val saved: SavedStateHandle,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val resolveNewUserFlow: (suspend () -> Boolean)? = null,
    private val resolveRetention: (suspend () -> Boolean)? = null,
    val adWaitMillis: Long = 10_000L,
    private val prepareColdAds: (suspend (awaitForeground: suspend () -> Unit) -> AdEntrySkip?)? = null,
    startupTelemetry: EventSink = BusinessTelemetry,
    prepare: suspend () -> Unit,
) : ViewModel() {
    // 展示阶段从有焦点的首帧开始，前置 SDK 接线时间计入广告预算。
    private var adStartedAt: Long? = null
    private var minimumStayJob: Job? = null
    private var sequence = 0L
    private var requestId: Long? = null
    private var adEntry: AdEntryAttempt? = null
    val journey = StartupJourney(saved, clock, startupTelemetry)
    val adSubmitted get() = submitted && requestId != null
    private var cleared = false
    private val visible = MutableStateFlow(false)
    private val loadingVisible = MutableStateFlow(false)
    private val network = MutableStateFlow(StartupNetworkState.UNKNOWN)
    private var coldPreparationJob: Job? = null
    private var coldPreparationElapsedMillis = 0L
    private var submitted = false
    private var adWaitJob: Job? = null
    private var offlineJob: Job? = null
    private var routeJob: Job? = null
    private val current = MutableStateFlow(StartupState(consumed = saved[CONSUMED] ?: false,
        newUserFlow = if (resolveNewUserFlow == null) false else null,
        retentionAllowed = if (resolveRetention == null) false else null))
    val state = current.asStateFlow()

    init {
        require(adWaitMillis > 0)
        // 应用级语言恢复已自行限时；广告等待和旋转不取消这次准备，不在这里截断 SDK 请求。
        viewModelScope.launch {
            try {
                prepare()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 准备失败保留系统默认，继续正常启动。
                journey.step("splash_prepare_fallback")
            }
            journey.step("splash_prepared")
            current.value = current.value.copy(prepared = true)
        }
    }

    fun accept(entry: StartupEntry) {
        if (entry.previewMode == null) {
            if (current.value.consumed || journey.trace == null) {
                val metadata = entry.notification?.let { notification ->
                    buildMap {
                        put("from_background", notification.fromBackground)
                        notification.triggerSource?.let { put("trigger_source", it) }
                    }
                }.orEmpty()
                journey.begin(entry.source(), entry.destination, metadata)
                if (current.value.prepared) journey.step("splash_prepared")
            } else journey.retarget(entry.destination, entry.source())
        }
        saved[HOT_RETURN_KEY] = entry.hotReturnKey
        saved[DESTINATION] = entry.destination.key
        saved[PREVIEW] = entry.previewMode
        saved[HOT_START] = entry.hotStart
        saved[LAUNCHER] = entry.launcher
        saved[RETENTION] = entry.uninstallRetention
        saved["startup.scene.code"] = entry.scene?.code
        saved["startup.scene.reference"] = entry.scene?.reference
        saved["startup.scene.time"] = entry.scene?.occurredAt
        saved["startup.scene.percent"] = entry.scene?.batteryPercent
        saved["startup.scene.duration"] = entry.scene?.chargeDurationMs
        // 新通知/快捷入口可以在配置检查挂起时替换目标；取消旧检查，但不重启正在展示的开屏。
        routeJob?.cancel()
        routeJob = null
        // 只保存有界基本字段，供广告/权限等待期间的页面重建使用，不保存 Notification/完整 Intent。
        saveNotification(entry.notification)
        // 等待中的新通知只更新目标；已交接后的新入口才开启下一次广告请求。
        if (current.value.consumed) {
            stopAdWait()
            submitted = false
            minimumStayJob?.cancel()
            adStartedAt = null
            coldPreparationElapsedMillis = 0L
            adEntry = null
            saved[CONSUMED] = false
            requestId = null
            current.value =
                StartupState(
                    prepared = current.value.prepared,
                    permissionCompleted = current.value.permissionCompleted,
                    adPreparationCompleted = current.value.adPreparationCompleted,
                    newUserFlow = if (resolveNewUserFlow == null) false else null,
                    retentionAllowed = if (resolveRetention == null) false else null,
                )
        } else current.value = current.value.copy(newUserFlow = if (resolveNewUserFlow == null) false else null,
            retentionAllowed = if (resolveRetention == null) false else null)
    }

    private fun saveNotification(notification: NotificationClickContext?) {
        saved["startup.notification.origin"] = notification?.origin
        saved["startup.notification.title"] = notification?.content?.bounded()?.title
        saved["startup.notification.text"] = notification?.content?.bounded()?.text
        saved["startup.notification.background"] = notification?.fromBackground
        saved["startup.notification.trigger_source"] = notification?.triggerSource
    }

    /** 启动页优先消费点击快照；不依赖广告/权限进度，重建及后续首页不再重复计数，业务目标保留。 */
    fun consumeNotificationEntry(): NotificationClickContext? {
        val notification = entry().notification ?: return null
        saveNotification(null)
        return notification
    }

    fun hasEntry() = saved.contains(DESTINATION)

    fun entry() = StartupEntry(
        NotificationDestination.fromKey(saved[DESTINATION]), saved[PREVIEW], saved[HOT_START] ?: false,
        NotificationClickContext.create(saved["startup.notification.origin"], saved["startup.notification.title"],
            saved["startup.notification.text"], saved["startup.notification.background"] ?: true,
            saved["startup.notification.trigger_source"]),
        launcher = saved[LAUNCHER] ?: false,
        uninstallRetention = saved[RETENTION] ?: false,
        hotReturnKey = saved[HOT_RETURN_KEY],
        scene = saved.get<Int>("startup.scene.code")?.let { code ->
            io.docview.push.scene.SceneLandingData(code, saved.get<String>("startup.scene.reference").orEmpty(),
                saved["startup.scene.time"] ?: 0, saved["startup.scene.percent"], saved["startup.scene.duration"])
        },
    )

    fun permissionFinished() {
        if (cleared || current.value.permissionCompleted) return
        if (!entry().hotStart) journey.step("splash_permission_ready")
        current.value = current.value.copy(permissionCompleted = true)
    }

    fun startAdPreparation() {
        if (cleared || current.value.consumed || current.value.adPreparationCompleted || coldPreparationJob?.isActive == true) return
        val preparation = prepareColdAds
        val attempt = adAttempt()
        if (entry().hotStart || preparation == null) {
            current.value = current.value.copy(adPreparationCompleted = true)
            return
        }
        journey.step("splash_ad_preparing")
        coldPreparationJob = viewModelScope.launch {
            val startedAt = clock()
            val skip = try { prepareColdAdsWithinBudget(preparation) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { AdEntrySkip.HOST_ERROR }
            val elapsed = (clock() - startedAt).coerceIn(0L, adWaitMillis)
            coldPreparationElapsedMillis = elapsed
            if (skip != null || elapsed >= adWaitMillis) {
                val reason = skip ?: AdEntrySkip.STARTUP_TIMEOUT
                attempt.skip(reason)
                journey.step("splash_ad_preparation_skipped", mapOf("reason" to reason.wire))
                skipAd()
            }
            if (!current.value.adCompleted) journey.step("splash_ad_prepared")
            current.value = current.value.copy(adPreparationCompleted = true)
        }
    }

    // 冷启动准备与展示共用一次机会，权限弹窗、重建和到期回调不会各自创建记录。
    fun adAttempt(): AdEntryAttempt = adEntry ?: AdEntryAttempt(
        "splash", AdFormat.OPEN, if (entry().hotStart) "hot" else "cold", clock = clock,
        startupId = journey.activeId,
    ).also { adEntry = it }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun prepareColdAdsWithinBudget(
        prepare: suspend (awaitForeground: suspend () -> Unit) -> AdEntrySkip?,
    ): AdEntrySkip? {
        val result = withTimeoutOrNull(adWaitMillis.milliseconds) {
            coroutineScope {
                val preload = async {
                    Preparation(prepare {
                        // 通知系统弹窗可让宿主暂停，STARTED 的页面仍可继续后台广告请求。
                        loadingVisible.first { it }
                    })
                }
                val offline = async {
                    combine(visible, network) { foreground, status -> foreground && status == StartupNetworkState.OFFLINE }
                        .distinctUntilChanged()
                        .transformLatest { offline ->
                            if (offline) {
                                delay(OFFLINE_WAIT_MS.milliseconds)
                                emit(Preparation(AdEntrySkip.STARTUP_OFFLINE))
                            }
                        }.first()
                }
                try {
                    select {
                        preload.onAwait { it }
                        offline.onAwait { it }
                    }
                } finally {
                    preload.cancel()
                    offline.cancel()
                }
            }
        }
        return if (result == null) AdEntrySkip.STARTUP_TIMEOUT else result.skip
    }

    private data class Preparation(val skip: AdEntrySkip?)

    /** 前置准备失败时结束广告等待，继续处理通知权限与页面路由。 */
    fun skipAd() {
        if (cleared || requestId != null || current.value.consumed || current.value.adCompleted) return
        current.value = current.value.copy(adCompleted = true, minimumStayComplete = true)
    }

    fun canRequestAd() =
        !cleared &&
            current.value.prepared &&
            current.value.permissionCompleted &&
            current.value.adPreparationCompleted &&
            !current.value.consumed &&
            !current.value.adCompleted &&
            requestId == null

    fun beginAd(): Long? {
        if (!canRequestAd()) return null
        val startedAt = clock() - if (entry().hotStart) 0L else coldPreparationElapsedMillis
        adStartedAt = startedAt
        val id = ++sequence
        requestId = id
        submitted = false
        journey.step("splash_ad_waiting")
        adWaitJob = viewModelScope.launch {
            delay((adWaitMillis - (clock() - startedAt)).coerceAtLeast(0))
            requestEndOfWait(id, StartupAdWaitEnd.TIME_LIMIT)
        }
        refreshOfflineWait()
        return id
    }

    fun loadingVisibilityChanged(value: Boolean) {
        loadingVisible.value = value
    }

    fun visibilityChanged(value: Boolean) {
        visible.value = value
        if (!value) network.value = StartupNetworkState.UNKNOWN
        refreshOfflineWait()
    }

    fun networkChanged(value: StartupNetworkState) {
        network.value = value
        refreshOfflineWait()
    }

    fun isAdRequestActive(id: Long) = !cleared && requestId == id && !current.value.consumed

    fun canPresentAd(id: Long): Boolean {
        val startedAt = adStartedAt ?: return false
        // 主线程事件延迟时仍按单调时钟判断，不能先提交再执行已到期的计时回调。
        return isAdRequestActive(id) && current.value.adWaitDeadline == null && clock() - startedAt < adWaitMillis
    }

    private fun refreshOfflineWait() {
        val id = requestId
        if (cleared || !visible.value || network.value != StartupNetworkState.OFFLINE || submitted || id == null ||
            current.value.adWaitDeadline != null) {
            offlineJob?.cancel()
            offlineJob = null
            return
        }
        if (offlineJob?.isActive == true) return
        offlineJob = viewModelScope.launch {
            delay(OFFLINE_WAIT_MS)
            if (visible.value && network.value == StartupNetworkState.OFFLINE) requestEndOfWait(id, StartupAdWaitEnd.OFFLINE)
        }
    }

    private fun requestEndOfWait(id: Long, reason: StartupAdWaitEnd) {
        if (!isAdRequestActive(id) || current.value.adWaitDeadline != null || submitted) return
        current.value = current.value.copy(adWaitDeadline = StartupAdWaitDeadline(id, reason))
    }

    fun adHostPaused(id: Long) = requestEndOfWait(id, StartupAdWaitEnd.HOST_PAUSED)

    /** 已提交的广告由 SDK 收尾，只停止提交前的计时。 */
    fun adSubmitted(id: Long) {
        if (!isAdRequestActive(id)) return
        submitted = true
        journey.step("splash_ad_submitted")
        stopAdWait()
        current.value = current.value.copy(adWaitDeadline = null)
    }

    /** 先作废请求再同步取消工作，迟到回调不能抢在清理前导航。 */
    fun adWaitReleased(id: Long, cancelWork: () -> Unit = {}) {
        if (!isAdRequestActive(id) || current.value.adWaitDeadline?.requestId != id) return
        requestId = null
        val reason = current.value.adWaitDeadline?.reason
        journey.step("splash_ad_released", reason?.let { mapOf("reason" to it.name.lowercase()) }.orEmpty())
        stopAdWait()
        try {
            cancelWork()
        } finally {
            current.value = current.value.copy(adCompleted = true, minimumStayComplete = true, adWaitDeadline = null)
        }
    }

    private fun stopAdWait() {
        adWaitJob?.cancel()
        adWaitJob = null
        offlineJob?.cancel()
        offlineJob = null
    }

    fun adFinished(id: Long) {
        if (!isAdRequestActive(id)) return
        val startedAt = adStartedAt ?: return
        requestId = null
        stopAdWait()
        // SDK 立即回调时仍展示启动页至少 3 秒；真实广告已经耗时足够则无需再等。
        val remaining = (MINIMUM_STAY_MS - (clock() - startedAt).coerceAtLeast(0)).coerceAtLeast(0)
        journey.step("splash_ad_finished")
        if (remaining > 0) journey.step("splash_minimum_stay")
        current.value =
            current.value.copy(adCompleted = true, minimumStayComplete = remaining == 0L, adWaitDeadline = null)
        if (remaining > 0) {
            // 单次延迟，无轮询；等待期间循环进度继续，不干预 SDK 本身的广告展示。
            minimumStayJob =
                viewModelScope.launch {
                    delay(remaining)
                    current.value = current.value.copy(minimumStayComplete = true)
                }
        }
    }

    fun consume(): StartupEntry? {
        if (cleared || !current.value.ready || current.value.consumed) return null
        // 仅真实桌面入口有资格；通知和热启动保持原业务路由。开屏结束后读取远程参数，
        // 不在广告展示时启动设备扫描，也不让磁盘/配置读取阻塞主线程。
        if (current.value.newUserFlow == null || current.value.retentionAllowed == null) {
            journey.step("splash_route_resolving")
            if (routeJob?.isActive != true) routeJob = viewModelScope.launch {
                val target = entry()
                val retention = try { target.uninstallRetention && resolveRetention?.invoke() == true }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { false }
                val enabled = try {
                    !target.uninstallRetention && target.launcher && !target.hotStart && target.previewMode == null && resolveNewUserFlow?.invoke() == true
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { false } // 持久化状态无法读取时不重复触发首次引导。
                current.value = current.value.copy(newUserFlow = enabled, retentionAllowed = retention)
            }
            return null
        }
        saved[CONSUMED] = true
        current.value = current.value.copy(consumed = true)
        return entry()
    }

    override fun onCleared() {
        if (requestId == null) {
            adEntry?.skip(if (canRequestAd()) AdEntrySkip.WINDOW_UNAVAILABLE else AdEntrySkip.HOST_DESTROYED)
        }
        cleared = true
        requestId = null
        adStartedAt = null
        minimumStayJob?.cancel()
        stopAdWait()
        routeJob?.cancel()
    }

    private companion object {
        const val MINIMUM_STAY_MS = 3_000L
        const val OFFLINE_WAIT_MS = 3_000L
        const val DESTINATION = "startup.destination"
        const val PREVIEW = "startup.preview"
        const val HOT_START = "startup.hot"
        const val LAUNCHER = "startup.launcher"
        const val RETENTION = "startup.retention"
        const val CONSUMED = "startup.consumed"
        const val HOT_RETURN_KEY = "startup.hot.return"
    }
}
