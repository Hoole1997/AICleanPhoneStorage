package com.example.aicleanphonestorage.app.ad

import android.app.Application
import com.example.aicleanphonestorage.BuildConfig
import com.example.aicleanphonestorage.app.risk.CollectAdEventBroadcaster
import com.remax.ads.Event
import com.remax.ads.EventSink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.corekit.core.ads.RevenueAdData
import net.corekit.core.ads.RevenueAdManager
import net.corekit.core.ads.RevenueInfo
import net.corekit.core.report.ReportDataManager

/** ReMax 只发一次结算事件。分析、收益和 Collect 继续使用各自的既有入口。 */
internal class ReMaxEventSink(application: Application) : EventSink {
    private val collect = if (BuildConfig.XM_RISK_ENABLED && BuildConfig.XM_RISK_BASE_URL.isNotBlank()) {
        CollectAdEventBroadcaster(application)
    } else null

    private val reporting = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    override fun record(name: String, attributes: Map<String, Any>) {
        publishFullscreenClose(name, attributes)
        when (name) {
            Event.IMPRESSION.wire -> {
                val data = attributes.revenue()
                if (data != null) collect?.sendImpression(data)
                // 保留仅数数接收曝光事件的口径；既有 Revenue Reporter 可能阻塞等待初始化。
                reporting.launch {
                    if (ReportDataManager.isInitialized()) {
                        ReportDataManager.reportDataByName("ThinkingData", name, attributes)
                    }
                    if (data != null) RevenueAdManager.reportAdRevenue(data)
                }
            }
            Event.CLICK.wire -> {
                AdAnalytics.report(name, attributes)
                attributes.revenue()?.let { collect?.sendClick(it) }
            }
            else -> AdAnalytics.report(name, attributes)
        }
    }

    private fun Map<String, Any>.revenue(): RevenueAdData? {
        val unit = this["ad_unit_name"] as? String ?: return null
        val platform = this["ad_platform"] as? String ?: return null
        val format = this["ad_format"] as? String ?: return null
        return RevenueAdData(
            revenue = RevenueInfo((this["value"] as? Number)?.toDouble() ?: 0.0, this["currency"] as? String ?: "USD"),
            adRevenueNetwork = (this["ad_source"] as? String).orEmpty().ifBlank { platform },
            adRevenueUnit = unit,
            adRevenuePlacement = (this["ad_source_placement"] as? String).orEmpty(),
            adFormat = format,
            platform = platform,
            adSourceId = (this["ad_source_id"] as? String).orEmpty().ifBlank { unit },
        )
    }
}
