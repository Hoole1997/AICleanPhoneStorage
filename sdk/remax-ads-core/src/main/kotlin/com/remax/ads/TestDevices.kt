package com.remax.ads

import android.content.Context

/** Host-only initialization options. Device IDs are never read from Remote Config. */
class TestDevices(
    maxGaids: List<String> = emptyList(),
    googleTestDeviceIds: List<String> = emptyList(),
    val topOn: TopOnTestDevice? = null,
) {
    val maxGaids = maxGaids.map(String::trim).filter(String::isNotEmpty).distinct()
    val googleTestDeviceIds = googleTestDeviceIds.map(String::trim).filter(String::isNotEmpty).distinct()
}

/** TopOn debug mode targets one GAID and one downstream network firm ID. */
class TopOnTestDevice(gaid: String, val networkFirmId: Int) {
    val gaid = gaid.trim()
    init { require(this.gaid.isNotEmpty()) { "A TopOn test GAID is required" } }
}

interface TestDeviceAdapter : AdAdapter {
    override suspend fun initialize(context: Context, credentials: Credentials) =
        initialize(context, credentials, TestDevices())

    suspend fun initialize(context: Context, credentials: Credentials, testDevices: TestDevices)
}
