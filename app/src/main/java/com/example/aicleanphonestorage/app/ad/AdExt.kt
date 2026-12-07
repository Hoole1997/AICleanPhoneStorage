package com.example.aicleanphonestorage.app.ad

import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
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
    val slot = withTimeoutOrNull(NATIVE_PREPARATION_TIMEOUT) {
        val native = awaitAds(position, attempt)?.native(position) ?: return@withTimeoutOrNull null
        attempt.timeoutReason = AdEntrySkip.INVENTORY_TIMEOUT
        val failure = native.awaitPresentableInventoryFailure()
        if (failure != null) {
            attempt.skip(failure)
            return@withTimeoutOrNull null
        }
        if (awaitPresentationWindow(attempt, container)) native else null
    } ?: return attempt.skip(attempt.timeoutReason)

    currentCoroutineContext().ensureActive()
    if (!canPresentAdIn(container)) return attempt.skip(AdEntrySkip.WINDOW_UNAVAILABLE)
    return slot.show(AdTarget.Native(this, container, ReMaxNativeRenderer), object : AdDisplayListener {
        override fun onError(failure: AdFailure) {
            // SDK 替换旧广告也会触发释放回调。容器的主动释放由页面协调器管理。
            if (failure.reason != AdErrorReason.RELEASED_BEFORE_IMPRESSION) container.visibility = View.GONE
        }
    }).also { attempt.handOff(it) } is ShowResult.Submitted
}

internal fun FragmentActivity.loadInterstitial(positionName: String, startupId: String? = null, call: (Boolean) -> Unit) =
    launchInterstitialRequest(positionName, call, startupId) { loading, attempt ->
        // SDK 就绪、库存与窗口焦点共用同一段插屏准备预算。
        val slot = withTimeoutOrNull(INTERSTITIAL_PREPARATION_TIMEOUT) {
            val ads = awaitAds(positionName, attempt) ?: return@withTimeoutOrNull null
            val interstitial = ads.interstitial(positionName)
            if (!awaitPresentationWindow(attempt)) return@withTimeoutOrNull null
            // 等焦点期间配置可能关闭广告位，避免为它创建加载框或登记待加载请求。
            if (ads.config.isSlotExplicitlyDisabled(positionName)) {
                attempt.skip(AdEntrySkip.SLOT_DISABLED)
                return@withTimeoutOrNull null
            }
            attempt.timeoutReason = AdEntrySkip.INVENTORY_TIMEOUT
            if (!interstitial.isReady()) {
                loading.show()
                attempt.loadingShown = loading.isShowing
            }
            val failure = interstitial.awaitPresentableInventoryFailure()
            if (failure != null) {
                attempt.skip(failure)
                return@withTimeoutOrNull null
            }
            loading.hide()
            if (awaitPresentationWindow(attempt)) interstitial else null
        } ?: return@launchInterstitialRequest attempt.skip(attempt.timeoutReason)

        val request = FullscreenAdRequest(canPresent = { canPresentAdIn() })
        loading.request = request
        slot.awaitFullscreen(this@loadInterstitial, request, positionName, attempt)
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
        when {
            slot.isReady() -> null
            ads.config.isSlotExplicitlyDisabled(position) -> AdEntrySkip.SLOT_DISABLED
            else -> AdEntrySkip.HOT_START_NOT_READY
        }
    }
    if (failure != null) return attempt.skip(failure)
    if (!awaitPresentationWindow(attempt)) return false

    return slot.awaitFullscreen(this, request, position, attempt)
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
