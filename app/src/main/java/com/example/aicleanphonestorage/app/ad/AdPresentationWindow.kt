package com.example.aicleanphonestorage.app.ad

import android.view.View
import android.view.ViewTreeObserver
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal fun FragmentActivity.canPresentAdIn(target: View = window.decorView): Boolean =
    hasAdWindow(target) && target.hasWindowFocus()

/** 原生广告跟随容器所属窗口。扫描弹框可能有焦点，同时宿主 Activity 的窗口没有。 */
internal suspend fun FragmentActivity.awaitAdWindow(target: View = window.decorView): Boolean {
    if (!hasAdWindow(target)) return false
    if (target.hasWindowFocus()) return true

    val observer = target.viewTreeObserver
    var listener: ViewTreeObserver.OnWindowFocusChangeListener? = null
    // 调用方负责等待期限和生命周期取消。监听的注册与移除都在主线程。
    return try {
        suspendCancellableCoroutine { continuation ->
            val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                if (focused && continuation.isActive) continuation.resume(hasAdWindow(target))
            }
            listener = focusListener
            observer.addOnWindowFocusChangeListener(focusListener)
        }
    } finally {
        listener?.let {
            val currentObserver = if (observer.isAlive) observer else target.viewTreeObserver
            currentObserver.removeOnWindowFocusChangeListener(it)
        }
    }
}

private fun FragmentActivity.hasAdWindow(target: View): Boolean =
    !isFinishing && !isDestroyed && target.isAttachedToWindow &&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
