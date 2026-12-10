package com.example.aicleanphonestorage.app.ad

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime
import com.remax.ads.AdDisplayListener
import com.remax.ads.AdErrorReason
import com.remax.ads.AdFailure
import com.remax.ads.AdFormat
import com.remax.ads.AdSlot
import com.remax.ads.AdTarget
import com.remax.ads.Event
import com.remax.ads.Money
import com.remax.ads.ShowResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 可展示时返回 null。保留加载等待期间 SDK 下发的 Slot 关闭原因。 */
@MainThread
internal suspend fun AdSlot.awaitPresentableInventoryFailure(): AdEntrySkip? {
    DeviceRiskRuntime.awaitInitialDecision()
    return if (isReady()) null else awaitInventoryFailure()
}

@MainThread
internal suspend fun AdSlot.awaitInventoryFailure(): AdEntrySkip? =
    awaitReady().fold(
        onSuccess = { null },
        onFailure = { error ->
            if ((error as? AdFailure)?.reason == AdErrorReason.SLOT_DISABLED) AdEntrySkip.SLOT_DISABLED
            else AdEntrySkip.INVENTORY_UNAVAILABLE
        },
    )

// 仅传会话 ID，页面销毁时它的等待协程也会停止。
private val fullscreenCloses = MutableSharedFlow<String>(
    extraBufferCapacity = 1,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
)
private val fullscreenCloseHandler = Handler(Looper.getMainLooper())

internal fun publishFullscreenClose(event: String, attributes: Map<String, Any>) {
    if (event != Event.CLOSE.wire || attributes["ad_format"] == AdFormat.NATIVE.wire) return
    val sessionId = attributes["session_id"] as? String ?: return
    fullscreenCloseHandler.post { fullscreenCloses.tryEmit(sessionId) }
}

/** 同时等待常规回调和当前会话的 SDK 关闭事件，任何终态只生效一次。 */
@MainThread
internal suspend fun <T> ShowResult.Submitted.awaitCompletion(
    terminal: CompletableDeferred<T>,
    recoverClose: () -> T,
): T = coroutineScope {
    if (terminal.isCompleted) return@coroutineScope terminal.await()
    val closeEvent = launch(start = CoroutineStart.UNDISPATCHED) {
        fullscreenCloses.first { it == sessionId }
        if (terminal.isActive) terminal.complete(recoverClose())
    }
    try { terminal.await() } finally { closeEvent.cancel() }
}

/** 全屏展示提交与终态等待；平台漏回调关闭的自愈与过期会话收尾已由 ReMax SDK 1.0.0-rc08 内部托管。 */
@MainThread
internal suspend fun AdSlot.awaitFullscreen(
    activity: Activity,
    request: FullscreenAdRequest,
    position: String,
    attempt: AdEntryAttempt? = null,
): Boolean = coroutineScope {
    if (!request.beginSubmission()) return@coroutineScope attempt?.skip(AdEntrySkip.SUBMISSION_BLOCKED) ?: false
    val terminal = CompletableDeferred<AdHostRelease>()
    fun complete(path: AdHostRelease, reason: String) {
        if (terminal.complete(path)) Log.d("CleanAds", "Fullscreen terminal: slot=$position reason=$reason")
    }
    try {
        // show() 可能同步触发回调或重入 onPause。只有 Submitted 才终止提交前的等待期限。
        var accepted = false
        val result = try {
            show(AdTarget.Fullscreen(activity), object : AdDisplayListener {
                override fun onImpression(value: Money) {
                    Log.d("CleanAds", "Fullscreen impression: slot=$position")
                }
                override fun onClose() = complete(AdHostRelease.LISTENER, "closed")
                override fun onError(failure: AdFailure) {
                    val path = if (failure.reason == AdErrorReason.HOST_RESUMED) AdHostRelease.HOST_RESUMED
                    else AdHostRelease.SDK_ERROR_CALLBACK
                    complete(path, failure.reason)
                }
            }).also { accepted = it is ShowResult.Submitted }
        } finally {
            request.finishSubmission(accepted)
        }
        attempt?.handOff(result, awaitRelease = true)

        when (result) {
            is ShowResult.Submitted -> {
                Log.d("CleanAds", "Fullscreen submitted: slot=$position")
                val path = result.awaitCompletion(terminal) {
                    Log.d("CleanAds", "Fullscreen terminal: slot=$position reason=sdk_ad_close")
                    AdHostRelease.SDK_CLOSE_EVENT
                }
                attempt?.releaseHostWait(path)
                path != AdHostRelease.SDK_ERROR_CALLBACK
            }
            is ShowResult.Rejected -> {
                complete(AdHostRelease.SDK_ERROR_CALLBACK, result.reason)
                false
            }
            ShowResult.NoInventory -> {
                complete(AdHostRelease.SDK_ERROR_CALLBACK, "no_inventory")
                false
            }
        }
    } finally {
        attempt?.releaseHostWait(AdHostRelease.HOST_CANCELLED)
        terminal.cancel()
    }
}

/** 页面只在主线程修改门闩；不可取消的窗口从同步 SDK show 调用开始。 */
internal class FullscreenAdRequest(
    private val canPresent: () -> Boolean,
    private val submitted: () -> Unit = {},
) {
    private enum class State { WAITING, CANCELLED, SUBMITTING, SUBMITTED }
    private var state = State.WAITING

    val isSubmitted: Boolean get() = state == State.SUBMITTED
    val blocksCancellation: Boolean get() = state == State.SUBMITTING || isSubmitted

    fun cancelBeforeShow(): Boolean {
        if (state != State.WAITING) return false
        state = State.CANCELLED
        return true
    }

    fun beginSubmission(): Boolean {
        if (state != State.WAITING || !canPresent()) return false
        state = State.SUBMITTING
        return true
    }

    fun finishSubmission(accepted: Boolean) {
        check(state == State.SUBMITTING)
        state = if (accepted) State.SUBMITTED else State.CANCELLED
        if (accepted) submitted()
    }
}
