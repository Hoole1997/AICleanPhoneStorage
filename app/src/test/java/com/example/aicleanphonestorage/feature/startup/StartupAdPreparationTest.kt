package com.example.aicleanphonestorage.feature.startup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import io.docview.push.NotificationDestination
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupAdPreparationTest {
    @Test
    fun eligibleAdsCanStartWhileNotificationWindowPausesPresentation() {
        var requests = 0
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            requests++
            true
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.consentCheckStarted(allowAds = false)
            assertTrue(vm.state.value.startupRequestsStarted)
            vm.visibilityChanged(false) // 系统通知弹窗让宿主暂停但仍停在 STARTED。
            vm.consentEligibilityChanged(allowAds = true)
            runCurrent()

            assertEquals(1, requests)
            assertTrue(vm.state.value.adPreparationCompleted)
            assertFalse(vm.state.value.permissionCompleted)
            assertNull(vm.beginAd())
        }
    }

    @Test
    fun revokedCachedConsentDoesNotUseTheLoadBudgetWhileWaitingForNewConsent() {
        var requests = 0
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            requests++
            true
        }) { vm ->
            vm.consentCheckStarted(allowAds = true)
            runCurrent()

            vm.consentEligibilityChanged(allowAds = false)
            runCurrent()
            advanceTimeBy(11_000)
            runCurrent()
            assertTrue(vm.state.value.startupRequestsStarted)
            assertFalse(vm.state.value.adPreparationCompleted)
            assertEquals(0, requests)

            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.permissionFinished()
            vm.consentFinished(allowAds = true)
            runCurrent()
            assertEquals(1, requests)
            assertTrue(vm.state.value.adPreparationCompleted)
        }
    }

    @Test
    fun dispatchOpensPermissionWhileConsentAndInventoryArePending() {
        val inventory = CompletableDeferred<Boolean>()
        var loads = 0
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            loads++
            inventory.await()
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            assertEquals(0, loads)
            assertFalse(vm.state.value.startupRequestsStarted)

            vm.consentCheckStarted(allowAds = true)
            assertTrue(vm.state.value.startupRequestsStarted)
            assertFalse(vm.state.value.consentCompleted)
            runCurrent()
            assertEquals(1, loads)
            assertFalse(vm.state.value.adPreparationCompleted)
            assertFalse(vm.state.value.permissionCompleted)
            assertNull(vm.beginAd())

            vm.consentFinished()
            vm.consentFinished()
            runCurrent()
            assertEquals(1, loads)
            inventory.complete(true)
            runCurrent()
            assertTrue(vm.state.value.adPreparationCompleted)
            assertFalse(vm.state.value.permissionCompleted)
            assertNull(vm.beginAd())

            vm.permissionFinished()
            val request = requireNotNull(vm.beginAd())
            assertTrue(vm.canPresentAd(request))
        }
    }

    @Test
    fun permissionCanCompleteBeforeConsentEligibilityChangesAndConsentFinishes() {
        var loads = 0
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            loads++
            true
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.consentCheckStarted(allowAds = false)
            assertTrue(vm.state.value.startupRequestsStarted)
            vm.permissionFinished()
            runCurrent()
            assertEquals(0, loads)
            assertFalse(vm.state.value.consentCompleted)
            assertNull(vm.beginAd())

            vm.consentEligibilityChanged(allowAds = true)
            runCurrent()
            assertEquals(1, loads)
            assertTrue(vm.state.value.adPreparationCompleted)
            assertNull(vm.beginAd())

            vm.consentFinished(allowAds = true)
            runCurrent()
            assertEquals(1, loads)
            assertNotNull(vm.beginAd())
        }
    }

    @Test
    fun consentAndPermissionResultsDoNotSkipPendingInventory() {
        val inventory = CompletableDeferred<Boolean>()
        test(prepareColdAds = { inventory.await() }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.consentCheckStarted(allowAds = true)
            vm.permissionFinished()
            vm.consentFinished()
            runCurrent()
            assertFalse(vm.state.value.adPreparationCompleted)
            assertNull(vm.beginAd())

            inventory.complete(true)
            runCurrent()
            assertNotNull(vm.beginAd())
        }
    }

    @Test
    fun preparationDefersLoadingUntilForegroundAndDoesNotRepeatOnResume() {
        var loads = 0
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            loads++
            true
        }) { vm ->
            vm.consentCheckStarted(allowAds = true)
            advanceTimeBy(1_500)
            runCurrent()
            assertEquals(0, loads)
            assertFalse(vm.state.value.adPreparationCompleted)

            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            runCurrent()
            assertEquals(1, loads)
            assertTrue(vm.state.value.adPreparationCompleted)

            vm.loadingVisibilityChanged(false)
            vm.visibilityChanged(false)
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            runCurrent()
            assertEquals(1, loads)
        }
    }

    @Test
    fun offlinePreparationCancelsAtThreeSecondsOfContinuousForegroundOffline() {
        var cancelled = false
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.networkChanged(StartupNetworkState.OFFLINE)
            vm.consentCheckStarted(allowAds = true)
            vm.consentFinished()
            runCurrent()
            advanceTimeBy(2_000)
            vm.loadingVisibilityChanged(false)
            vm.visibilityChanged(false)
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()
            assertFalse(cancelled)
            assertFalse(vm.state.value.adPreparationCompleted)

            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.networkChanged(StartupNetworkState.OFFLINE)
            runCurrent()
            advanceTimeBy(2_999)
            runCurrent()
            assertFalse(cancelled)
            advanceTimeBy(1)
            runCurrent()
            assertTrue(cancelled)
            assertPreparationSkipped(vm)
        }
    }

    @Test
    fun overallDeadlineSkipsPresentationWhenPreparationDoesNotFinish() =
        test(prepareColdAds = { awaitCancellation() }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.consentCheckStarted(allowAds = true)
            vm.consentFinished()
            advanceTimeBy(vm.adWaitMillis - 1)
            runCurrent()
            assertFalse(vm.state.value.adPreparationCompleted)

            advanceTimeBy(1)
            runCurrent()
            assertPreparationSkipped(vm)
        }

    @Test
    fun preparationFailureStillRequiresFinalConsentToRoute() =
        test(prepareColdAds = { error("Test preparation failure") }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.consentCheckStarted(allowAds = true)
            vm.permissionFinished()
            runCurrent()
            assertTrue(vm.state.value.adPreparationCompleted)
            assertFalse(vm.state.value.consentCompleted)
            assertNull(vm.beginAd())
            assertNull(vm.consume())

            vm.consentFinished()
            runCurrent()
            assertEquals(NotificationDestination.HOME, vm.consume()?.destination)
        }

    @Test
    fun disallowedConsentDoesNotLoadOrDelayPermissionGate() {
        var loads = 0
        test(prepareColdAds = {
            loads++
            true
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.consentCheckStarted(allowAds = false)
            assertTrue(vm.state.value.startupRequestsStarted)
            vm.consentFinished(allowAds = false)
            runCurrent()
            assertEquals(0, loads)
            assertPreparationSkipped(vm)
        }
    }

    @Test
    fun timeSpentLoadingReducesPresentationBudgetButPermissionTimeDoesNot() =
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            delay(4_000)
            true
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.consentCheckStarted(allowAds = true)
            vm.consentFinished()
            runCurrent()
            // 权限窗口可在开屏仍加载时覆盖宿主。计入加载耗时，不计入加载结束后的权限等待。
            vm.loadingVisibilityChanged(false)
            vm.visibilityChanged(false)
            advanceTimeBy(4_000)
            runCurrent()
            assertTrue(vm.state.value.adPreparationCompleted)

            advanceTimeBy(15_000)
            runCurrent()
            assertNull(vm.beginAd())
            vm.permissionFinished()
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)

            val request = requireNotNull(vm.beginAd())
            advanceTimeBy(5_999)
            runCurrent()
            assertTrue(vm.canPresentAd(request))
            assertNull(vm.state.value.adWaitDeadline)

            advanceTimeBy(1)
            runCurrent()
            assertFalse(vm.canPresentAd(request))
            assertEquals(StartupAdWaitDeadline(request, StartupAdWaitEnd.TIME_LIMIT), vm.state.value.adWaitDeadline)
        }

    private fun assertPreparationSkipped(vm: StartupViewModel) {
        assertTrue(vm.state.value.startupRequestsStarted)
        assertTrue(vm.state.value.adPreparationCompleted)
        assertTrue(vm.state.value.adCompleted)
        assertFalse(vm.state.value.permissionCompleted)
        assertNull(vm.beginAd())
        assertNull(vm.consume())

        vm.permissionFinished()
        assertEquals(NotificationDestination.HOME, vm.consume()?.destination)
    }

    private fun test(
        prepareColdAds: suspend (awaitForeground: suspend () -> Unit) -> Boolean,
        block: TestScope.(StartupViewModel) -> Unit,
    ) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val vm = StartupViewModel(
                SavedStateHandle(),
                clock = { testScheduler.currentTime },
                prepareColdAds = prepareColdAds,
            ) {}
            store.put("startup", vm)
            vm.accept(StartupEntry(NotificationDestination.HOME))
            runCurrent()
            block(vm)
        } finally {
            store.clear()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
