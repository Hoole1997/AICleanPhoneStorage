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

private val PLACEMENT_WAIT = 5.seconds

internal fun FragmentActivity.loadNative(
    positionName: String,
    container: ViewGroup,
    call: (Boolean) -> Unit,
) = lifecycleScope.launch {
    val shown = try {
        showNative(positionName, container)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("CleanAds", "Native request failed: slot=$positionName", error)
        false
    }
    // 容器可能在 SDK 调用中同步换了所有者。旧请求不得更新它的可见性。
    currentCoroutineContext().ensureActive()
    container.isVisible = shown
    call(shown)
}

private suspend fun FragmentActivity.showNative(position: String, container: ViewGroup): Boolean {
    val slot = withTimeoutOrNull(PLACEMENT_WAIT) {
        val native = awaitAds(position)?.native(position) ?: return@withTimeoutOrNull null
        native.load()
        if (native.awaitPresentableInventory() && awaitAdWindow(container)) native else null
    } ?: return false

    currentCoroutineContext().ensureActive()
    if (!canPresentAdIn(container) || !canRequestAdsAt(position)) return false
    return slot.show(this, container, AdConfiguration.NATIVE_STYLE, DeviceRiskRuntime.blockedPlatforms.value, object : ShowListener {
        override fun onError(reason: String) {
            // SDK 替换旧广告也会触发释放回调。容器的主动释放由页面协调器管理。
            if (reason != "released_before_impression") container.visibility = View.GONE
        }
    }) is ShowResult.Submitted
}

internal fun FragmentActivity.loadInterstitial(positionName: String, call: (Boolean) -> Unit) =
    launchInterstitialRequest(positionName, call) { loading ->
        val slot = withTimeoutOrNull(PLACEMENT_WAIT) {
            val interstitial = awaitAds(positionName)?.interstitial(positionName)
                ?: return@withTimeoutOrNull null
            if (!awaitAdWindow()) return@withTimeoutOrNull null
            if (!interstitial.isReady()) loading.show()
            interstitial.load()
            if (!interstitial.awaitPresentableInventory()) return@withTimeoutOrNull null
            loading.hide()
            if (awaitAdWindow()) interstitial else null
        } ?: return@launchInterstitialRequest false

        val request = FullscreenAdRequest(canPresent = { canPresentAdIn() && canRequestAdsAt(positionName) })
        loading.request = request
        slot.awaitFullscreen(this@loadInterstitial, request, positionName)
    }

internal fun FragmentActivity.loadSplash(
    positionName: String,
    hotStart: Boolean,
    request: FullscreenAdRequest,
    call: (Boolean) -> Unit,
) = lifecycleScope.launch {
    ForegroundTransitionGuard.hold("splash:$positionName").use {
        val shown = try {
            showSplash(positionName, hotStart, request)
        } catch (cancelled: CancellationException) {
            request.cancelBeforeShow()
            call(false)
            throw cancelled
        } catch (error: Exception) {
            Log.w("CleanAds", "Splash request failed: slot=$positionName", error)
            false
        }
        call(shown)
    }
}

private suspend fun FragmentActivity.showSplash(
    position: String,
    hotStart: Boolean,
    request: FullscreenAdRequest,
): Boolean {
    val slot = awaitAds(position)?.appOpen(position) ?: return false
    val ready = if (hotStart) {
        DeviceRiskRuntime.awaitInitialDecision()
        slot.isReadyForShow(DeviceRiskRuntime.blockedPlatforms.value)
    } else {
        // 冷启动由并行准备任务发起加载，这里只等待由风控允许展示的现有库存。
        slot.awaitPresentableInventory()
    }
    if (!ready || !awaitAdWindow() || !canRequestAdsAt(position)) return false

    return slot.awaitFullscreen(this, request, position)
}

private suspend fun FragmentActivity.awaitAds(position: String): ReMax? {
    if (!canRequestAdsAt(position)) return null
    val ads = AdSdkInitializer.awaitReady() ?: return null
    // 初始化后复核点位和广告同意。设备风控由展示流程单独等待。
    return ads.takeIf { canRequestAdsAt(position) }
}

internal fun isAdSlotEnabled(positionName: String): Boolean {
    val config = AdSdkInitializer.ads?.config ?: return true
    return config.slots?.get(positionName) == true
}

private fun FragmentActivity.canRequestAdsAt(position: String) =
    ReMaxConsent.canRequestAds(this) && isAdSlotEnabled(position)
