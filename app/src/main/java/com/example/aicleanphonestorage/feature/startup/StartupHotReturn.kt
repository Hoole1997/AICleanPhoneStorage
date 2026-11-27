package com.example.aicleanphonestorage.feature.startup

import android.app.Activity
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.aicleanphonestorage.core.analytics.BusinessTelemetry
import com.example.aicleanphonestorage.core.analytics.MetricEvent
import com.example.aicleanphonestorage.core.analytics.StartupTrace
import java.util.UUID

/** 由原 Activity 的生命周期确认热开屏返回，应用级对象只保存会话标量。 */
internal object StartupHotReturn {
    private data class Return(val key: String, val trace: StartupTrace? = null)
    private var waiting: Return? = null

    fun watch(activity: Activity): String? {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle ?: return null
        val key = UUID.randomUUID().toString()
        waiting = Return(key)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            private var paused = false

            override fun onPause(owner: LifecycleOwner) { paused = true }

            override fun onResume(owner: LifecycleOwner) {
                if (!paused) return
                val match = waiting?.takeIf { it.key == key }
                if (match != null) waiting = null
                match?.trace?.let {
                    BusinessTelemetry.emit(MetricEvent.STARTUP_LANDING,
                        it.fields(SystemClock.elapsedRealtime()) + ("page" to "return_to_caller"))
                }
                owner.lifecycle.removeObserver(this)
            }

            override fun onDestroy(owner: LifecycleOwner) {
                if (waiting?.key == key) waiting = null
            }
        })
        return key
    }

    fun accept(key: String?) = key?.takeIf { waiting?.key == it }

    fun dispatched(key: String?, trace: StartupTrace?) {
        if (key != null && accept(key) != null) waiting = Return(key, trace)
    }
}
