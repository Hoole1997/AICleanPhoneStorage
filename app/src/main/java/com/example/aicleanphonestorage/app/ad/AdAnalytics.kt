package com.example.aicleanphonestorage.app.ad

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.corekit.core.report.ReportDataManager
import net.corekit.metrics.provider.MetricsModuleProvider
import java.util.concurrent.atomic.AtomicBoolean

/** 复用 metrics 注册的 Reporter，SDK 分析事件与宿主诊断按入队顺序在后台发送。 */
internal object AdAnalytics {
    private data class Pending(val name: String, val fields: Map<String, Any>, val thinkingOnly: Boolean)

    private val initialized = MutableStateFlow(false)
    private val consumerStarted = AtomicBoolean()
    // 保留初始化前的冷启动事件，突发流量有界。收益结算不经过这个队列。
    private val pending = Channel<Pending>(256, BufferOverflow.DROP_OLDEST)
    val ready = initialized.asStateFlow()

    suspend fun initialize(application: Application) {
        MetricsModuleProvider.initialize(application)
        com.example.aicleanphonestorage.core.analytics.BusinessTelemetry.start()
        initialized.value = ReportDataManager.isInitialized()
        if (initialized.value && consumerStarted.compareAndSet(false, true)) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                for (event in pending) try {
                    if (event.thinkingOnly) {
                        ReportDataManager.reportDataByName("ThinkingData", event.name, event.fields)
                    } else {
                        report(event.name, event.fields)
                    }
                } catch (_: Exception) {
                    Log.w("CleanAds", "Analytics delivery failed: ${event.name}")
                }
            }
        }
    }

    // 只在 initialize 返回后读取；那时模块已注册 Reporter 和公共参数，不另建数数实例。
    fun isThinkingDataReady() = net.corekit.metrics.data.ThinkingReporter.checkInitialized()

    fun reportSdk(name: String, properties: Map<String, Any>, thinkingOnly: Boolean = false) {
        pending.trySend(Pending(name, properties.toMap(), thinkingOnly))
    }

    // APP 漏斗与 SDK 原始曝光在数数按 session_id 关联，Firebase 收益分流继续由 Revenue Reporter 负责。
    fun reportEntry(name: String, properties: Map<String, Any>) = reportSdk(name, properties, thinkingOnly = true)

    fun report(name: String, properties: Map<String, Any?>) {
        if (!ReportDataManager.isInitialized()) return
        ReportDataManager.reportData(name, properties.entries.take(25).mapNotNull { (key, value) ->
            value?.let { key to it }
        }.toMap())
    }

    /** 返回是否已交给统一接口；未初始化时不能提前消费 Grouping 的一次性记录。 */
    fun reportGrouping(name: String): Boolean {
        if (!initialized.value || !ReportDataManager.isInitialized()) return false
        ReportDataManager.reportData(name, emptyMap())
        return true
    }
}
