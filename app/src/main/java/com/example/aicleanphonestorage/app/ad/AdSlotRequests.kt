package com.example.aicleanphonestorage.app.ad

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime
import com.remax.ads.AdFormat
import com.remax.ads.AdSlot
import com.remax.ads.Event
import com.remax.ads.LoadListener
import com.remax.ads.LoadSubscription
import com.remax.ads.Money
import com.remax.ads.ShowListener
import com.remax.ads.ShowResult
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** 等待已经开始的加载。设备风控在这里决定哪些已加载的广告可展示。 */
@MainThread
internal suspend fun AdSlot.awaitPresentableInventory(): Boolean {
    DeviceRiskRuntime.awaitInitialDecision()
    val excluded = DeviceRiskRuntime.blockedPlatforms.value
    if (isReadyForShow(excluded)) return true
    // 取消页面的展示等待，SDK 仍可继续加载其他页面共用的库存。
    return awaitLoadState { observeReadyForShow(excluded, it) }
}

@MainThread
internal suspend fun AdSlot.awaitInventory(): Boolean = awaitLoadState(::load)

@MainThread
private suspend fun awaitLoadState(subscribe: (LoadListener) -> LoadSubscription): Boolean {
    var subscription: LoadSubscription? = null
    return try {
        suspendCancellableCoroutine { continuation ->
            fun complete(ready: Boolean) {
                if (continuation.isActive) continuation.resume(ready)
            }
            subscription = subscribe(object : LoadListener {
                override fun onReady() = complete(true)
                override fun onError(reason: String) = complete(false)
            })
        }
    } finally {
        subscription?.cancel()
    }
}

// 仅传会话 ID，页面销毁时它的等待协程也会停止。
private val fullscreenCloses = MutableSharedFlow<String>(
    extraBufferCapacity = 1,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
)
private val fullscreenCloseHandler = Handler(Looper.getMainLooper())
private var fullscreenInProgress = false

internal fun publishFullscreenClose(event: String, attributes: Map<String, Any>) {
    if (event != Event.CLOSE.wire || attributes["ad_format"] == AdFormat.NATIVE.wire) return
    val sessionId = attributes["session_id"] as? String ?: return
    // 已发布的 alpha01 AAR 会发 ad_close，但优化掉了 onClose 的调用。
    // 等 SDK 处理完当前关闭消息。正常回调若先完成，事件不会重复续接。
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

@MainThread
internal suspend fun AdSlot.awaitFullscreen(
    activity: Activity,
    request: FullscreenAdRequest,
    position: String,
): Boolean = coroutineScope {
    if (fullscreenInProgress || !request.beginSubmission()) return@coroutineScope false
    fullscreenInProgress = true
    val terminal = CompletableDeferred<Boolean>()
    fun complete(shown: Boolean, reason: String) {
        if (terminal.complete(shown)) Log.d("CleanAds", "Fullscreen terminal: slot=$position reason=$reason")
    }
    try {
        // show() 可能同步触发回调或重入 onPause。只有 Submitted 才终止提交前的等待期限。
        var accepted = false
        val result = try {
            show(activity, DeviceRiskRuntime.blockedPlatforms.value, object : ShowListener {
                override fun onImpression(value: Money) {
                    Log.d("CleanAds", "Fullscreen impression: slot=$position")
                }
                override fun onClose() = complete(true, "closed")
                override fun onError(reason: String) = complete(false, reason)
            }).also { accepted = it is ShowResult.Submitted }
        } finally {
            request.finishSubmission(accepted)
        }

        when (result) {
            is ShowResult.Submitted -> {
                Log.d("CleanAds", "Fullscreen submitted: slot=$position")
                result.awaitCompletion(terminal) {
                    Log.d("CleanAds", "Fullscreen terminal: slot=$position reason=sdk_ad_close")
                    true
                }
            }
            is ShowResult.Rejected -> {
                complete(false, result.reason)
                false
            }
            ShowResult.NoInventory -> {
                complete(false, "no_inventory")
                false
            }
        }
    } finally {
        terminal.cancel()
        fullscreenInProgress = false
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
