package com.example.aicleanphonestorage.app.ad

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.core.lifecycle.ForegroundTransitionGuard
import com.remax.ads.AdFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Window 上只挂当前一条请求，关闭和离开页面不会影响其他 Activity 的展示。 */
internal fun FragmentActivity.launchInterstitialRequest(
    position: String,
    call: (Boolean) -> Unit,
    startupId: String? = null,
    show: suspend (InterstitialLoadingDialog, AdEntryAttempt) -> Boolean,
): Job = lifecycleScope.launch {
    val attempt = AdEntryAttempt(position, AdFormat.INTERSTITIAL, startupId = startupId)
    val decor = window.decorView
    if (decor.getTag(R.id.ad_loading_request) != null) {
        attempt.skip(AdEntrySkip.REQUEST_BUSY)
        call(false)
        return@launch
    }
    val transition = ForegroundTransitionGuard.hold("interstitial:$position")
    val work = coroutineContext[Job]!!
    lateinit var request: LoadingAdRequest
    val loading = InterstitialLoadingDialog(this@launchInterstitialRequest) {
        attempt.skip(AdEntrySkip.LOADING_DISMISSED)
        request.cancelLoading()
    }
    val observer = object : DefaultLifecycleObserver {
        override fun onPause(owner: LifecycleOwner) {
            // 平台窗口也会让宿主暂停，已提交的请求继续等待平台终态。
            if (loading.request?.blocksCancellation != true) {
                attempt.skip(AdEntrySkip.HOST_PAUSED)
                request.cancelLoading()
            }
        }
    }
    request = LoadingAdRequest(
        cancelWork = { work.cancel(CancellationException("Interstitial loading cancelled")) },
        hideLoading = loading::hide,
        release = {
            lifecycle.removeObserver(observer)
            if (decor.getTag(R.id.ad_loading_request) === request) decor.setTag(R.id.ad_loading_request, null)
            transition.close()
        },
        onResult = call,
    )
    decor.setTag(R.id.ad_loading_request, request)
    lifecycle.addObserver(observer)
    var success = false
    try {
        success = show(loading, attempt)
        coroutineContext.ensureActive()
    } catch (cancelled: CancellationException) {
        attempt.skip(AdEntrySkip.HOST_DESTROYED)
        success = false
        throw cancelled
    } catch (error: Exception) {
        attempt.skip(AdEntrySkip.HOST_ERROR)
        android.util.Log.w("CleanAds", "Interstitial request failed: slot=$position", error)
    } finally {
        loading.hide()
        request.complete(success)
    }
}
