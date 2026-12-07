package com.example.aicleanphonestorage.feature.settings.addebug

import android.util.Log
import android.view.ViewGroup
import androidx.annotation.MainThread
import androidx.fragment.app.FragmentActivity
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.app.ad.AdSdkInitializer
import com.example.aicleanphonestorage.app.ad.awaitCompletion
import com.example.aicleanphonestorage.app.ad.awaitPresentableInventoryFailure
import com.example.aicleanphonestorage.app.ad.canPresentAdIn
import com.example.aicleanphonestorage.app.ad.renderer.ReMaxNativeRenderer
import com.example.aicleanphonestorage.core.lifecycle.ForegroundTransitionGuard
import com.remax.ads.AdDisplayListener
import com.remax.ads.AdErrorReason
import com.remax.ads.AdFailure
import com.remax.ads.AdTarget
import com.remax.ads.ShowResult
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 每次预览在独立宿主发起，一次加载只对应一次展示请求。 */
internal class SdkDebugAdPresenter {
    suspend fun show(
        activity: FragmentActivity,
        container: ViewGroup,
        format: DebugAdFormat,
    ): String = withContext(Dispatchers.Main.immediate) {
        if (!activity.canPresentAdIn()) return@withContext activity.getString(R.string.ad_debug_preview_background)

        val ads = AdSdkInitializer.ads
            ?: return@withContext activity.getString(R.string.ad_debug_preview_unavailable)
        val transition = ForegroundTransitionGuard.hold(PREVIEW_POSITION)
        try {
            val slot = ads.debugSlot(format)
            when (withTimeoutOrNull(INVENTORY_TIMEOUT) {
                slot.awaitPresentableInventoryFailure() == null
            }) {
                null -> return@withContext activity.getString(R.string.ad_debug_sdk_load_timeout)
                false -> return@withContext activity.getString(R.string.ad_debug_sdk_no_inventory)
                true -> Unit
            }
            // 加载监听只负责库存；展示前重新核对宿主可见性，防止失焦或返回后迟到展示。
            if (!activity.canPresentAdIn()) return@withContext activity.getString(R.string.ad_debug_preview_background)

            if (format == DebugAdFormat.NATIVE) {
                val result = slot.show(AdTarget.Native(activity, container, ReMaxNativeRenderer))
                activity.describeRejection(result) ?: activity.getString(R.string.ad_debug_sdk_native_submitted)
            } else {
                val completion = CompletableDeferred<DisplayCompletion>()
                var rewardEarned = false
                val displayListener = object : AdDisplayListener {
                    override fun onClose() {
                        completion.complete(DisplayCompletion(rewardEarned = rewardEarned))
                    }

                    override fun onError(failure: AdFailure) {
                        completion.complete(DisplayCompletion(failure.reason, rewardEarned))
                    }

                    override fun onReward(label: String, amount: Int) {
                        rewardEarned = true
                    }
                }
                val result = slot.show(AdTarget.Fullscreen(activity), displayListener)
                if (result !is ShowResult.Submitted) {
                    return@withContext requireNotNull(activity.describeRejection(result))
                }

                val outcome = try {
                    result.awaitCompletion(completion) { DisplayCompletion(rewardEarned = rewardEarned) }
                } finally {
                    completion.cancel()
                }
                val message = if (outcome.error == null) activity.getString(R.string.ad_debug_sdk_closed)
                else activity.getString(R.string.ad_debug_sdk_show_failed, outcome.error.safeReason())
                if (format == DebugAdFormat.REWARDED) {
                    val reward = if (outcome.rewardEarned) R.string.ad_debug_sdk_reward_earned
                    else R.string.ad_debug_sdk_reward_missing
                    "$message ${activity.getString(reward)}"
                } else {
                    message
                }
            }
        } finally {
            transition.close()
        }
    }

    @MainThread
    fun clear(container: ViewGroup) {
        // SDK 先解绑平台视图和事件，再移除预览容器的其余内容。
        try {
            AdSdkInitializer.ads?.release(container)
        } catch (error: RuntimeException) {
            Log.w(TAG, "ReMax native preview release failed: ${error.javaClass.simpleName}")
        } finally {
            container.removeAllViews()
        }
    }

    private fun FragmentActivity.describeRejection(result: ShowResult): String? = when (result) {
        ShowResult.NoInventory -> getString(R.string.ad_debug_sdk_no_inventory)
        is ShowResult.Rejected -> getString(R.string.ad_debug_sdk_show_failed, result.reason.safeReason())
        is ShowResult.Submitted -> null
    }

    private fun String.safeReason(): String = if (this in SDK_REASONS) this else "unknown"

    private data class DisplayCompletion(val error: String? = null, val rewardEarned: Boolean)

    private companion object {
        const val TAG = "AdDebugPreview"
        val INVENTORY_TIMEOUT = 10.seconds
        val SDK_REASONS = setOf(
            AdErrorReason.SLOT_DISABLED, AdErrorReason.PLATFORM_BLOCKED, AdErrorReason.FREQUENCY_CAPPED,
            AdErrorReason.ACTIVITY_UNAVAILABLE, AdErrorReason.UNKNOWN_NATIVE_STYLE, AdErrorReason.CONTAINER_REQUIRED,
            AdErrorReason.NO_INVENTORY, AdErrorReason.PLATFORM_SHOW_ERROR, AdErrorReason.CLOSED_BEFORE_IMPRESSION,
            AdErrorReason.RELEASED_BEFORE_IMPRESSION, AdErrorReason.ACTIVITY_DESTROYED,
            AdErrorReason.SHOW_TIMEOUT, AdErrorReason.SHOW_COMPLETION_TIMEOUT,
            AdErrorReason.NATIVE_IMPRESSION_TIMEOUT, AdErrorReason.POOL_TAKE_TIMEOUT,
        )
    }
}
