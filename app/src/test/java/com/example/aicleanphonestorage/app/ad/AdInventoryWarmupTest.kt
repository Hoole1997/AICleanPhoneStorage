package com.example.aicleanphonestorage.app.ad

import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Placement
import com.remax.ads.Platform
import org.junit.Assert.assertEquals
import org.junit.Test

class AdInventoryWarmupTest {
    private val units = AdFormat.entries.associate { Placement(Platform.ADMOB, it) to "fixture" }

    @Test
    fun eachEnabledFormatRequestsSharedInventoryOnce() {
        val warmup = AdInventoryWarmup()
        val requests = mutableListOf<Pair<AdFormat, String>>()
        val config = AdConfig(
            units = units,
            slots = linkedMapOf(
                "splash" to true,
                NativeAdPlacements.SCAN_DIALOG to true,
                NativeAdPlacements.HOME to true,
                InterstitialPlacements.SPEED_TEST_SCAN to false,
                InterstitialPlacements.MALWARE_EXIT to true,
                InterstitialPlacements.SPEED_TEST_EXIT to true,
                "rewarded_bonus" to true,
            ),
        )

        repeat(2) { warmup.request(config) { format, position -> requests += format to position } }

        assertEquals(
            listOf(
                AdFormat.OPEN to "splash",
                AdFormat.NATIVE to NativeAdPlacements.HOME,
                AdFormat.INTERSTITIAL to InterstitialPlacements.MALWARE_EXIT,
                AdFormat.REWARDED to "rewarded_bonus",
            ),
            requests,
        )
    }

    @Test
    fun lateConfigurationOnlyRequestsPreviouslyUnavailableFormats() {
        val warmup = AdInventoryWarmup()
        val requests = mutableListOf<Pair<AdFormat, String>>()
        val active = mapOf("splash" to true, NativeAdPlacements.HOME to true)
        val splashOnly = units.filterKeys { it.format == AdFormat.OPEN }
        warmup.request(AdConfig(units = splashOnly, slots = active)) { format, position ->
            requests += format to position
        }
        warmup.request(AdConfig(units = units, slots = active)) { format, position ->
            requests += format to position
        }

        assertEquals(listOf(AdFormat.OPEN to "splash", AdFormat.NATIVE to NativeAdPlacements.HOME), requests)
    }

    @Test
    fun disabledPlacementsAndFormatsDoNotStartLoading() {
        val warmup = AdInventoryWarmup()
        val requests = mutableListOf<Pair<AdFormat, String>>()
        val config = AdConfig(
            units = units,
            slots = mapOf(
                "splash" to false,
                NativeAdPlacements.HOME to true,
                InterstitialPlacements.NETWORK_CONFIRM to true,
            ),
            enabled = mapOf(Placement(Platform.ADMOB, AdFormat.NATIVE) to false),
        )

        warmup.request(config) { format, position -> requests += format to position }

        assertEquals(emptyList<Pair<AdFormat, String>>(), requests)
    }
}
