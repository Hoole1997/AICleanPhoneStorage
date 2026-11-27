package com.example.aicleanphonestorage.feature.startup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.example.aicleanphonestorage.app.ad.AdEntrySkip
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
            null
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.startAdPreparation()
            vm.visibilityChanged(false) // 系统通知弹窗让宿主暂停但仍停在 STARTED。
            runCurrent()

            assertEquals(1, requests)
            assertTrue(vm.state.value.adPreparationCompleted)
            assertFalse(vm.state.value.permissionCompleted)
            assertNull(vm.beginAd())
        }
    }

    @Test
    fun preparationAndPermissionAreIndependent() {
        val inventory = CompletableDeferred<AdEntrySkip?>()
        var loads = 0
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            loads++
            inventory.await()
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            assertEquals(0, loads)

            vm.startAdPreparation()
            runCurrent()
            assertEquals(1, loads)
            assertFalse(vm.state.value.adPreparationCompleted)
            assertFalse(vm.state.value.permissionCompleted)
            assertNull(vm.beginAd())

            runCurrent()
            assertEquals(1, loads)
            inventory.complete(null)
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
    fun permissionResultDoesNotSkipPendingInventory() {
        val inventory = CompletableDeferred<AdEntrySkip?>()
        test(prepareColdAds = { inventory.await() }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.startAdPreparation()
            vm.permissionFinished()
            runCurrent()
            assertFalse(vm.state.value.adPreparationCompleted)
            assertNull(vm.beginAd())

            inventory.complete(null)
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
            null
        }) { vm ->
            vm.startAdPreparation()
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
            vm.startAdPreparation()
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
            vm.startAdPreparation()
            advanceTimeBy(vm.adWaitMillis - 1)
            runCurrent()
            assertFalse(vm.state.value.adPreparationCompleted)

            advanceTimeBy(1)
            runCurrent()
            assertPreparationSkipped(vm)
        }

    @Test
    fun preparationFailureAllowsRouteWithoutConsentCallback() =
        test(prepareColdAds = { error("Test preparation failure") }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.startAdPreparation()
            vm.permissionFinished()
            runCurrent()
            assertTrue(vm.state.value.adPreparationCompleted)
            assertNull(vm.beginAd())
            runCurrent()
            assertEquals(NotificationDestination.HOME, vm.consume()?.destination)
        }

    @Test
    fun timeSpentLoadingReducesPresentationBudgetButPermissionTimeDoesNot() =
        test(prepareColdAds = { awaitForeground ->
            awaitForeground()
            delay(4_000)
            null
        }) { vm ->
            vm.loadingVisibilityChanged(true)
            vm.visibilityChanged(true)
            vm.startAdPreparation()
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
        assertTrue(vm.state.value.adPreparationCompleted)
        assertTrue(vm.state.value.adCompleted)
        assertFalse(vm.state.value.permissionCompleted)
        assertNull(vm.beginAd())
        assertNull(vm.consume())

        vm.permissionFinished()
        assertEquals(NotificationDestination.HOME, vm.consume()?.destination)
    }

    private fun test(
        prepareColdAds: suspend (awaitForeground: suspend () -> Unit) -> AdEntrySkip?,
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
