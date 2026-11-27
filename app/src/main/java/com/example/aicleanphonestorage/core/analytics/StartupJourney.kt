package com.example.aicleanphonestorage.core.analytics

import android.content.Intent
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.aicleanphonestorage.core.lifecycle.ForegroundTransitionGuard
import io.docview.push.NotificationDestination
import java.util.UUID

internal enum class StartupSource(val wire: String) {
    LAUNCHER("launcher"), NOTIFICATION("notification"), RESIDENT("resident"),
    HOT_SPLASH("hot_splash"), RETENTION("retention_shortcut"), SCAN_RESTORE("device_scan_restore"),
    OTHER("other"),
}

/** 只有内部目标页读取此快照。启动导出的 Activity 始终自己生成 ID。 */
internal data class StartupTrace(
    val id: String,
    val source: StartupSource,
    val started: Long,
    val destination: NotificationDestination,
) {
    fun write(intent: Intent) { intent.putStringArrayListExtra(KEY, snapshot()) }

    fun snapshot() = arrayListOf(id, source.name, started.toString(), destination.key)

    fun fields(now: Long) = buildMap<String, Any> {
        put("startup_id", id)
        put("entry_type", source.wire)
        put("destination", destination.key)
        (now - started).takeIf { it >= 0 }?.let { put("elapsed_ms", it) }
    }

    companion object {
        private const val KEY = "startup.telemetry.trace"
        fun read(intent: Intent) = read(intent.getStringArrayListExtra(KEY))
        fun read(values: List<String>?): StartupTrace? {
            if (values?.size != 4) return null
            val (id, sourceName, startedValue, destinationKey) = values
            if (id.length != 36) return null
            val source = StartupSource.entries.firstOrNull { it.name == sourceName } ?: return null
            val destination = NotificationDestination.entries.firstOrNull { it.key == destinationKey } ?: return null
            val started = startedValue.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            return StartupTrace(id, source, started, destination)
        }
    }
}

/** 每个参与页面只保存自己的有限里程碑。导航携带值对象，不把页面或流程历史传给其他 Activity。 */
internal class StartupJourney(
    private val saved: SavedStateHandle,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val sink: EventSink = BusinessTelemetry,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    val trace get() = StartupTrace.read(saved.get<ArrayList<String>>(TRACE))
    private val active get() = trace != null && saved.get<Boolean>(DONE) != true
    private val lastStage get() = saved.get<String>(STAGE) ?: "awaiting_landing"
    val activeId get() = trace?.id?.takeIf { active }

    fun begin(source: StartupSource, destination: NotificationDestination, metadata: Map<String, Any> = emptyMap()) {
        adopt(StartupTrace(newId(), source, clock(), destination))
        step("splash_entered", metadata)
    }

    /** 新通知替换未退场的启动目标时保留同一 ID 和入口来源。 */
    fun retarget(destination: NotificationDestination, source: StartupSource) {
        val current = trace ?: return
        if (!active) return
        saved[TRACE] = current.copy(destination = destination).snapshot()
        send(MetricEvent.STARTUP_STEP, mapOf("stage" to "entry_retargeted", "new_entry_type" to source.wire))
    }

    fun adopt(value: StartupTrace?) {
        if (value == null || trace?.id == value.id) return
        exit("superseded", terminal = true)
        saved[TRACE] = value.snapshot()
        saved[DONE] = false
        saved[STAGE] = null
        saved[SEEN] = arrayListOf<String>()
    }

    fun step(stage: String, attributes: Map<String, Any> = emptyMap(), updateStage: Boolean = true) {
        if (first("step:$stage")) {
            if (updateStage) saved[STAGE] = stage
            send(MetricEvent.STARTUP_STEP, mapOf("stage" to stage) + attributes)
        }
    }

    fun land(page: String, terminal: Boolean = false, preserveStage: Boolean = false) {
        if (first("land:$page")) {
            if (!preserveStage || !saved.contains(STAGE)) saved[STAGE] = page
            send(MetricEvent.STARTUP_LANDING, mapOf("page" to page))
            if (terminal) saved[DONE] = true
        }
    }

    fun route(page: String, destination: NotificationDestination? = null): StartupTrace? {
        val current = trace?.takeIf { active } ?: return null
        val next = destination?.let { current.copy(destination = it) } ?: current
        send(MetricEvent.STARTUP_ROUTE, mapOf("route" to page, "last_stage" to lastStage), next)
        saved[DONE] = true
        return next
    }

    fun exit(reason: String, terminal: Boolean = false, adSubmitted: Boolean? = null) {
        if (first("exit:$reason:$lastStage")) {
            send(MetricEvent.STARTUP_EXIT, buildMap {
                put("exit_reason", reason)
                put("last_stage", lastStage)
                adSubmitted?.let { put("ad_submitted", it) }
            })
        }
        if (terminal && trace != null) saved[DONE] = true
    }

    private fun first(key: String): Boolean {
        if (!active) return false
        val seen = saved.get<ArrayList<String>>(SEEN).orEmpty()
        if (key in seen || seen.size >= 64) return false
        saved[SEEN] = ArrayList(seen).apply { add(key) }
        return true
    }

    private fun send(event: MetricEvent, fields: Map<String, Any>, value: StartupTrace? = trace) {
        value?.let { sink.send(event, it.fields(clock()) + fields) }
    }

    private companion object {
        const val TRACE = "startup.funnel.trace"
        const val DONE = "startup.funnel.done"
        const val STAGE = "startup.funnel.stage"
        const val SEEN = "startup.funnel.seen"
    }
}

internal class StartupLandingModel(saved: SavedStateHandle) : ViewModel() {
    val journey = StartupJourney(saved)
}

internal fun AppCompatActivity.startupLandingJourney() = ViewModelProvider(this, viewModelFactory {
    initializer { StartupLandingModel(createSavedStateHandle()) }
})[StartupLandingModel::class.java].journey

/** 进程 ON_STOP 才是退后台信号，广告/授权暂时覆盖 Activity 时仍保持原流程。 */
internal fun AppCompatActivity.observeStartupDeparture(
    journey: StartupJourney,
    adSubmitted: (() -> Boolean)? = null,
    externalTransition: () -> Boolean = { ForegroundTransitionGuard.blocked },
    process: Lifecycle = ProcessLifecycleOwner.get().lifecycle,
) {
    val processObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            val submitted = adSubmitted?.invoke()
            val reason = when {
                submitted == true -> "fullscreen_ad_background"
                externalTransition() -> "external_transition"
                else -> "background"
            }
            journey.exit(reason, adSubmitted = submitted)
        }
    }
    process.addObserver(processObserver)
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            process.removeObserver(processObserver)
            if (isFinishing && !isChangingConfigurations) {
                journey.exit("closed", terminal = true, adSubmitted = adSubmitted?.invoke())
            }
        }
    })
}

internal fun AppCompatActivity.whenStartupLandingVisible(action: () -> Unit) {
    val decor = window.decorView
    val refresh: () -> Unit = {
        if (!isFinishing && !isDestroyed && hasWindowFocus() &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) action()
    }
    val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { if (it) refresh() }
    val observer = decor.viewTreeObserver
    observer.addOnWindowFocusChangeListener(focusListener)
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) = refresh()
        override fun onDestroy(owner: LifecycleOwner) {
            val current = if (observer.isAlive) observer else decor.viewTreeObserver
            if (current.isAlive) current.removeOnWindowFocusChangeListener(focusListener)
        }
    })
}
