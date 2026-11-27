package com.example.aicleanphonestorage.feature.settings.addebug

import com.example.aicleanphonestorage.BuildConfig
import com.example.aicleanphonestorage.app.ad.AdSdkInitializer
import com.example.aicleanphonestorage.app.risk.DeviceRiskRuntime
import com.remax.ads.Platform
import com.remax.ads.ReMax
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 调试限制只在当前进程有效。ReMax 的屏蔽集合由应用统一合并，调试选项不能解除真实风控。
 * 控件读写和库存查询均在主线程串行，不需要持有 Activity 或另建 I/O 任务。
 */
internal object SdkAdDebugSettings : AdDebugSettings {
    private val defaults = AdDebugControls(DebugAdSource.BIDDING, globalEnabled = true)
    private var controls = defaults

    override suspend fun readControls() = withContext(Dispatchers.Main.immediate) { controls }

    override suspend fun setSource(source: DebugAdSource) = withContext(Dispatchers.Main.immediate) {
        applyControls(controls.copy(source = source))
    }

    override suspend fun setGlobalEnabled(enabled: Boolean) = withContext(Dispatchers.Main.immediate) {
        applyControls(controls.copy(globalEnabled = enabled))
    }

    override suspend fun resetDefaults() = withContext(Dispatchers.Main.immediate) {
        applyControls(defaults)
    }

    override suspend fun diagnostics(format: DebugAdFormat, source: DebugAdSource): String =
        withContext(Dispatchers.Main.immediate) {
            val riskBlocked = DeviceRiskRuntime.blockedPlatforms.value.joinToString { it.name }.ifEmpty { "none" }
            val ready = AdSdkInitializer.ads?.debugSlot(format)?.isReadyForShow(DeviceRiskRuntime.blockedPlatforms.value)?.toString() ?: "unavailable"
            buildString {
                appendLine("ReMax SDK ${ReMax.VERSION}")
                appendLine("Format=${format.name}, source=${source.name}")
                appendLine("Debug ads enabled=${controls.globalEnabled}")
                appendLine("XM device SDK configured=${BuildConfig.XM_RISK_ENABLED}")
                appendLine("Device risk blocked platforms=$riskBlocked")
                append("Eligible inventory available=$ready")
            }
        }

    private fun applyControls(updated: AdDebugControls) {
        val selected = updated.source.platform
        val blocked = when {
            !updated.globalEnabled -> Platform.entries.toSet()
            selected != null -> Platform.entries.toSet() - selected
            else -> emptySet()
        }
        AdSdkInitializer.setDebugBlockedPlatforms(blocked)
        controls = updated
    }
}

internal fun ReMax.debugSlot(format: DebugAdFormat) = when (format) {
    DebugAdFormat.APP_OPEN -> appOpen(PREVIEW_POSITION)
    DebugAdFormat.INTERSTITIAL -> interstitial(PREVIEW_POSITION)
    DebugAdFormat.REWARDED -> rewarded(PREVIEW_POSITION)
    DebugAdFormat.NATIVE -> native(PREVIEW_POSITION)
}

internal const val PREVIEW_POSITION = "debug_ad_preview"
