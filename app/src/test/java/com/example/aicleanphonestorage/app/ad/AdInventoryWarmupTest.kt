package com.example.aicleanphonestorage.app.ad

import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Placement
import com.remax.ads.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdInventoryWarmupTest {
    private val units = AdFormat.entries.associate { Placement(Platform.ADMOB, it) to "fixture" }

    @Test
    fun startupConfigUsesSdkSlotSwitchAndDefaultsToOpen() {
        val base = AdConfiguration.base
        assertTrue(base.applySlotSwitch)
        assertTrue(base.defaultSlotEnabled)
        val current = base.copy(slots = mapOf("splash" to true, "home" to false))
        assertFalse(current.isSlotExplicitlyDisabled("splash"))
        assertTrue(current.isSlotExplicitlyDisabled("home"))
        assertFalse(current.isSlotExplicitlyDisabled("missing"))
        assertFalse(current.copy(slots = null).isSlotExplicitlyDisabled("splash"))
    }

    @Test
    fun missingSlotTableWarmsBusinessFormatsWithoutWaitingForRemoteConfig() {
        val warmup = AdInventoryWarmup()
        val requests = mutableListOf<Pair<AdFormat, String>>()
        val config = AdConfig(units = units)

        repeat(2) { warmup.request(config) { format, position -> requests.add(format to position) } }

        assertEquals(
            listOf(
                AdFormat.OPEN to "splash",
                AdFormat.NATIVE to NativeAdPlacements.HOME,
                AdFormat.INTERSTITIAL to InterstitialPlacements.NETWORK_SCAN,
            ),
            requests,
        )
    }

    @Test
    fun warmupSkipsExplicitlyClosedPositionsWhenOtherDefaultsAreAvailable() {
        val requests = mutableListOf<Pair<AdFormat, String>>()
        val config = AdConfig(
            units = units,
            slots = mapOf(
                "splash" to false,
                NativeAdPlacements.HOME to false,
                InterstitialPlacements.NETWORK_SCAN to false,
            ),
            applySlotSwitch = true,
        )

        AdInventoryWarmup().request(config) { format, position -> requests.add(format to position) }

        assertEquals(
            listOf(
                AdFormat.NATIVE to NativeAdPlacements.SCAN_DIALOG,
                AdFormat.INTERSTITIAL to InterstitialPlacements.NEW_USER_START_CLEAN,
            ),
            requests,
        )
    }

    @Test
    fun addingSecondaryAdMobIdWarmsTheSameFormatAgain() {
        val warmup = AdInventoryWarmup()
        val config = AdConfig(
            units = mapOf(Placement(Platform.ADMOB, AdFormat.OPEN) to "fixture"),
            admobUnitIds = mapOf(AdFormat.OPEN to listOf("fixture")),
        )

        assertEquals(setOf(AdFormat.OPEN), warmup.request(config) { _, _ -> true })
        val expanded = config.copy(admobUnitIds = mapOf(AdFormat.OPEN to listOf("fixture", "backup")))
        assertEquals(setOf(AdFormat.OPEN), warmup.request(expanded) { _, _ -> true })
        assertEquals(emptySet<AdFormat>(), warmup.request(expanded) { _, _ -> true })
    }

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

        repeat(2) { warmup.request(config) { format, position -> requests.add(format to position) } }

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
        warmup.request(AdConfig(units = splashOnly, slots = active, applySlotSwitch = true, defaultSlotEnabled = false)) { format, position ->
            requests.add(format to position)
        }
        warmup.request(AdConfig(units = units, slots = active, applySlotSwitch = true, defaultSlotEnabled = false)) { format, position ->
            requests.add(format to position)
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
            applySlotSwitch = true,
            defaultSlotEnabled = false,
            enabled = mapOf(Placement(Platform.ADMOB, AdFormat.NATIVE) to false),
        )

        warmup.request(config) { format, position -> requests.add(format to position) }

        assertEquals(emptyList<Pair<AdFormat, String>>(), requests)
    }

    @Test
    fun changedUnitsAndReenabledRoutesWarmOnlyTheirOwnFormat() {
        val warmup = AdInventoryWarmup()
        val reward = Placement(Platform.ADMOB, AdFormat.REWARDED)
        val gam = Placement(Platform.GAM, AdFormat.INTERSTITIAL)
        val slots = mapOf("splash" to true, "rewarded" to true, InterstitialPlacements.MALWARE_EXIT to true)
        val base = AdConfig(units = units + (gam to "gam"), priority = listOf(Platform.ADMOB), slots = slots)
        fun request(config: AdConfig) = warmup.request(config) { _, _ -> true }

        request(base)
        val changed = base.copy(units = base.units + (reward to "reward2"))
        assertEquals(setOf(AdFormat.REWARDED), request(changed))
        val expanded = changed.copy(priority = listOf(Platform.ADMOB, Platform.GAM))
        assertEquals(setOf(AdFormat.INTERSTITIAL), request(expanded))
        assertEquals(emptySet<AdFormat>(), request(expanded.copy(enabled = mapOf(gam to false))))
        assertEquals(setOf(AdFormat.INTERSTITIAL), request(expanded))
        assertEquals(emptySet<AdFormat>(), request(expanded.copy(slots = slots - "rewarded")))
        assertEquals(setOf(AdFormat.REWARDED), request(expanded))
        assertEquals(emptySet<AdFormat>(), request(expanded.copy(slots = slots - "rewarded" + ("rewarded_bonus" to true))))
    }

    @Test
    fun failedSubmissionIsRetried() {
        val warmup = AdInventoryWarmup()
        val config = AdConfig(units = units.filterKeys { it.format == AdFormat.OPEN }, slots = mapOf("splash" to true))
        assertEquals(emptySet<AdFormat>(), warmup.request(config) { _, _ -> false })
        assertEquals(setOf(AdFormat.OPEN), warmup.request(config) { _, _ -> true })
    }

    @Test
    fun resetAllowsRewarmingAfterChannelAttributionChange() {
        val warmup = AdInventoryWarmup()
        val config = AdConfig(units = units, slots = mapOf("splash" to true), applySlotSwitch = true)

        assertEquals(
            setOf(AdFormat.OPEN, AdFormat.NATIVE, AdFormat.INTERSTITIAL),
            warmup.request(config) { _, _ -> true },
        )
        assertEquals(emptySet<AdFormat>(), warmup.request(config) { _, _ -> true })

        // 归因切换后即使平台开关和广告位 ID 列表不变（例如仅放宽频控上限），reset() 也会重新触发预加载评估。
        warmup.reset()
        assertEquals(
            setOf(AdFormat.OPEN, AdFormat.NATIVE, AdFormat.INTERSTITIAL),
            warmup.request(config) { _, _ -> true },
        )
    }
}
