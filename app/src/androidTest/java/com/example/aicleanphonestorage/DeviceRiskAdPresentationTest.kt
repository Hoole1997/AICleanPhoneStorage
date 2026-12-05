package com.example.aicleanphonestorage

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aicleanphonestorage.feature.settings.AboutActivity
import com.example.aicleanphonestorage.testing.NoHotStartAdsRule
import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.AdSlot
import com.remax.ads.Credentials
import com.remax.ads.Event
import com.remax.ads.LoadListener
import com.remax.ads.Money
import com.remax.ads.Placement
import com.remax.ads.Platform
import com.remax.ads.ReMax
import com.remax.ads.ShowResult
import com.remax.ads.spi.AdAdapter
import com.remax.ads.spi.AdCallbacks
import com.remax.ads.spi.LoadSpec
import com.remax.ads.spi.Presentation
import com.remax.ads.spi.ReadyAd
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 使用内存广告源验证 SDK 展示门槛，不联网或触发真实曝光。 */
@RunWith(AndroidJUnit4::class)
class DeviceRiskAdPresentationTest {
    @get:Rule val noHotStartAds = NoHotStartAdsRule()

    @Test
    fun blockedPlatformCannotLoadOrShowUntilRestrictionsAreCleared() {
        val blocked = ControlledAdapter(Platform.PANGLE, price = 9.0)
        val allowed = ControlledAdapter(Platform.MAX, price = 1.0)
        val excludedPlatforms = setOf(blocked.platform)
        val eligible = LoadProbe()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        lateinit var sdk: ReMax
        lateinit var slot: AdSlot
        val events = mutableListOf<Pair<String, Map<String, Any>>>()

        try {
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    sdk = ReMax.initialize(
                        activity.application,
                        AdConfig(units = mapOf(
                            Placement(blocked.platform, AdFormat.OPEN) to "risk_fixture_blocked",
                            Placement(allowed.platform, AdFormat.OPEN) to "risk_fixture_allowed",
                        )),
                        { name, fields -> events += name to fields },
                        adapters = listOf(blocked, allowed),
                    )
                    slot = sdk.appOpen("risk_fixture_splash")
                    sdk.blockPlatforms(excludedPlatforms)
                    slot.load(eligible)
                    allowed.completeLoad()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(listOf(0, 1), listOf(blocked.loads, allowed.loads))
                    assertEquals(listOf("ready"), eligible.results)
                    assertTrue(slot.show(activity) is ShowResult.Submitted)
                    assertEquals(listOf(0, 1), listOf(blocked.presentations, allowed.presentations))
                    sdk.blockPlatforms(Platform.entries.toSet())
                    assertFalse(slot.isReady())
                    val beforeBlockedShow = events.size
                    assertFalse(slot.show(activity) is ShowResult.Submitted)
                    assertSdkFailure(events.drop(beforeBlockedShow), "platform_blocked")

                    val beforeEmptyShow = events.size
                    assertEquals(ShowResult.NoInventory, sdk.interstitial("empty_fixture").show(activity))
                    assertSdkFailure(events.drop(beforeEmptyShow), "no_inventory")

                    sdk.blockPlatforms(setOf(allowed.platform))
                    slot.load()
                    blocked.completeLoad()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertTrue(slot.isReady())
                    assertTrue(slot.show(activity) is ShowResult.Submitted)
                    assertEquals(listOf(1, 1), listOf(blocked.presentations, allowed.presentations))
                }
            }
        } finally {
            // 断言失败时也放行内存适配器，避免 SDK 的进程级协程一直等待测试信号。
            blocked.completeLoad()
            allowed.completeLoad()
        }
    }

    @Test
    fun sdkAllowsLocalInventoryBeforeSlotConfigAndRejectsAfterExplicitClose() {
        val adapter = ControlledAdapter(Platform.PANGLE, price = 1.0)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val config = AdConfig(
            units = mapOf(Placement(Platform.PANGLE, AdFormat.OPEN) to "slot_fixture_unit"),
            applySlotSwitch = true,
            defaultSlotEnabled = true,
        )
        val local = LoadProbe()
        val closed = LoadProbe()
        val events = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var sdk: ReMax
        lateinit var slot: AdSlot

        try {
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    // 没有远程配置表。未配置的应用位置可直接使用本地单元加载。
                    sdk = ReMax.initialize(
                        activity.application, config, { name, fields -> events += name to fields },
                        adapters = listOf(adapter),
                    )
                    slot = sdk.appOpen("splash")
                    slot.load(local)
                    adapter.completeLoad()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(listOf("ready"), local.results)
                    assertEquals(1, adapter.loads)
                    assertTrue(slot.isReady())

                    sdk.applyConfig(config.copy(slots = mapOf("splash" to false)))
                    assertFalse(slot.isReady())
                    slot.load(closed)
                    val beforeBlockedShow = events.size
                    assertEquals(ShowResult.Rejected("slot_disabled"), slot.show(activity))
                    assertSdkFailure(events.drop(beforeBlockedShow), "slot_disabled")
                    assertEquals(0, adapter.presentations)

                    // 位置重新变为缺省时可复用有效库存；先前已关闭的加载订阅仍应收拒绝。
                    sdk.applyConfig(config.copy(slots = mapOf("unrelated" to false)))
                    assertTrue(slot.isReady())
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    assertEquals(listOf("slot_disabled"), closed.results)
                    assertEquals(1, adapter.loads)
                }
            }
        } finally { adapter.completeLoad() }
    }

    private fun assertSdkFailure(events: List<Pair<String, Map<String, Any>>>, reason: String) {
        assertEquals(listOf(Event.POSITION.wire, Event.SHOW_FAIL.wire), events.map { it.first })
        val session = events.first().second.getValue("session_id")
        assertEquals(session, events.last().second["session_id"])
        assertEquals(reason, events.last().second["reason"])
    }

    private class LoadProbe : LoadListener {
        val results = mutableListOf<String>()
        override fun onReady() { results += "ready" }
        override fun onError(reason: String) { results += reason }
    }

    private class ControlledAdapter(
        override val platform: Platform,
        private val price: Double,
    ) : AdAdapter {
        private val loaded = CompletableDeferred<Unit>()
        var loads = 0
            private set
        var presentations = 0
            private set

        override suspend fun initialize(context: Context, credentials: Credentials) = Unit

        override suspend fun load(context: Context, spec: LoadSpec): ReadyAd {
            loads++
            loaded.await()
            return object : ReadyAd {
                override val price = this@ControlledAdapter.price

                override fun present(target: Presentation, callbacks: AdCallbacks) {
                    presentations++
                    callbacks.paid(Money(0.0, "USD"))
                    callbacks.closed()
                }
            }
        }

        fun completeLoad() {
            loaded.complete(Unit)
        }
    }
}
