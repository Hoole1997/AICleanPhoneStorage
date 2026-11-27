package com.example.aicleanphonestorage.feature.startup

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.OneShotPreDrawListener
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.aicleanphonestorage.app.ad.FullscreenAdRequest
import com.example.aicleanphonestorage.app.ad.HotStartAdLog
import com.example.aicleanphonestorage.app.ad.canPresentAdIn
import com.example.aicleanphonestorage.app.ad.isAdSlotEnabled
import com.example.aicleanphonestorage.app.ad.loadSplash
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** 等启动页可见、语言/权限准备及 consent 调用结束后请求 loadSplash；SDK 管理广告结果。 */
internal class StartupAdCoordinator(
    private val activity: AppCompatActivity,
    private val root: View,
    private val model: StartupViewModel,
    private val request: (String, FullscreenAdRequest, (Boolean) -> Unit) -> (() -> Unit) = { position, gate, call ->
        val job = activity.loadSplash(positionName = position, hotStart = model.entry().hotStart, request = gate, call = call)
        val cancel: () -> Unit = { job.cancel() }
        cancel
    },
    private val network: Flow<StartupNetworkState> = StartupNetworkMonitor(activity).states,
    private val slotEnabled: (String) -> Boolean = ::isAdSlotEnabled,
) {
    private var scheduled = false
    private var preDraw: OneShotPreDrawListener? = null
    private class ActiveRequest(val id: Long, val gate: FullscreenAdRequest) {
        var cancelJob: (() -> Unit)? = null
    }

    private var activeRequest: ActiveRequest? = null
    private val show = Runnable {
        scheduled = false
        if (canShow()) {
            val id = model.beginAd() ?: return@Runnable
            android.util.Log.d("CleanAds", "Startup splash: requested id=$id")
            val state = model
            val hot = state.entry().hotStart
            if (hot) HotStartAdLog.event("splash_request slot=$PLACEMENT requestId=$id")
            // 由 SDK 的同步 show 返回值确认提交，页面的等待期限只适用于提交前。
            val active = ActiveRequest(id, FullscreenAdRequest(
                canPresent = {
                    state.canPresentAd(id) && hasPresentationWindow() && slotEnabled(PLACEMENT)
                },
                submitted = { state.adSubmitted(id) },
            ))
            activeRequest = active
            // 完成回调只持有 ViewModel 和编号，旧页面毁掉后也不会把新的请求当成旧请求处理。
            active.cancelJob = request(PLACEMENT, active.gate) { success ->
                if (hot) HotStartAdLog.event("splash_callback slot=$PLACEMENT requestId=$id success=$success")
                state.adFinished(id)
            }
        }
    }

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = model.loadingVisibilityChanged(true)
            override fun onStop(owner: LifecycleOwner) = model.loadingVisibilityChanged(false)

            override fun onResume(owner: LifecycleOwner) = schedule()
            override fun onPause(owner: LifecycleOwner) {
                cancelFrame()
                val active = activeRequest ?: return
                // 用户返回或离开启动页后，准备中的广告不能在下次恢复时补弹。
                if (!active.gate.blocksCancellation) {
                    active.gate.cancelBeforeShow()
                    model.adHostPaused(active.id)
                }
            }
            override fun onDestroy(owner: LifecycleOwner) {
                cancelFrame()
                val active = activeRequest ?: return
                activeRequest = null
                active.gate.cancelBeforeShow()
                if (active.gate.blocksCancellation) {
                    // 曝光后宿主销毁时 SDK 可直接释放广告，不保证回调；重建页面的业务仍需完成。
                    stop(active)
                    model.adFinished(active.id)
                } else if (model.state.value.adWaitDeadline?.requestId == active.id) {
                    model.adWaitReleased(active.id) { stop(active) }
                } else {
                    stop(active)
                    model.adFinished(active.id)
                }
            }
        })
        activity.lifecycleScope.launch {
            model.state.collect { state ->
                state.adWaitDeadline?.let(::handleDeadline)
                if (activeRequest?.let { !model.isAdRequestActive(it.id) } == true) {
                    activeRequest = null
                }
                schedule()
            }
        }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.visibilityChanged(true)
                try { network.collect(model::networkChanged) }
                finally { model.visibilityChanged(false) }
            }
        }
    }

    fun windowFocusChanged(focused: Boolean) {
        if (focused) schedule() else cancelFrame()
    }

    private fun handleDeadline(deadline: StartupAdWaitDeadline) {
        val active = activeRequest?.takeIf { it.id == deadline.requestId } ?: return
        if (active.gate.blocksCancellation) {
            if (active.gate.isSubmitted) model.adSubmitted(active.id)
            return
        }
        active.gate.cancelBeforeShow()
        activeRequest = null
        android.util.Log.d("CleanAds", "Startup splash: cancelled before submission reason=${deadline.reason}")
        // 先让门闩拒绝迟到的展示，再锁定业务终态。协程取消回调只能命中旧编号。
        model.adWaitReleased(active.id) { stop(active) }
    }

    private fun stop(active: ActiveRequest) {
        try { active.cancelJob?.invoke() }
        catch (error: Exception) { android.util.Log.w("CleanAds", "Startup ad cancellation failed", error) }
    }

    private fun canShow() = model.canRequestAd() && hasPresentationWindow()

    private fun hasPresentationWindow() = activity.canPresentAdIn(root)

    private fun schedule() {
        if (scheduled || !canShow()) return
        scheduled = true
        preDraw = OneShotPreDrawListener.add(root) {
            preDraw = null
            root.postOnAnimation(show)
        }
        root.invalidate()
    }

    private fun cancelFrame() {
        preDraw?.removeListener()
        preDraw = null
        root.removeCallbacks(show)
        scheduled = false
    }

    private companion object { const val PLACEMENT = "splash" }
}
