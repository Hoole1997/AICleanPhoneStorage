package com.example.aicleanphonestorage.app.ad

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

/** 使用用户提供的 AdExt；广告关闭/失败都只标记就绪，页面恢复后才执行当前 Activity 的业务回调。 */
internal class InterstitialActions(
    private val activity: AppCompatActivity,
    private val request: ((String, (Boolean) -> Unit) -> Unit)? = null,
) {
    private val state = ViewModelProvider(activity)[InterstitialActionState::class.java]
    private val handlers = mutableMapOf<String, (Long) -> Unit>()
    val busy: Boolean get() = state.pending.value != null
    // 同一 Activity 的其他协调器也会占用队列；入口需要收到释放事件才能续接已完成的扫描。
    val busyChanges = state.pending.map { it != null }.distinctUntilChanged()

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) = drain()
            override fun onDestroy(owner: LifecycleOwner) {
                handlers.clear()
            }
        })
        activity.lifecycleScope.launch { state.pending.collect { drain() } }
    }

    fun register(action: String, handler: (Long) -> Unit) {
        handlers[action] = handler
        drain()
    }

    fun run(action: String, position: String?, payload: Long = 0, startupId: String? = null) {
        if (action !in handlers || activity.isFinishing || activity.isDestroyed) return
        val id = state.begin(action, payload) ?: return
        // 回调只捕获不含 UI 的 ViewModel；旧 Activity 重建后回调仍可由新 Activity 续接。
        val requestState = state
        // 来源暂未恢复时不猜测广告位；仍经过同一生命周期回调流程继续业务。
        val complete: (Boolean) -> Unit = { requestState.complete(id) }
        if (position == null) requestState.complete(id)
        else if (request != null) request.invoke(position, complete)
        else activity.loadInterstitial(position, startupId, complete)
    }

    private fun drain() {
        if (activity.isFinishing || activity.isDestroyed || activity.supportFragmentManager.isStateSaved ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val pending = state.pending.value?.takeIf { it.ready } ?: return
        val handler = handlers[pending.action] ?: return
        state.consume() ?: return
        // 先消费再执行，SDK 重复回调或业务抛错也不会第二次执行同一清理/导航。
        handler(pending.payload)
    }
}
