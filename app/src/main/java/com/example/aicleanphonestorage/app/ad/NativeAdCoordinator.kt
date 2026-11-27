package com.example.aicleanphonestorage.app.ad

import android.view.View
import android.view.ViewGroup
import androidx.core.view.isGone
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.remax.ads.AdFormat
import kotlinx.coroutines.Job

/** 管理原生容器的请求和释放。GONE 的容器也能开始加载。 */
internal class NativeAdCoordinator(
    private val activity: FragmentActivity,
    private val container: ViewGroup,
    private val slotKey: String,
    private val lifecycleOwner: LifecycleOwner = activity,
    private val retainResultOnDetach: Boolean = false,
    private val request: ((String, ViewGroup, (Boolean) -> Unit) -> Job)? = null,
) : DefaultLifecycleObserver, View.OnAttachStateChangeListener {
    private var disposed = false
    private var attempted = false
    private var completed = false
    private var loading: Job? = null
    private var generation = 0L
    private var pendingEntry: AdEntryAttempt? = null

    init {
        lifecycleOwner.lifecycle.addObserver(this)
        container.addOnAttachStateChangeListener(this)
        loadIfReady()
    }

    override fun onResume(owner: LifecycleOwner) = loadIfReady()

    override fun onViewAttachedToWindow(view: View) = loadIfReady()

    override fun onViewDetachedFromWindow(view: View) {
        if (disposed) return
        // 首页只有一个由 Activity 持有的广告容器，列表滚出屏幕不会结束它的展示会话。
        // 无填充也是已完成的结果，滚动无需再次请求。离屏时仅放弃尚未完成的等待。
        if (retainResultOnDetach && completed) return
        clearRequest()
        attempted = false
    }

    private fun loadIfReady() {
        if (
            disposed ||
                attempted ||
                activity.isFinishing ||
                activity.isDestroyed ||
                !container.isAttachedToWindow ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        )
            return
        attempted = true
        completed = false
        val token = ++generation
        val complete: (Boolean) -> Unit = {
            if (generation == token) {
                completed = true
                pendingEntry = null
            }
        }
        loading = if (request != null) {
            request.invoke(slotKey, container, complete)
        } else {
            // detach/onStop 可能只是暂时中断。未决机会随同一容器复用，最终释放时才记录取消。
            val entry = pendingEntry ?: AdEntryAttempt(slotKey, AdFormat.NATIVE).also { pendingEntry = it }
            activity.loadNative(slotKey, container, entry, complete)
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        // 未完成请求随页面退后台取消；下次恢复可重新请求，成功/失败后的普通 onResume 不重复加载。
        if (!completed && loading?.isActive == true) {
            generation++
            loading?.cancel()
            attempted = false
        }
    }

    override fun onDestroy(owner: LifecycleOwner) = dispose()

    /** 弹框关闭或 showAd 关闭时立即释放，不等宿主 Activity 销毁。 */
    fun dispose() {
        if (disposed) return
        disposed = true
        pendingEntry?.skip(AdEntrySkip.CONTAINER_RELEASED)
        pendingEntry = null
        container.removeOnAttachStateChangeListener(this)
        clearRequest()
        lifecycleOwner.lifecycle.removeObserver(this)
    }

    private fun clearRequest() {
        generation++
        loading?.cancel()
        loading = null
        AdSdkInitializer.ads?.release(container)
        container.removeAllViews()
        container.isGone = true
    }
}
