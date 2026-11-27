package com.example.aicleanphonestorage.app.ad

import android.app.Activity
import android.content.Context
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** 所有广告共用 UMP 的请求资格。仅限制准备耗时，已打开的同意表单等用户操作。 */
internal object ReMaxConsent {
    private var formInProgress = false

    fun canRequestAds(context: Context): Boolean =
        UserMessagingPlatform.getConsentInformation(context.applicationContext).canRequestAds()

    suspend fun request(
        activity: Activity,
        preparationTimeoutMillis: Long,
        onCheckStarted: (Boolean) -> Unit,
        onEligibilityChanged: (Boolean) -> Unit,
        awaitFormWindow: suspend () -> Boolean,
    ): Boolean {
        val consent = UserMessagingPlatform.getConsentInformation(activity.applicationContext)
        if (formInProgress) return false
        val ready = withTimeoutOrNull(preparationTimeoutMillis) {
            suspendCancellableCoroutine { continuation ->
                fun finish(success: Boolean) {
                    if (continuation.isActive) continuation.resume(success)
                }
                consent.requestConsentInfoUpdate(
                    activity, ConsentRequestParameters.Builder().build(),
                    { finish(true) }, { finish(false) },
                )
                // SDK 允许使用上一会话的有效同意；检查发出后就能开始加载。
                onCheckStarted(consent.canRequestAds())
            }
        }
        if (activity.isFinishing || activity.isDestroyed) return false
        if (ready != true) return consent.canRequestAds()
        onEligibilityChanged(consent.canRequestAds())
        // 同意信息可以与通知授权并行刷新，可能出现的 UMP 表单等宿主窗口恢复再展示。
        if (!awaitFormWindow() || activity.isFinishing || activity.isDestroyed || formInProgress) return false
        suspendCancellableCoroutine { continuation ->
            formInProgress = true
            try {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                    formInProgress = false
                    if (continuation.isActive) continuation.resume(Unit)
                }
            } catch (error: RuntimeException) {
                formInProgress = false
                throw error
            }
        }
        return consent.canRequestAds()
    }
}
