package com.example.aicleanphonestorage.app.risk

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aicleanphonestorage.BuildConfig
import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Credentials
import com.remax.ads.EventSink
import com.remax.ads.Platform
import com.remax.ads.ReMax
import com.remax.ads.Slot
import com.remax.ads.TestDevices
import com.remax.ads.spi.AdAdapter
import com.remax.ads.spi.AdCallbacks
import com.remax.ads.spi.LoadSpec
import com.remax.ads.spi.PlatformLoadTiming
import com.remax.ads.spi.Presentation
import com.remax.ads.spi.ReadyAd
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 仅在显式 -PlocalRiskInstrumentation=true 时编入 localRiskDebug 的测试 APK。
 * 正向策略输入是独立测试快照，不是线上 XM 检测结果；真实检测及失败放行逻辑不替换。
 * 使用同一宿主策略桥接和 ReMax 的公开平台门禁。广告库存来自内存测试适配器，不连接平台。
 * 事件交由真实 Telemetry 转换后进入测试收件箱，不上传测试埋点到数数。
 */
@RunWith(AndroidJUnit4::class)
class LocalRiskRestrictionDeviceTest {
    private lateinit var remaxGate: InMemoryReMaxGate

    @Before
    fun awaitActualDetectionAndRequireIsolatedLocalPackage() = runBlocking {
        assertEquals("local", BuildConfig.FLAVOR)
        assertEquals("riskDebug", BuildConfig.BUILD_TYPE)
        assertEquals(
            "com.hotpotgames.happysave.global",
            InstrumentationRegistry.getInstrumentation().targetContext.packageName,
        )
        // 本进程真实检测先结束，避免测试快照与应用的首次检测释放相互覆盖。
        withTimeout(20_000L) { DeviceRiskRuntime.awaitInitialDecision() }
        assertEquals(emptySet<Platform>(), DeviceRiskRuntime.blockedPlatforms.value)
        remaxGate = withContext(Dispatchers.Main.immediate) {
            InMemoryReMaxGate(InstrumentationRegistry.getInstrumentation().targetContext)
        }
        eventually { remaxGate.readyPlatforms() == Platform.entries.toSet() }
    }

    @Test
    fun policiesAndOverlappingSignalsControlActualReMaxPlatformsIncludingMax() = runBlocking {
        withBridge(DeviceAdRiskConfig()) { bridge, config, _ ->
            bridge.apply(DeviceRiskSnapshot(setOf(DeviceRiskSignal.VPN, DeviceRiskSignal.DNS)))
            awaitPolicy(bridge, emptyMap())
            assertPlatforms(emptySet()) // -1 不施加平台限制。

            config.value = DeviceAdRiskConfig(vpnAdConfig = 0)
            awaitPolicy(bridge, mapOf(DeviceRiskSignal.VPN to 0))
            assertPlatforms(setOf(Platform.ADMOB))

            config.value = DeviceAdRiskConfig(vpnAdConfig = 0, dnsAdConfig = 1)
            awaitPolicy(bridge, mapOf(DeviceRiskSignal.VPN to 0, DeviceRiskSignal.DNS to 1))
            assertPlatforms(Platform.entries.toSet())

            // 移除全平台风险后，重叠的 VPN 风险仍保留 ADMOB 限制。
            config.value = DeviceAdRiskConfig(vpnAdConfig = 0)
            awaitPolicy(bridge, mapOf(DeviceRiskSignal.VPN to 0))
            assertPlatforms(setOf(Platform.ADMOB))

            config.value = DeviceAdRiskConfig()
            awaitPolicy(bridge, emptyMap())
            assertPlatforms(emptySet())
        }
    }

    @Test
    fun allNineSignalsReportExactEventsOnceAfterRestrictionsReallyApply() = runBlocking {
        for ((policy, scope) in listOf(0 to "admob", 1 to "all")) {
            withBridge(allPolicies(policy)) { bridge, config, events ->
                bridge.apply(DeviceRiskSnapshot(DeviceRiskSignal.entries.toSet()))
                awaitPolicy(bridge, DeviceRiskSignal.entries.associateWith { policy })
                assertPlatforms(if (policy == 0) setOf(Platform.ADMOB) else Platform.entries.toSet())
                assertTrue("No report before the initial APPLIED decision", events.isEmpty())
                bridge.confirmInitialDecision()
                eventually { events.size == EXPECTED_EVENTS.size }
                assertEquals(EXPECTED_EVENTS, events.map { it.name }.toSet())
                assertTrue(events.all { it.parameters == mapOf("scope" to scope) })

                // 更新配置、重复快照及撤销再恢复都不重复统计同进程同一风险维度。
                config.value = DeviceAdRiskConfig()
                awaitPolicy(bridge, emptyMap())
                config.value = allPolicies(policy)
                awaitPolicy(bridge, DeviceRiskSignal.entries.associateWith { policy })
                bridge.apply(DeviceRiskSnapshot(DeviceRiskSignal.entries.toSet()))
                awaitPolicy(bridge, DeviceRiskSignal.entries.associateWith { policy })
                delay(150L) // 给独立遥测 collector 一次明确的重复派发观察窗口。
                assertEquals(EXPECTED_EVENTS.size, events.size)
            }
        }
    }

    @Test
    fun detectorFailureAndDeadlineReleaseActualReMaxRestrictionsAndWaitingAds() = runBlocking {
        for (timeout in listOf(false, true)) {
            withBridge(allPolicies(1)) { bridge, _, events ->
                bridge.apply(DeviceRiskSnapshot(DeviceRiskSignal.entries.toSet()))
                awaitPolicy(bridge, DeviceRiskSignal.entries.associateWith { 1 })
                assertPlatforms(Platform.entries.toSet())
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                try {
                    val detector = DeviceRiskCoordinator(
                        scope = scope,
                        detect = {
                            if (timeout) awaitCancellation()
                            throw DeviceRiskUnavailableException(DeviceRiskUnavailableReason.SDK_ERROR)
                        },
                        apply = { error("Unavailable detector must never apply a snapshot") },
                        release = bridge::releaseForUnavailable,
                        timeoutMillis = 100L,
                    )
                    withTimeout(2_000L) { detector.awaitInitialDecision() }
                    assertEquals(
                        if (timeout) DeviceRiskStatus.TIMED_OUT else DeviceRiskStatus.FAILED_OPEN,
                        detector.state.value,
                    )
                    awaitPolicy(bridge, emptyMap())
                    assertPlatforms(emptySet())
                    assertTrue("Failed/timed-out decisions must not report Ad_Block", events.isEmpty())
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    private suspend fun withBridge(
        initial: DeviceAdRiskConfig,
        test: suspend (DeviceRiskPolicyBridge, MutableStateFlow<DeviceAdRiskConfig>, List<Event>) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val config = MutableStateFlow(initial)
        val events = CopyOnWriteArrayList<Event>()
        val telemetry = DeviceRiskTelemetry(eventSink = { name, params ->
            events += Event(name, params.toMap())
        })
        val bridge = DeviceRiskPolicyBridge(
            scope, config, remaxGate::updateRestriction, telemetry::reportAdBlock,
        )
        try {
            test(bridge, config, events)
        } finally {
            // 释放本测试实例的限制与桥接协程，无需修改生产配置。
            withContext(Dispatchers.Main.immediate) { bridge.releaseForUnavailable() }
            try { withTimeout(2_000L) { bridge.awaitSynchronized() } }
            finally { scope.cancel() }
            assertPlatforms(emptySet())
        }
    }

    private suspend fun awaitPolicy(bridge: DeviceRiskPolicyBridge, expected: Map<DeviceRiskSignal, Int>) {
        // Flow 发布异步，不用旧版本的 awaitSynchronized() 结果作为新配置已处理的证明。
        eventually {
            bridge.blockedSignals() == expected &&
                remaxGate.readyPlatforms() == Platform.entries.toSet() - platformsFor(expected)
        }
        assertTrue(withTimeout(2_000L) { bridge.awaitSynchronized() })
    }

    private suspend fun assertPlatforms(blocked: Set<Platform>) {
        assertEquals("ReMax eligible platforms", Platform.entries.toSet() - blocked, remaxGate.readyPlatforms())
    }

    private fun platformsFor(policies: Map<DeviceRiskSignal, Int>): Set<Platform> =
        if (1 in policies.values) Platform.entries.toSet()
        else if (0 in policies.values) setOf(Platform.ADMOB) else emptySet()

    private suspend fun eventually(condition: suspend () -> Boolean) {
        withTimeout(3_000L) { while (!condition()) delay(10L) }
    }

    private fun allPolicies(policy: Int) = DeviceAdRiskConfig(
        vpnAdConfig = policy, dnsAdConfig = policy, ipAdConfig = policy,
        simulatorAdConfig = policy, adbAdConfig = policy, simAdConfig = policy,
        noGpAdConfig = policy, sys9LowAdConfig = policy, playAdConfig = policy,
    )

    private data class Event(val name: String, val parameters: Map<String, Any>)

    private companion object {
        val EXPECTED_EVENTS = setOf(
            "Ad_Block_VPN", "Ad_Block_DNS", "Ad_Block_IP", "Ad_Block_Simulator", "Ad_Block_ADB",
            "Ad_Block_SIM", "Ad_Block_No_GP", "Ad_Block_Sys_9_Low", "Ad_Block_Play",
        )
    }
}

/** 每个平台单独使用一个点位，从真实 ReMax 库存资格读取限制效果。 */
private class InMemoryReMaxGate(context: Context) {
    private val blocked = MutableStateFlow(emptySet<Platform>())
    private val sdk = ReMax.initialize(
        context,
        AdConfig(
            credentials = mapOf(Platform.ADMOB to Credentials(appId = "ca-app-pub-3940256099942544~3347511713")),
            slotOverrides = Platform.entries.associate { platform ->
                Slot(AdFormat.OPEN, testPlacement(platform)) to mapOf(platform to listOf(testPlacement(platform)))
            },
        ),
        EventSink { _, _ -> },
        adapters = Platform.entries.map(::FixtureAdapter),
    )
    private val slots = Platform.entries.associateWith { sdk.appOpen(testPlacement(it)) }

    init {
        slots.values.forEach { it.load() }
    }

    fun updateRestriction(platform: Platform, restricted: Boolean): Boolean {
        blocked.update { current -> if (restricted) current + platform else current - platform }
        sdk.updateConfig { it.copy(blockedPlatforms = blocked.value) }
        return true
    }

    suspend fun readyPlatforms(): Set<Platform> = withContext(Dispatchers.Main.immediate) {
        slots.filterValues { it.isReady() }.keys
    }

    private fun testPlacement(platform: Platform) = "risk_fixture_${platform.name}"

    private class FixtureAdapter(override val platform: Platform) : AdAdapter {
        override suspend fun initialize(context: Context, credentials: Credentials, testDevices: TestDevices) = Unit

        override suspend fun load(context: Context, spec: LoadSpec, timing: PlatformLoadTiming): ReadyAd = object : ReadyAd {
            override fun present(target: Presentation, callbacks: AdCallbacks) {
                error("Risk eligibility tests only inspect preloaded inventory")
            }
        }
    }
}
