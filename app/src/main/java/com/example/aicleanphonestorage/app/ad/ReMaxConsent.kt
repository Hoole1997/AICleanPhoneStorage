package com.example.aicleanphonestorage.app.ad

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import android.view.ViewTreeObserver
import androidx.fragment.app.FragmentActivity
import com.remax.ump.ReMaxUmp
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 在首个有焦点的宿主窗口调用 UMP。授权结果只供广告层使用。 */
internal object ReMaxConsent : Application.ActivityLifecycleCallbacks {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val eligible = MutableStateFlow(false)
    val canRequestAds = eligible.asStateFlow()
    private var host = WeakReference<Activity>(null)
    private var requesting = false
    private var completed = false
    private val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (focused) host.get()?.let(::request)
    }

    override fun onActivityResumed(activity: Activity) {
        if (completed || activity !is FragmentActivity ||
            !activity.javaClass.name.startsWith("com.example.aicleanphonestorage.")) return
        detach()
        host = WeakReference(activity)
        activity.window.decorView.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        request(activity)
    }

    private fun request(activity: Activity) {
        if (completed || requesting || !activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed) return
        requesting = true
        scope.launch {
            try {
                val result = ReMaxUmp.requestConsent(activity)
                eligible.value = result.canRequestAds
                completed = result.error == null
                Log.d("CleanUMP", "canRequestAds=${result.canRequestAds} errorCode=${result.error?.errorCode}")
            } catch (error: RuntimeException) {
                Log.w("CleanUMP", "Consent request failed", error)
            } finally {
                requesting = false
                if (completed) detach()
                else host.get()?.takeIf { it !== activity }?.let(::request)
            }
        }
    }

    private fun detach() {
        host.get()?.window?.decorView?.viewTreeObserver?.takeIf { it.isAlive }
            ?.removeOnWindowFocusChangeListener(focusListener)
        host.clear()
    }

    override fun onActivityPaused(activity: Activity) { if (host.get() === activity) detach() }
    override fun onActivityDestroyed(activity: Activity) { if (host.get() === activity) detach() }
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
}
