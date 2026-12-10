package com.example.aicleanphonestorage.app.ad

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.example.aicleanphonestorage.app.ad.renderer.ReMaxNativeRenderer
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime
import com.example.aicleanphonestorage.core.lifecycle.ForegroundTransitionGuard
import com.remax.ads.AdDisplayListener
import com.remax.ads.AdErrorReason
import com.remax.ads.AdFailure
import com.remax.ads.AdTarget
import com.remax.ads.ReMax
import com.remax.ads.ShowResult
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val NATIVE_PREPARATION_TIMEOUT = 5.seconds
private val INTERSTITIAL_PREPARATION_TIMEOUT = 15.seconds
private const val WINDOW_RECOVERY_TIMEOUT_MS = 1_000L

private fun remainingMillis(deadlineMs: Long): Long =
    (deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

internal fun FragmentActivity.loadNative(
    positionName: String,
    container: ViewGroup,
    attempt: AdEntryAttempt,
    call: (Boolean) -> Unit,
) = lifecycleScope.launch {
    val shown = try {
        showNative(positionName, container, attempt)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("CleanAds", "Native request failed: slot=$positionName", error)
        attempt.skip(AdEntrySkip.HOST_ERROR)
    }
    // 容器可能在 SDK 调用中同步换了所有者。旧请求不得更新它的可见性。
    currentCoroutineContext().ensureActive()
    container.isVisible = shown
    call(shown)
}

private suspend fun FragmentActivity.showNative(position: String, container: ViewGroup, attempt: AdEntryAttempt): Boolean {
    val deadline = SystemClock.elapsedRealtime() + NATIVE_PREPARATION_TIMEOUT.inWholeMilliseconds
    val ads = withTimeoutOrNull(remainingMillis(deadline)) {
        awaitAds(position, attempt)
    } ?: return attempt.skip(attempt.timeoutReason)
    val native = ads.native(position)
    attempt.timeoutReason = AdEntrySkip.INVENTORY_TIMEOUT
    val failure = withTimeoutOrNull(remainingMillis(deadline)) {
        native.awaitPresentableInventoryFailure()
    }
    if (failure == AdEntrySkip.SLOT_DISABLED) return attempt.skip(AdEntrySkip.SLOT_DISABLED)
    if (native.isReady()) {
        val windowReady = withTimeoutOrNull(remainingMillis(deadline).coerceAtLeast(WINDOW_RECOVERY_TIMEOUT_MS)) {
            awaitPresentationWindow(attempt, container)
        } == true
        if (!windowReady) return attempt.skip(attempt.timeoutReason)
    }
    currentCoroutineContext().ensureActive()
    if (!canPresentAdIn(container)) return attempt.skip(AdEntrySkip.WINDOW_UNAVAILABLE)
    // 无库存或等待超时仍交给 SDK show()，由 SDK 统一记录本次 ad_position 与 ad_show_fail。
    return native.show(AdTarget.Native(this, container, ReMaxNativeRenderer), object : AdDisplayListener {
        override fun onError(failure: AdFailure) {
            // SDK 替换旧广告也会触发释放回调。容器的主动释放由页面协调器管理。
            if (failure.reason != AdErrorReason.RELEASED_BEFORE_IMPRESSION) container.visibility = View.GONE
        }
    }).also { attempt.handOff(it) } is ShowResult.Submitted
}

internal fun FragmentActivity.loadInterstitial(positionName: String, startupId: String? = null, call: (Boolean) -> Unit) =
    launchInterstitialRequest(positionName, call, startupId) { loading, attempt ->
        // SDK 就绪、库存与窗口焦点共用同一段插屏准备预算。
        val deadline = SystemClock.elapsedRealtime() + INTERSTITIAL_PREPARATION_TIMEOUT.inWholeMilliseconds
        val ads = withTimeoutOrNull(remainingMillis(deadline)) {
            awaitAds(positionName, attempt)
        } ?: return@launchInterstitialRequest attempt.skip(attempt.timeoutReason)
        val interstitial = ads.interstitial(positionName)
        val initialWindow = withTimeoutOrNull(remainingMillis(deadline)) {
            awaitPresentationWindow(attempt)
        } == true
        if (!initialWindow) return@launchInterstitialRequest attempt.skip(attempt.timeoutReason)
        attempt.timeoutReason = AdEntrySkip.INVENTORY_TIMEOUT
        val inventoryWaitMs = remainingMillis(deadline)
        val failure = if (inventoryWaitMs > 0L) {
            if (!interstitial.isReady()) {
                loading.show()
                attempt.loadingShown = loading.isShowing
            }
            withTimeoutOrNull(inventoryWaitMs) {
                interstitial.awaitPresentableInventoryFailure()
            }
        } else null
        loading.hide()
        if (failure == AdEntrySkip.SLOT_DISABLED) return@launchInterstitialRequest attempt.skip(AdEntrySkip.SLOT_DISABLED)
        // 关闭加载框后焦点异步回到宿主窗口；即使准备预算耗尽，也留短暂窗口恢复焦点再交由 SDK 结算。
        val windowReady = withTimeoutOrNull(remainingMillis(deadline).coerceAtLeast(WINDOW_RECOVERY_TIMEOUT_MS)) {
            awaitPresentationWindow(attempt)
        } == true
        if (!windowReady) return@launchInterstitialRequest attempt.skip(attempt.timeoutReason)

        val request = FullscreenAdRequest(canPresent = { canPresentAdIn() })
        loading.request = request
        interstitial.awaitFullscreen(this@loadInterstitial, request, positionName, attempt)
    }

internal fun FragmentActivity.loadSplash(
    positionName: String,
    hotStart: Boolean,
    request: FullscreenAdRequest,
    attempt: AdEntryAttempt,
    call: (Boolean) -> Unit,
) = lifecycleScope.launch {
    ForegroundTransitionGuard.hold("splash:$positionName").use {
        val shown = try {
            showSplash(positionName, hotStart, request, attempt)
        } catch (cancelled: CancellationException) {
            request.cancelBeforeShow()
            attempt.skip(AdEntrySkip.HOST_DESTROYED)
            call(false)
            throw cancelled
        } catch (error: Exception) {
            Log.w("CleanAds", "Splash request failed: slot=$positionName", error)
            attempt.skip(AdEntrySkip.HOST_ERROR)
        }
        call(shown)
    }
}

private suspend fun FragmentActivity.showSplash(
    position: String,
    hotStart: Boolean,
    request: FullscreenAdRequest,
    attempt: AdEntryAttempt,
): Boolean {
    val ads = awaitAds(position, attempt) ?: return false
    val slot = ads.appOpen(position)
    attempt.timeoutReason = AdEntrySkip.INVENTORY_TIMEOUT
    val failure = if (!hotStart) {
        // 冷启动可等待 SDK 补货；热启动只使用已有库存。
        slot.awaitPresentableInventoryFailure()
    } else {
        DeviceRiskRuntime.awaitInitialDecision()
        if (ads.config.isSlotExplicitlyDisabled(position)) AdEntrySkip.SLOT_DISABLED else null
    }
    if (failure == AdEntrySkip.SLOT_DISABLED) return attempt.skip(AdEntrySkip.SLOT_DISABLED)
    if (!awaitPresentationWindow(attempt)) return false

    return slot.awaitFullscreen(this, request, position, attempt)
}

/** 超时或热启动无库存时不拉起开屏页，仅在确无可用库存时交由 SDK 记录本次 ad_position 与 ad_show_fail。 */
internal fun FragmentActivity.reportUnreadySplashToSdk(position: String, attempt: AdEntryAttempt): Boolean {
    val ads = AdSdkInitializer.ads ?: return false
    if (ads.config.isSlotExplicitlyDisabled(position)) return false
    if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
    val slot = ads.appOpen(position)
    if (slot.isReady()) return false
    val result = slot.show(AdTarget.Fullscreen(this))
    attempt.handOff(result)
    return true
}

private suspend fun awaitAds(position: String, attempt: AdEntryAttempt): ReMax? {
    attempt.timeoutReason = AdEntrySkip.SDK_READY_TIMEOUT
    val sdk = AdSdkInitializer.awaitReady()
    when {
        sdk == null -> attempt.skip(AdEntrySkip.SDK_UNAVAILABLE)
        // 已关闭的位置提前结束界面流程，其他位置的库存和展示资格由 SDK 决定。
        sdk.config.isSlotExplicitlyDisabled(position) -> attempt.skip(AdEntrySkip.SLOT_DISABLED)
        else -> return sdk
    }
    return null
}

private suspend fun FragmentActivity.awaitPresentationWindow(attempt: AdEntryAttempt, target: View = window.decorView): Boolean {
    attempt.timeoutReason = AdEntrySkip.WINDOW_TIMEOUT
    return awaitAdWindow(target) || attempt.skip(AdEntrySkip.WINDOW_UNAVAILABLE)
}
