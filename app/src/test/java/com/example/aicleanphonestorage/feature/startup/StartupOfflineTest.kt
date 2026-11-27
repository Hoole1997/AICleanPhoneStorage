package com.example.aicleanphonestorage.feature.startup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import io.docview.push.NotificationDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupOfflineTest {
    private fun test(block: TestScope.(StartupViewModel) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
        val store = ViewModelStore().apply { put("startup", vm) }
        try {
            vm.accept(StartupEntry(NotificationDestination.SCREENSHOTS))
            vm.permissionFinished()
            vm.startAdPreparation()
            vm.visibilityChanged(true)
            runCurrent()
            block(vm)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun offlineThreeSecondsRequiresRequestCleanupThenNavigatesOnlyOnce() = test { vm ->
        vm.networkChanged(StartupNetworkState.OFFLINE)
        val id = requireNotNull(vm.beginAd())
        runCurrent()
        advanceTimeBy(2_999); runCurrent()
        assertNull(vm.state.value.adWaitDeadline)
        advanceTimeBy(1); runCurrent()
        assertEquals(StartupAdWaitDeadline(id, StartupAdWaitEnd.OFFLINE), vm.state.value.adWaitDeadline)
        assertFalse(vm.canPresentAd(id))
        assertNull(vm.consume())
        vm.adWaitReleased(id) {
            vm.adFinished(id) // 取消可能同步收到迟到回调；先清理再导航。
            assertNull(vm.consume())
        }
        assertEquals(NotificationDestination.SCREENSHOTS, vm.consume()?.destination)
        vm.adFinished(id)
        assertNull(vm.consume())
    }

    @Test fun reconnectCancelsCountdownAndNextDisconnectStartsNewThreeSeconds() = test { vm ->
        vm.networkChanged(StartupNetworkState.OFFLINE)
        vm.beginAd(); runCurrent()
        advanceTimeBy(2_000); runCurrent()
        vm.networkChanged(StartupNetworkState.ONLINE)
        advanceTimeBy(2_000); runCurrent()
        assertNull(vm.state.value.adWaitDeadline)
        vm.networkChanged(StartupNetworkState.OFFLINE); runCurrent()
        advanceTimeBy(2_999); runCurrent()
        assertNull(vm.state.value.adWaitDeadline)
        advanceTimeBy(1); runCurrent()
        assertEquals(StartupAdWaitEnd.OFFLINE, vm.state.value.adWaitDeadline?.reason)
    }

    @Test fun afterSubmissionOfflineAndOverallDeadlinesCannotReleaseRoute() = test { vm ->
        vm.networkChanged(StartupNetworkState.OFFLINE)
        val id = requireNotNull(vm.beginAd()); runCurrent()
        advanceTimeBy(3_000); runCurrent()
        assertEquals(StartupAdWaitDeadline(id, StartupAdWaitEnd.OFFLINE), vm.state.value.adWaitDeadline)
        // 门闩已提交，只清理截止信号；等待真实展示的关闭回调。
        vm.adSubmitted(id)
        advanceTimeBy(vm.adWaitMillis); runCurrent()
        assertNull(vm.state.value.adWaitDeadline)
        assertFalse(vm.state.value.ready)
        vm.adFinished(id)
        assertNotNull(vm.consume())
    }

    @Test fun hiddenPageStopsTimerAndReturnRequiresFreshOfflineObservation() = test { vm ->
        vm.networkChanged(StartupNetworkState.OFFLINE)
        vm.beginAd(); runCurrent()
        advanceTimeBy(2_000); runCurrent()
        vm.visibilityChanged(false)
        advanceTimeBy(2_000); runCurrent()
        assertNull(vm.state.value.adWaitDeadline)
        vm.visibilityChanged(true)
        advanceTimeBy(1_000); runCurrent()
        assertNull(vm.state.value.adWaitDeadline)
        vm.networkChanged(StartupNetworkState.OFFLINE); runCurrent()
        advanceTimeBy(3_000); runCurrent()
        assertEquals(StartupAdWaitEnd.OFFLINE, vm.state.value.adWaitDeadline?.reason)
    }

    @Test fun unknownConnectivityUsesOverallDeadline() = test { vm ->
        vm.networkChanged(StartupNetworkState.UNKNOWN)
        val id = requireNotNull(vm.beginAd()); runCurrent()
        advanceTimeBy(vm.adWaitMillis - 1); runCurrent()
        assertNull(vm.state.value.adWaitDeadline)
        advanceTimeBy(1); runCurrent()
        assertEquals(StartupAdWaitDeadline(id, StartupAdWaitEnd.TIME_LIMIT), vm.state.value.adWaitDeadline)
        assertFalse(vm.canPresentAd(id))
        assertFalse(vm.state.value.ready)
        vm.adWaitReleased(id)
        assertTrue(vm.state.value.ready)
    }

    @Test fun skipBeforeRequestAvoidsAdsAndDoesNotStartMinimumStay() = test { vm ->
        vm.skipAd()
        assertNull(vm.beginAd())
        assertEquals(NotificationDestination.SCREENSHOTS, vm.consume()?.destination)
    }

    @Test fun notificationDuringOfflineWaitKeepsLatestRouteAndNewVisitDoesNotReuseOldTimeout() = test { vm ->
        vm.networkChanged(StartupNetworkState.OFFLINE)
        val id = requireNotNull(vm.beginAd()); runCurrent()
        advanceTimeBy(2_000); runCurrent()
        vm.accept(StartupEntry(NotificationDestination.NETWORK))
        advanceTimeBy(1_000); runCurrent()
        vm.adWaitReleased(id)
        assertEquals(NotificationDestination.NETWORK, vm.consume()?.destination)
        vm.accept(StartupEntry(NotificationDestination.HOME, hotStart = true))
        vm.networkChanged(StartupNetworkState.ONLINE)
        val next = requireNotNull(vm.beginAd())
        vm.adWaitReleased(id)
        vm.adFinished(id)
        assertFalse(vm.state.value.ready)
        vm.adFinished(next)
        advanceTimeBy(3_000); runCurrent()
        assertTrue(requireNotNull(vm.consume()).hotStart)
    }
}
