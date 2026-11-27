package com.example.aicleanphonestorage.app.risk

import android.content.Context
import androidx.core.content.edit
import com.google.gson.JsonParser
import net.corekit.core.ext.autoDecryptIfNeeded
import net.corekit.core.utils.ConfigRemoteManager

/** 沿用已发布的设备信号配置和缓存，拒绝将未知处置值应用到广告 SDK。 */
internal data class DeviceAdRiskConfig(
    val vpnAdConfig: Int = -1,
    val dnsAdConfig: Int = -1,
    val ipAdConfig: Int = -1,
    val simulatorAdConfig: Int = -1,
    val adbAdConfig: Int = -1,
    val simAdConfig: Int = -1,
    val noGpAdConfig: Int = -1,
    val sys9LowAdConfig: Int = -1,
    val playAdConfig: Int = -1,
) {
    companion object {
        const val BLOCK_ADMOB = 0
        const val BLOCK_ALL_ADS = 1
        private const val KEY = "Ad_Risk_Config"
        private const val CACHED = "cached_remote_ad_risk_config"

        suspend fun read(context: Context): DeviceAdRiskConfig {
            val preferences = context.getSharedPreferences("ad_risk_config", Context.MODE_PRIVATE)
            val activated = if (ConfigRemoteManager.isInitialized()) ConfigRemoteManager.getString(KEY, "") else null
            parse(activated)?.let {
                preferences.edit { putString(CACHED, activated) }
                return it
            }
            parse(preferences.getString(CACHED, null))?.let { return it }
            val asset = runCatching {
                context.assets.open("ad_risk_config.json").bufferedReader().use { it.readText() }
                    .autoDecryptIfNeeded("com.remax.sdk.risk.asset.fixed")
            }.getOrNull()
            return parse(asset) ?: DeviceAdRiskConfig()
        }

        private fun parse(raw: String?): DeviceAdRiskConfig? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val fields = JsonParser.parseString(raw).asJsonObject
                fun read(name: String): Int {
                    val value = fields.get(name) ?: return -1
                    return value.asString.toInt().also { require(it in -1..1) }
                }
                DeviceAdRiskConfig(
                    read("vpn_ad_config"), read("dns_ad_config"), read("ip_ad_config"),
                    read("simulator_ad_config"), read("adb_ad_config"), read("sim_ad_config"),
                    read("no_gp_ad_config"), read("sys_9_low_ad_config"), read("play_ad_config"),
                )
            }.getOrNull()
        }
    }
}
