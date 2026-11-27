package com.example.aicleanphonestorage

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aicleanphonestorage.feature.settings.AboutActivity
import com.example.aicleanphonestorage.testing.NoHotStartAdsRule
import com.remax.ads.AdAdapter
import com.remax.ads.AdCallbacks
import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.AdSlot
import com.remax.ads.Credentials
import com.remax.ads.LoadListener
import com.remax.ads.LoadSpec
import com.remax.ads.Money
import com.remax.ads.Placement
import com.remax.ads.Platform
import com.remax.ads.Presentation
import com.remax.ads.ReadyAd
import com.remax.ads.ReMax
import com.remax.ads.ShowResult
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 使用两个内存广告源验证风控只过滤展示候选，不联网或触发真实曝光。 */
@RunWith(AndroidJUnit4::class)
class DeviceRiskAdPresentationTest {
    @get:Rule val noHotStartAds = NoHotStartAdsRule()

    @Test
    fun blockedStockLoadsFirstButOnlyAllowedStockCanBePresented() {
        val blocked = ControlledAdapter(Platform.PANGLE, price = 9.0)
        val allowed = ControlledAdapter(Platform.MAX, price = 1.0)
        val excludedPlatforms = setOf(blocked.platform)
        val passive = LoadProbe()
        val shared = LoadProbe()
        val eligible = LoadProbe()
        val cancelled = LoadProbe()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        lateinit var slot: AdSlot

        try {
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val sdk = ReMax.initialize(
                        activity.application,
                        AdConfig(units = mapOf(
                            Placement(blocked.platform, AdFormat.OPEN) to "risk_fixture_blocked",
                            Placement(allowed.platform, AdFormat.OPEN) to "risk_fixture_allowed",
                        )),
                        { _, _ -> },
                        adapters = listOf(blocked, allowed),
                    )
                    slot = sdk.appOpen("risk_fixture_splash")
                    slot.observeReadyForShow(excludedPlatforms, passive)
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    assertEquals(listOf("no_inventory"), passive.results)
                    assertEquals(listOf(0, 0), listOf(blocked.loads, allowed.loads))

                    // 共享加载先发出，再观察可展示库存。两种观察口径可以同时存在。
                    slot.load(shared)
                    slot.observeReadyForShow(excludedPlatforms, eligible)
                    slot.observeReadyForShow(excludedPlatforms, cancelled).cancel()
                    blocked.completeLoad()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(listOf(1, 1), listOf(blocked.loads, allowed.loads))
                    assertEquals(listOf("ready"), shared.results)
                    assertTrue(slot.isReady())
                    assertFalse(slot.isReadyForShow(excludedPlatforms))
                    assertTrue(eligible.results.isEmpty())
                    assertFalse(slot.show(activity, excludedPlatforms) is ShowResult.Submitted)
                    assertEquals(listOf(0, 0), listOf(blocked.presentations, allowed.presentations))
                    allowed.completeLoad()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(listOf("ready"), eligible.results)
                    assertTrue(cancelled.results.isEmpty())
                    assertEquals(listOf(1, 1), listOf(blocked.loads, allowed.loads))

                    assertTrue(slot.show(activity, excludedPlatforms) is ShowResult.Submitted)
                    assertEquals(listOf(0, 1), listOf(blocked.presentations, allowed.presentations))
                    // 展示限制只用于当次调用。未入选的高价平台素材仍在共享库存中。
                    assertTrue(slot.isReadyForShow(setOf(allowed.platform)))
                    assertFalse(slot.isReadyForShow(Platform.entries.toSet()))
                }
            }
        } finally {
            // 断言失败时也放行内存适配器，避免 SDK 的进程级协程一直等待测试信号。
            blocked.completeLoad()
            allowed.completeLoad()
        }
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
