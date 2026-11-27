package com.remax.ads

import android.app.Activity
import android.app.Application
import android.os.Bundle

internal fun whenDestroyed(activity: Activity, onDestroy: () -> Unit): () -> Unit {
    val app = activity.application
    val observer = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityDestroyed(owner: Activity) { if (owner === activity) onDestroy() }
        override fun onActivityCreated(owner: Activity, state: Bundle?) {}
        override fun onActivityStarted(owner: Activity) {}
        override fun onActivityResumed(owner: Activity) {}
        override fun onActivityPaused(owner: Activity) {}
        override fun onActivityStopped(owner: Activity) {}
        override fun onActivitySaveInstanceState(owner: Activity, state: Bundle) {}
    }
    app.registerActivityLifecycleCallbacks(observer)
    return { app.unregisterActivityLifecycleCallbacks(observer) }
}
