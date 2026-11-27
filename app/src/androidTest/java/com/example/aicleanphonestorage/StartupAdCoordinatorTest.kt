package com.example.aicleanphonestorage

import android.content.Context
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aicleanphonestorage.app.ad.FullscreenAdRequest
import com.example.aicleanphonestorage.app.ad.awaitFullscreen
import com.example.aicleanphonestorage.app.ad.awaitInventory
import com.example.aicleanphonestorage.app.ad.publishFullscreenClose
import com.example.aicleanphonestorage.databinding.ScreenStartupBinding
import com.example.aicleanphonestorage.feature.settings.AboutActivity
import com.example.aicleanphonestorage.feature.startup.*
import com.remax.ads.AdAdapter
import com.remax.ads.AdCallbacks
import com.remax.ads.AdConfig
import com.remax.ads.AdFormat
import com.remax.ads.Credentials
import com.remax.ads.Event
import com.remax.ads.LoadSpec
import com.remax.ads.Money
import com.remax.ads.Placement
import com.remax.ads.Platform
import com.remax.ads.Presentation
import com.remax.ads.ReadyAd
import com.remax.ads.ReMax
import io.docview.push.NotificationDestination
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 使用假开屏请求验证回调和生命周期，不请求真实广告。About 仅作为原生 Activity 测试宿主。 */
@RunWith(AndroidJUnit4::class)
class StartupAdCoordinatorTest {
    @get:org.junit.Rule val noHotStartAds = com.example.aicleanphonestorage.testing.NoHotStartAdsRule()

    @Test fun offlineDeadlineCancelsRequestBeforeReleasingRouteAndLateCallbackIsIgnored() =
        verifyDeadline(StartupNetworkState.OFFLINE, StartupAdWaitEnd.OFFLINE)

    @Test fun onlineDeadlineCancelsRequestBeforeReleasingRouteAndLateCallbackIsIgnored() =
        verifyDeadline(StartupNetworkState.ONLINE, StartupAdWaitEnd.TIME_LIMIT, adWaitMillis = 500L)

    private fun verifyDeadline(network: StartupNetworkState, reason: StartupAdWaitEnd, adWaitMillis: Long = 10_000L) {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var host: Host
            lateinit var complete: (Boolean) -> Unit
            lateinit var gate: FullscreenAdRequest
            var cancelled = 0
            scenario.onActivity { activity ->
                host = bind(activity, network = kotlinx.coroutines.flow.MutableStateFlow(network), adWaitMillis = adWaitMillis,
                    onRequestGate = { gate = it },
                    cancel = {
                        cancelled++
                        assertFalse("The SDK submission gate must already be cancelled", gate.cancelBeforeShow())
                        assertFalse(gate.isSubmitted)
                        assertEquals(reason, host.model.state.value.adWaitDeadline?.reason)
                        complete(false)
                        assertFalse(host.model.state.value.ready)
                    }) { _, callback -> complete = callback }
                host.model.accept(StartupEntry(NotificationDestination.NETWORK))
            }
            waitUntil {
                var ready = false
                scenario.onActivity { host.ads.windowFocusChanged(it.hasWindowFocus()); ready = host.model.state.value.ready }
                ready
            }
            scenario.onActivity {
                assertEquals(1, cancelled)
                complete(true)
                assertEquals(NotificationDestination.NETWORK, host.model.consume()?.destination)
                assertNull(host.model.consume())
            }
        }
    }

    @Test fun networkObservationStopsWithPageAndResubscribesOnlyOnResume() {
        val subscriptions = java.util.concurrent.atomic.AtomicInteger()
        val network = kotlinx.coroutines.flow.callbackFlow {
            subscriptions.incrementAndGet()
            trySend(StartupNetworkState.ONLINE)
            awaitClose { subscriptions.decrementAndGet() }
        }
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { bind(it, network = network) { _, _ -> } }
            waitUntil { subscriptions.get() == 1 }
            scenario.moveToState(Lifecycle.State.CREATED)
            waitUntil { subscriptions.get() == 0 }
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitUntil { subscriptions.get() == 1 }
        }
        waitUntil { subscriptions.get() == 0 }
    }
    @Test
    fun backgroundCancelsPendingAdAndLateCallbackCannotRequestAgain() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var host: Host
            lateinit var complete: (Boolean) -> Unit
            lateinit var gate: FullscreenAdRequest
            var requests = 0
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.onActivity { activity ->
                host =
                    bind(activity, onRequestGate = { gate = it }) { position, call ->
                        assertEquals("splash", position)
                        assertTrue(
                            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                        )
                        assertTrue(activity.hasWindowFocus())
                        requests++
                        complete = call
                    }
                host.model.accept(StartupEntry(NotificationDestination.CLEAN))
                assertEquals(0, requests)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitUntil {
                var shown = false
                scenario.onActivity {
                    host.ads.windowFocusChanged(it.hasWindowFocus())
                    shown = requests == 1
                }
                shown
            }
            scenario.onActivity {
                assertTrue(host.binding.startupProgress.isIndeterminate)
                assertEquals(View.VISIBLE, host.binding.startupProgress.visibility)
                assertFalse(host.model.state.value.ready)
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.onActivity {
                assertEquals(View.INVISIBLE, host.binding.startupProgress.visibility)
                assertEquals(View.VISIBLE, host.binding.startupProgressStatic.visibility)
                assertFalse(gate.isSubmitted)
                assertFalse(gate.cancelBeforeShow())
                assertTrue(host.model.state.value.adCompleted)
                complete(false)
                complete(true)
                assertTrue(host.model.state.value.adCompleted)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitUntil {
                var ready = false
                scenario.onActivity { ready = host.model.state.value.ready }
                ready
            }
            scenario.onActivity {
                assertEquals(1, requests)
                assertEquals(NotificationDestination.CLEAN, host.model.consume()?.destination)
                assertNull(host.model.consume())
            }
        }
    }

    @Test
    fun recreationCancelsPendingRequestAndRoutesLatestNotification() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var host: Host
            lateinit var originalModel: StartupViewModel
            lateinit var complete: (Boolean) -> Unit
            var requests = 0
            var cancelled = 0
            scenario.onActivity { activity ->
                host =
                    bind(activity, cancel = { cancelled++ }) { _, call ->
                        requests++
                        complete = call
                    }
                originalModel = host.model
                host.model.accept(StartupEntry(NotificationDestination.PHOTOS))
            }
            waitUntil {
                var shown = false
                scenario.onActivity {
                    host.ads.windowFocusChanged(it.hasWindowFocus())
                    shown = requests == 1
                }
                shown
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                host = bind(activity) { _, _ -> requests++ }
                assertSame(originalModel, host.model)
                host.model.accept(StartupEntry(NotificationDestination.SCREENSHOTS))
                host.ads.windowFocusChanged(activity.hasWindowFocus())
                assertEquals(1, requests)
                assertEquals(1, cancelled)
                complete(true)
                complete(false)
            }
            waitUntil {
                var ready = false
                scenario.onActivity { ready = host.model.state.value.ready }
                ready
            }
            scenario.onActivity {
                assertEquals(NotificationDestination.SCREENSHOTS, host.model.consume()?.destination)
                assertNull(host.model.consume())
            }
        }
    }

    @Test
    fun splashRequestWaitsForPermissionFlowCompletion() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var host: Host
            var requests = 0
            scenario.onActivity { activity ->
                host = bind(activity, permissionsComplete = false) { _, _ -> requests++ }
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .waitForIdleSync()
            scenario.onActivity { activity ->
                host.ads.windowFocusChanged(activity.hasWindowFocus())
                assertTrue(host.model.state.value.prepared)
                assertFalse(host.model.state.value.permissionCompleted)
                assertEquals(0, requests)
                host.model.permissionFinished()
            }
            waitUntil {
                scenario.onActivity { host.ads.windowFocusChanged(it.hasWindowFocus()) }
                requests == 1
            }
            scenario.onActivity {
                host.model.permissionFinished()
                assertNull(host.model.beginAd())
                assertEquals(1, requests)
            }
        }
    }

    @Test
    fun splashRequestWaitsForConsentReturnAndDoesNotRepeatOnDuplicateCompletion() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var host: Host
            lateinit var complete: (Boolean) -> Unit
            var requests = 0
            scenario.onActivity { activity ->
                host = bind(activity, consentComplete = false) { position, callback ->
                    assertEquals("splash", position)
                    assertTrue(host.model.state.value.consentCompleted)
                    requests++
                    complete = callback
                }
                host.model.accept(StartupEntry(NotificationDestination.NETWORK))
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                host.ads.windowFocusChanged(activity.hasWindowFocus())
                assertTrue(host.model.state.value.prepared)
                assertTrue(host.model.state.value.permissionCompleted)
                assertFalse(host.model.state.value.consentCompleted)
                assertEquals(0, requests)
            }
            // 等待真实首帧和调度周期，确认可见启动页也不会在同意调用返回前请求开屏。
            SystemClock.sleep(200)
            scenario.onActivity {
                assertEquals(0, requests)
                assertNull(host.model.consume())
                host.model.accept(StartupEntry(NotificationDestination.SCREENSHOTS))
                host.model.consentFinished()
            }
            waitUntil {
                scenario.onActivity { host.ads.windowFocusChanged(it.hasWindowFocus()) }
                requests == 1
            }
            scenario.onActivity {
                host.model.consentFinished()
                assertNull(host.model.beginAd())
                complete(false)
                complete(true)
            }
            waitUntil {
                var ready = false
                scenario.onActivity { ready = host.model.state.value.ready }
                ready
            }
            scenario.onActivity {
                assertEquals(1, requests)
                assertEquals(NotificationDestination.SCREENSHOTS, host.model.consume()?.destination)
                assertNull(host.model.consume())
            }
        }
    }

    @Test
    fun sdkCloseEventResumesStartupExactlyOnce() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var host: Host
            var gate: FullscreenAdRequest? = null
            lateinit var requestJob: Job
            lateinit var session: String
            lateinit var adCallbacks: AdCallbacks
            var completions = 0
            var sdkCloseEvents = 0
            scenario.onActivity { activity ->
                val adapter = object : AdAdapter {
                    override val platform = Platform.PANGLE
                    override suspend fun initialize(context: Context, credentials: Credentials) = Unit

                    override suspend fun load(context: Context, spec: LoadSpec) = object : ReadyAd {
                        override fun present(target: Presentation, callbacks: AdCallbacks) {
                            adCallbacks = callbacks
                            callbacks.paid(Money(0.0, "USD"))
                        }

                    }
                }
                val sdk = ReMax.initialize(
                    activity.application,
                    AdConfig(units = mapOf(Placement(Platform.PANGLE, AdFormat.OPEN) to "fixture")),
                    { event, attributes ->
                        if (event == Event.POSITION.wire) session = attributes.getValue("session_id") as String
                        if (event == Event.CLOSE.wire) sdkCloseEvents++
                        publishFullscreenClose(event, attributes)
                    },
                    adapters = listOf(adapter),
                )
                host = bind(activity, cancel = { requestJob.cancel() }, onRequestGate = { gate = it }) { position, finish ->
                    val activeGate = checkNotNull(gate)
                    requestJob = activity.lifecycleScope.launch {
                        val slot = sdk.appOpen(position)
                        val shown = slot.awaitInventory() && slot.awaitFullscreen(activity, activeGate, position)
                        completions++
                        finish(shown)
                    }
                }
                host.model.accept(StartupEntry(NotificationDestination.NETWORK))
            }
            waitUntil {
                var submitted = false
                scenario.onActivity {
                    host.ads.windowFocusChanged(it.hasWindowFocus())
                    submitted = gate?.isSubmitted == true
                }
                submitted
            }
            scenario.onActivity {
                publishFullscreenClose(Event.CLOSE.wire, mapOf("session_id" to "another-session"))
                publishFullscreenClose(Event.CLOSE.wire, mapOf("session_id" to session, "ad_format" to AdFormat.NATIVE.wire))
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertEquals(0, completions)
                assertFalse(host.model.state.value.adCompleted)
                // SDK 事件与关闭回调都可能到达，仍只续接一次。
                adCallbacks.closed()
                assertEquals(1, sdkCloseEvents)
            }
            waitUntil {
                var ready = false
                scenario.onActivity { ready = host.model.state.value.ready }
                ready
            }
            scenario.onActivity {
                assertEquals(1, completions)
                assertEquals(NotificationDestination.NETWORK, host.model.consume()?.destination)
                assertNull(host.model.consume())
            }
        }
    }

    private data class Host(
        val model: StartupViewModel,
        val ads: StartupAdCoordinator,
        val binding: ScreenStartupBinding,
    )

    private fun bind(
        activity: AppCompatActivity,
        permissionsComplete: Boolean = true,
        consentComplete: Boolean = true,
        network: kotlinx.coroutines.flow.Flow<StartupNetworkState> = kotlinx.coroutines.flow.MutableStateFlow(StartupNetworkState.ONLINE),
        adWaitMillis: Long = 10_000L,
        cancel: () -> Unit = {},
        onRequestGate: (FullscreenAdRequest) -> Unit = {},
        request: (String, (Boolean) -> Unit) -> Unit,
    ): Host {
        val model =
            ViewModelProvider(
                activity,
                viewModelFactory {
                    initializer {
                        StartupViewModel(SavedStateHandle(), adWaitMillis = adWaitMillis) {}
                            .also {
                                if (permissionsComplete) it.permissionFinished()
                                if (consentComplete) it.consentFinished()
                            }
                    }
                },
            )[StartupViewModel::class.java]
        val binding = ScreenStartupBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        val renderer = StartupRenderer(binding)
        activity.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onResume(owner: LifecycleOwner) = renderer.start()

                override fun onPause(owner: LifecycleOwner) = renderer.stop()

                override fun onDestroy(owner: LifecycleOwner) = renderer.dispose()
            }
        )
        activity.lifecycleScope.launch { model.state.collect(renderer::render) }
        return Host(model, StartupAdCoordinator(activity, binding.root, model,
            request = { position, gate, done -> onRequestGate(gate); request(position, done); cancel },
            network = network,
            slotEnabled = { true },
        ), binding)
    }

    private fun waitUntil(check: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (!check() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(30)
        assertTrue("Startup ad request timed out", check())
    }
}
