package com.example.aicleanphonestorage.app.ad

import android.os.SystemClock
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime
import com.remax.ads.AdFormat
import com.remax.ads.ReMax
import com.remax.ads.ShowResult
import java.util.UUID

internal enum class AdEntrySkip(val wire: String) {
    SLOT_DISABLED("slot_disabled"),
    SDK_UNAVAILABLE("sdk_unavailable"),
    SDK_READY_TIMEOUT("sdk_ready_timeout"),
    INVENTORY_UNAVAILABLE("inventory_unavailable"),
    INVENTORY_TIMEOUT("inventory_timeout"),
    WINDOW_UNAVAILABLE("window_unavailable"),
    WINDOW_TIMEOUT("window_timeout"),
    STARTUP_OFFLINE("startup_offline"),
    STARTUP_TIMEOUT("startup_timeout"),
    HOT_START_NOT_READY("hot_start_not_ready"),
    TRANSITION_GUARDED("transition_guarded"),
    LOADING_DISMISSED("loading_dismissed"),
    HOST_PAUSED("host_paused"),
    HOST_DESTROYED("host_destroyed"),
    CONTAINER_RELEASED("container_released"),
    FULLSCREEN_BUSY("fullscreen_busy"),
    REQUEST_BUSY("request_busy"),
    SUBMISSION_BLOCKED("submission_blocked"),
    REPLACED("replaced"),
    HOST_ERROR("host_error"),
}

internal enum class AdHostRelease(val wire: String) {
    LISTENER("listener"),
    SDK_CLOSE_EVENT("sdk_close_event"),
    SDK_ERROR_CALLBACK("sdk_error_callback"),
    HOST_RESUMED("host_resumed"),
    HOST_CANCELLED("host_cancelled"),
}

/** 主线程上的一次业务广告机会。只持有埋点快照，可跨启动页重建复用。 */
internal class AdEntryAttempt(
    private val position: String,
    private val format: AdFormat,
    private val launchType: String? = null,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val riskBlocked: () -> Boolean = { DeviceRiskRuntime.blockedPlatforms.value.isNotEmpty() },
    private val startupId: String? = null,
    private val emit: (String, Map<String, Any>) -> Unit = AdAnalytics::reportEntry,
) {
    private val started = clock()
    private val entryId = UUID.randomUUID().toString()
    private var reported = false
    private var wait: Pair<String, Long>? = null
    var timeoutReason = AdEntrySkip.SDK_READY_TIMEOUT
    var loadingShown = false

    fun skip(reason: AdEntrySkip): Boolean {
        finish("skipped", reason, session = null)
        return false
    }

    fun handOff(result: ShowResult, awaitRelease: Boolean = false) {
        if (reported) return
        val session = (result as? ShowResult.Submitted)?.sessionId
        if (session != null && awaitRelease) wait = session to clock()
        // SDK 的 ad_position / ad_show_fail 已覆盖拒绝与无库存。这里仅记录宿主到达 SDK 的边界。
        finish("sdk_called", reason = null, session)
    }

    fun releaseHostWait(path: AdHostRelease) {
        val (session, submittedAt) = wait ?: return
        wait = null
        emit("ad_host_wait_end", fields() + mapOf(
            "session_id" to session,
            "release_path" to path.wire,
            "held_ms" to (clock() - submittedAt).coerceAtLeast(0),
        ))
    }

    private fun finish(result: String, reason: AdEntrySkip?, session: String?) {
        if (reported) return
        reported = true
        emit("ad_entry_result", fields() + buildMap {
            put("result", result)
            put("wait_ms", (clock() - started).coerceAtLeast(0))
            // 平台屏蔽是当时的上下文，部分屏蔽不能推断为无填充的原因。
            put("risk_blocked", riskBlocked())
            if (format == AdFormat.INTERSTITIAL) put("loading_shown", loadingShown)
            reason?.let { put("reason", it.wire) }
            session?.let { put("session_id", it) }
        })
    }

    private fun fields() = buildMap<String, Any> {
        put("entry_id", entryId)
        put("position", position)
        put("ad_format", format.wire)
        put("remax_sdk_version", ReMax.VERSION)
        launchType?.let { put("launch_type", it) }
        startupId?.let { put("startup_id", it) }
    }
}
