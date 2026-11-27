package com.example.aicleanphonestorage.app.ad

import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime
import com.example.aicleanphonestorage.core.lifecycle.ForegroundTransitionGuard
import com.remax.ads.ReMax
import com.remax.ads.ShowListener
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
        if (!native.awaitPresentableInventory()) {
            attempt.skip(AdEntrySkip.INVENTORY_UNAVAILABLE)
            return@withTimeoutOrNull null
        }
        if (awaitPresentationWindow(attempt, container)) native else null
    } ?: return attempt.skip(attempt.timeoutReason)

    currentCoroutineContext().ensureActive()
    if (!canPresentAdIn(container)) return attempt.skip(AdEntrySkip.WINDOW_UNAVAILABLE)
    if (!isAdSlotEnabled(position)) return attempt.skip(AdEntrySkip.SLOT_DISABLED)
    return slot.show(this, container, AdConfiguration.NATIVE_STYLE, object : ShowListener {
        override fun onError(reason: String) {
            // SDK 替换旧广告也会触发释放回调。容器的主动释放由页面协调器管理。
            if (reason != "released_before_impression") container.visibility = View.GONE
        }
    }).also { attempt.handOff(it) } is ShowResult.Submitted
}

internal fun FragmentActivity.loadInterstitial(positionName: String, startupId: String? = null, call: (Boolean) -> Unit) =
    launchInterstitialRequest(positionName, call, startupId) { loading, attempt ->
        // SDK 就绪、库存与窗口焦点共用同一段插屏准备预算。
        val slot = withTimeoutOrNull(INTERSTITIAL_PREPARATION_TIMEOUT) {
            val interstitial = awaitAds(positionName, attempt)?.interstitial(positionName)
                ?: return@withTimeoutOrNull null
            if (!awaitPresentationWindow(attempt)) return@withTimeoutOrNull null
            attempt.timeoutReason = AdEntrySkip.INVENTORY_TIMEOUT
            if (!interstitial.isReady()) {
                loading.show()
                attempt.loadingShown = loading.isShowing
            }
            if (!interstitial.awaitPresentableInventory()) {
                attempt.skip(AdEntrySkip.INVENTORY_UNAVAILABLE)
                return@withTimeoutOrNull null
            }
            loading.hide()
            if (awaitPresentationWindow(attempt)) interstitial else null
        } ?: return@launchInterstitialRequest attempt.skip(attempt.timeoutReason)

        if (!isAdSlotEnabled(positionName)) return@launchInterstitialRequest attempt.skip(AdEntrySkip.SLOT_DISABLED)
        val request = FullscreenAdRequest(canPresent = { canPresentAdIn() && isAdSlotEnabled(positionName) })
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
    val slot = awaitAds(position, attempt)?.appOpen(position) ?: return false
    attempt.timeoutReason = AdEntrySkip.INVENTORY_TIMEOUT
    val ready = if (hotStart) {
        DeviceRiskRuntime.awaitInitialDecision()
        slot.isReady()
    } else {
        // 冷启动优先复用预加载库存，未就绪时订阅 SDK 加载结果。
        slot.awaitPresentableInventory()
    }
    if (!ready) return attempt.skip(if (hotStart) AdEntrySkip.HOT_START_NOT_READY else AdEntrySkip.INVENTORY_UNAVAILABLE)
    if (!awaitPresentationWindow(attempt)) return false
    if (!isAdSlotEnabled(position)) return attempt.skip(AdEntrySkip.SLOT_DISABLED)

    return slot.awaitFullscreen(this, request, position, attempt)
}

private suspend fun awaitAds(position: String, attempt: AdEntryAttempt): ReMax? {
    attempt.timeoutReason = AdEntrySkip.SDK_READY_TIMEOUT
    if (!isAdSlotEnabled(position)) {
        attempt.skip(AdEntrySkip.SLOT_DISABLED)
        return null
    }
    val ads = AdSdkInitializer.awaitReady()
    if (ads == null) {
        attempt.skip(AdEntrySkip.SDK_UNAVAILABLE)
        return null
    }
    // 初始化后复核点位开关。设备风控由展示流程单独等待。
    if (isAdSlotEnabled(position)) return ads
    attempt.skip(AdEntrySkip.SLOT_DISABLED)
    return null
}

private suspend fun FragmentActivity.awaitPresentationWindow(attempt: AdEntryAttempt, target: View = window.decorView): Boolean {
    attempt.timeoutReason = AdEntrySkip.WINDOW_TIMEOUT
    return awaitAdWindow(target) || attempt.skip(AdEntrySkip.WINDOW_UNAVAILABLE)
}

/**
 * 广告位开关的唯一判断入口；SDK 内置门槛已关闭，原因见 AdConfiguration.applySlotSwitch。
 * 未配置的位置视为关闭。SDK 初始化前返回 true，各入口会在 awaitAds 初始化后再查一次。
 */
internal fun isAdSlotEnabled(positionName: String): Boolean {
    val config = AdSdkInitializer.ads?.config ?: return true
    return config.slots?.get(positionName) == true
}
