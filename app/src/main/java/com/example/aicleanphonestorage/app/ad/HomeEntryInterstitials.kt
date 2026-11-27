package com.example.aicleanphonestorage.app.ad

import android.view.ViewTreeObserver
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/** 扫描结果在 ViewModel 中等待，首页恢复可展示后才取出令牌并提交一次插屏。 */
internal class HomeEntryInterstitials(
    private val activity: AppCompatActivity,
    private val actions: InterstitialActions = InterstitialActions(activity),
    private val startupIdFor: (String) -> String? = { null },
) {
    private data class Entry(val position: String, val takePayload: () -> Long?)

    private val root = activity.window.decorView
    private val fragments = activity.supportFragmentManager
    private var pending: Entry? = null
    private var frameScheduled = false

    private val dispatch = Runnable {
        frameScheduled = false
        val entry = pending ?: return@Runnable
        if (!canDispatch()) return@Runnable
        pending = null
        val payload = entry.takePayload() ?: return@Runnable
        actions.run(entry.position, entry.position, payload, startupId = startupIdFor(entry.position))
    }

    private val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (focused) schedule() else cancelFrame()
    }

    private val dialogLifecycle = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentDetached(fm: FragmentManager, fragment: Fragment) {
            if (fragment is DialogFragment) schedule()
        }
    }

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                root.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
                fragments.registerFragmentLifecycleCallbacks(dialogLifecycle, false)
                schedule()
            }

            override fun onPause(owner: LifecycleOwner) {
                root.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
                fragments.unregisterFragmentLifecycleCallbacks(dialogLifecycle)
                cancelFrame()
            }

            override fun onDestroy(owner: LifecycleOwner) = cancelPending()
        })
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                actions.busyChanges.collect { busy -> if (!busy) schedule() }
            }
        }
    }

    fun register(position: String, onFinished: (Long) -> Unit) = actions.register(position, onFinished)

    fun enqueue(position: String, takePayload: () -> Long?) {
        pending = Entry(position, takePayload)
        schedule()
    }

    fun cancelPending() {
        pending = null
        cancelFrame()
    }

    private fun canDispatch() = !actions.busy && !activity.isFinishing && !activity.isDestroyed &&
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && root.isAttachedToWindow &&
        activity.hasWindowFocus() && !fragments.isStateSaved &&
        fragments.fragments.none { it is DialogFragment && it.dialog?.isShowing == true }

    private fun schedule() {
        if (pending == null || frameScheduled || !canDispatch()) return
        // 弹窗关闭与焦点交还由系统异步完成。下一帧重新校验，也让上一条插屏的导航先执行。
        frameScheduled = true
        root.postOnAnimation(dispatch)
    }

    private fun cancelFrame() {
        if (!frameScheduled) return
        root.removeCallbacks(dispatch)
        frameScheduled = false
    }
}
