package com.example.aicleanphonestorage

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aicleanphonestorage.app.ad.AdEntryAttempt
import com.example.aicleanphonestorage.app.ad.FullscreenAdRequest
import com.example.aicleanphonestorage.app.ad.awaitFullscreen
import com.example.aicleanphonestorage.app.ad.canPresentAdIn
import com.example.aicleanphonestorage.feature.settings.AboutActivity
import com.example.aicleanphonestorage.testing.NoHotStartAdsRule
import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Credentials
import com.remax.ads.Event
import com.remax.ads.Money
import com.remax.ads.Placement
import com.remax.ads.Platform
import com.remax.ads.ReMax
import com.remax.ads.TestDevices
import com.remax.ads.spi.AdAdapter
import com.remax.ads.spi.AdCallbacks
import com.remax.ads.spi.LoadSpec
import com.remax.ads.spi.PlatformLoadTiming
import com.remax.ads.spi.Presentation
import com.remax.ads.spi.ReadyAd
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 使用内存适配器验证全屏广告未回调 onClose 时的宿主自愈以及无库存交由 SDK 记录 ad_position。 */
@RunWith(AndroidJUnit4::class)
class FullscreenAdRecoveryDeviceTest {
    @get:Rule val noHotStartAds = NoHotStartAdsRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun missingCloseCallbackRecoversAfterHostReturnsAndUnblocksNextFullscreenAd() {
        val loaded = CompletableDeferred<Unit>()
        val sdkEvents = CopyOnWriteArrayList<Pair<String, Map<String, Any>>>()
        val hostEvents = CopyOnWriteArrayList<Pair<String, Map<String, Any>>>()
        var firstDone: Boolean? = null
        var secondDone: Boolean? = null
        lateinit var sdk: ReMax

        try {
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                waitUntil {
                    var focused = false
                    scenario.onActivity { focused = it.canPresentAdIn() }
                    focused
                }
                scenario.onActivity { activity ->
                    val adapter = object : AdAdapter {
                        override val platform = Platform.PANGLE
                        override suspend fun initialize(context: Context, credentials: Credentials, testDevices: TestDevices) = Unit
                        override suspend fun load(context: Context, spec: LoadSpec, timing: PlatformLoadTiming): ReadyAd {
                            loaded.await()
                            return object : ReadyAd {
                                override fun present(target: Presentation, callbacks: AdCallbacks) {
                                    // 故意不回调 closed()，模拟平台遗漏关闭回调。
                                    callbacks.impression()
                                    callbacks.paid(Money(0.0, "USD"))
                                }
                            }
                        }
                    }
                    sdk = ReMax.initialize(
                        activity.application,
                        AdConfig(units = mapOf(Placement(Platform.PANGLE, AdFormat.INTERSTITIAL) to listOf("recovery_unit"))),
                        { name, fields -> sdkEvents += name to fields },
                        adapters = listOf(adapter),
                    )
                    val slot = sdk.interstitial("recovery_first")
                    slot.load()
                    loaded.complete(Unit)
                }
                waitUntil {
                    var ready = false
                    scenario.onActivity { ready = sdk.interstitial("recovery_first").isReady() }
                    ready
                }
                scenario.onActivity { activity ->
                    val attempt = AdEntryAttempt("recovery_first", AdFormat.INTERSTITIAL, emit = { n, f -> hostEvents += n to f })
                    val gate = FullscreenAdRequest(canPresent = { activity.canPresentAdIn() })
                    activity.lifecycleScope.launch {
                        firstDone = sdk.interstitial("recovery_first").awaitFullscreen(activity, gate, "recovery_first", attempt)
                    }
                }
                waitUntil { hostEvents.any { it.first == "ad_entry_result" && it.second["position"] == "recovery_first" } }
                // 模拟广告页盖住宿主后又退回宿主且未收到 onClose。
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                waitUntil { firstDone != null }
                assertEquals(true, firstDone)
                val waitEnd = hostEvents.single { it.first == "ad_host_wait_end" }.second
                assertEquals("host_resumed", waitEnd["release_path"])

                // 恢复后立刻发起无库存全屏请求：不得因 fullscreen_busy 被拦，且 SDK 应上报 ad_position + ad_show_fail。
                val sdkBeforeSecond = sdkEvents.size
                scenario.onActivity { activity ->
                    val attempt = AdEntryAttempt("recovery_empty", AdFormat.OPEN, emit = { n, f -> hostEvents += n to f })
                    val gate = FullscreenAdRequest(canPresent = { activity.canPresentAdIn() })
                    activity.lifecycleScope.launch {
                        secondDone = sdk.appOpen("recovery_empty").awaitFullscreen(activity, gate, "recovery_empty", attempt)
                    }
                }
                waitUntil("secondDone host=$hostEvents sdk=${sdkEvents.drop(sdkBeforeSecond)}") { secondDone != null }
                assertFalse("host=$hostEvents sdk=${sdkEvents.drop(sdkBeforeSecond)}", requireNotNull(secondDone))
                waitUntil("sdkEvents host=$hostEvents sdk=${sdkEvents.drop(sdkBeforeSecond)}") {
                    sdkEvents.drop(sdkBeforeSecond).size >= 2
                }
                val secondSdkEvents = sdkEvents.drop(sdkBeforeSecond)
                assertEquals(listOf(Event.POSITION.wire, Event.SHOW_FAIL.wire), secondSdkEvents.map { it.first })
                assertEquals("recovery_empty", secondSdkEvents.first().second["position"])
                assertEquals(0, secondSdkEvents.first().second["loading_platform_count"])
                assertEquals("no_inventory", secondSdkEvents.last().second["reason"])
                val secondEntry = hostEvents.last { it.first == "ad_entry_result" }.second
                assertEquals("sdk_called", secondEntry["result"])
            }
        } finally {
            loaded.complete(Unit)
        }
    }

    private fun waitUntil(message: String = "Condition timed out", condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000L
        while (!condition() && SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(50L)
        }
        assertTrue(message, condition())
    }
}
