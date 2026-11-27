package com.example.aicleanphonestorage.feature.startup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import io.docview.push.NotificationDestination
import io.docview.push.analytics.NotificationTriggerSource
import com.example.aicleanphonestorage.feature.push.NotificationClickContext
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupViewModelTest {
    @Test
    fun notificationEntryIsConsumedBeforeStartupFinishesAndStaysConsumedAfterRestore() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val saved = SavedStateHandle()
            val snapshot = requireNotNull(NotificationClickContext.create("local", "Title", "Body", true, "unlock"))
            val model = StartupViewModel(saved, clock = { testScheduler.currentTime }) {}
            model.accept(StartupEntry(NotificationDestination.CLEAN, notification = snapshot))
            // 不等待语言、权限或广告；进入启动页即消费，业务路由不受影响。
            assertFalse(model.state.value.prepared)
            assertFalse(model.state.value.ready)
            assertEquals(snapshot, model.consumeNotificationEntry())
            assertNull(model.consumeNotificationEntry())
            assertEquals(NotificationDestination.CLEAN, model.entry().destination)
            assertNull(model.entry().notification)

            val restored = StartupViewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }),
                clock = { testScheduler.currentTime }) {}
            assertTrue(restored.hasEntry())
            assertNull(restored.consumeNotificationEntry())
            assertEquals(NotificationDestination.CLEAN, restored.entry().destination)
            restored.permissionFinished()
            restored.startAdPreparation()
            runCurrent()
            restored.adFinished(requireNotNull(restored.beginAd()))
            advanceTimeBy(3_000)
            runCurrent()
            val home = requireNotNull(restored.consume())
            assertEquals(NotificationDestination.CLEAN, home.destination)
            assertNull(home.notification)
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun eachNewNotificationDuringStartupGetsOneEntryEvenWithIdenticalContent() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val model = StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
            val snapshot = requireNotNull(NotificationClickContext.create("remote", "Same title", "Same body", false, "fcm"))
            for (destination in listOf(NotificationDestination.PHOTOS, NotificationDestination.HOME)) {
                model.accept(StartupEntry(destination, notification = snapshot))
                assertEquals(snapshot, model.consumeNotificationEntry())
                assertNull(model.consumeNotificationEntry())
                assertEquals(destination, model.entry().destination)
            }
            model.accept(StartupEntry(NotificationDestination.HOME, hotStart = true))
            assertNull(model.consumeNotificationEntry())
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun adPreparationMustFinishBeforeRequestAndKeepsLatestNotification() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val vm = StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
            store.put("startup", vm)
            vm.accept(StartupEntry(NotificationDestination.NETWORK))
            vm.permissionFinished()
            runCurrent()
            // 语言和通知权限就绪后，仍需准备开屏库存。
            advanceTimeBy(30_000)
            runCurrent()
            assertTrue(vm.state.value.prepared)
            assertTrue(vm.state.value.permissionCompleted)
            assertFalse(vm.canRequestAd())
            assertNull(vm.beginAd())
            assertNull(vm.consume())

            vm.accept(StartupEntry(NotificationDestination.LARGE_FILES))
            vm.startAdPreparation()
            val request = requireNotNull(vm.beginAd())
            vm.startAdPreparation() // 重复准备不能创建第二次广告或提前结束当前请求。
            assertNull(vm.beginAd())
            assertFalse(vm.state.value.ready)
            vm.adFinished(request)
            advanceTimeBy(2_999)
            runCurrent()
            assertNull(vm.consume())
            advanceTimeBy(1)
            runCurrent()
            assertEquals(NotificationDestination.LARGE_FILES, vm.consume()?.destination)
            assertNull(vm.consume())

            // 同一个保留的 ViewModel 接收下一次入口时保留已结束的调用，不再次阻塞广告。
            vm.accept(StartupEntry(NotificationDestination.CLEAN))
            assertTrue(vm.state.value.adPreparationCompleted)
            assertNotNull(vm.beginAd())
        } finally {
            store.clear()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun freshProcessRestoreKeepsPendingRouteAndPreparesAdsAgain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val saved = SavedStateHandle()
            val original = StartupViewModel(saved, clock = { testScheduler.currentTime }) {}
            store.put("original", original)
            original.accept(StartupEntry(NotificationDestination.SCREENSHOTS))
            original.permissionFinished()
            original.startAdPreparation()
            runCurrent()
            assertNotNull(original.beginAd())

            val copy = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
            val restored = StartupViewModel(copy, clock = { testScheduler.currentTime }) {}
            store.put("restored", restored)
            restored.permissionFinished()
            runCurrent()
            assertEquals(NotificationDestination.SCREENSHOTS, restored.entry().destination)
            assertFalse(restored.state.value.adPreparationCompleted)
            assertNull(restored.beginAd())
            restored.startAdPreparation()
            assertNotNull(restored.beginAd())
        } finally {
            store.clear()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun notificationSnapshotSurvivesRecreationAndIsReplacedByNextEntry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val saved = SavedStateHandle()
            val first = com.example.aicleanphonestorage.feature.push.NotificationClickContext.create(
                "local", "First", "First body", true, triggerSource = "alarmmanager",
            )
            val vm = StartupViewModel(saved, clock = { testScheduler.currentTime }) {}
            vm.accept(StartupEntry(NotificationDestination.HOME, notification = first))
            val restoredSaved = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
            val restored = StartupViewModel(restoredSaved, clock = { testScheduler.currentTime }) {}
            assertEquals(first, restored.entry().notification)
            val second = com.example.aicleanphonestorage.feature.push.NotificationClickContext.create("resident", "Second", "Second body", false)
            restored.accept(StartupEntry(NotificationDestination.HOME, notification = second))
            assertEquals(second, restored.entry().notification)
            assertEquals("resident", restoredSaved.get<String>("startup.notification.trigger_source"))
            restored.accept(StartupEntry(NotificationDestination.HOME))
            assertNull(restored.entry().notification)
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun allNotificationTriggerSourcesSurviveProcessStateRestore() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for (source in NotificationTriggerSource.entries) {
                val origin = when (source) {
                    NotificationTriggerSource.RESIDENT -> "resident"
                    NotificationTriggerSource.FCM -> "remote"
                    else -> "local"
                }
                val saved = SavedStateHandle()
                val snapshot = requireNotNull(NotificationClickContext.create(origin, "Title", "Body", true, source.value))
                val original = StartupViewModel(saved, clock = { testScheduler.currentTime }) {}
                original.accept(StartupEntry(NotificationDestination.HOME, notification = snapshot))
                val restored = StartupViewModel(
                    SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }),
                    clock = { testScheduler.currentTime },
                ) {}
                assertEquals(snapshot, restored.entry().notification)
                assertEquals(source.value, restored.entry().notification?.properties()?.get("trigger_source"))
                assertEquals(snapshot.properties()["Notific_Type"], restored.entry().notification?.properties()?.get("Notific_Type"))
            }
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun hotEntrySurvivesSavedStateRestoreAndNotificationReplacesReturnMode() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val saved = SavedStateHandle()
            val vm = StartupViewModel(saved, clock = { testScheduler.currentTime }) {}
            vm.accept(StartupEntry(NotificationDestination.HOME, hotStart = true))
            val restored = StartupViewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }), clock = { testScheduler.currentTime }) {}
            assertTrue(restored.entry().hotStart)
            restored.permissionFinished()
            restored.startAdPreparation()
            runCurrent()
            val request = requireNotNull(restored.beginAd())
            restored.adFinished(request)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(requireNotNull(restored.consume()).hotStart)
            assertNull(restored.consume())
            restored.accept(StartupEntry(NotificationDestination.PHOTOS))
            assertFalse(restored.entry().hotStart)
            assertEquals(NotificationDestination.PHOTOS, restored.entry().destination)
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun elapsedTimeCannotReplaceAdCallbackAndDestinationIsConsumedOnce() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            vm.accept(StartupEntry(NotificationDestination.NETWORK))
            runCurrent()
            val request = requireNotNull(vm.beginAd())
            assertNull(vm.beginAd())
            advanceTimeBy(60_000)
            runCurrent()
            assertFalse(vm.state.value.ready)
            assertNull(vm.consume())
            vm.adFinished(request)
            assertTrue(vm.state.value.ready)
            assertEquals(NotificationDestination.NETWORK, vm.consume()?.destination)
            vm.adFinished(request)
            assertNull(vm.consume())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun earlyCallbackWaitsUntilThirdSecondFromAdRequest() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            vm.accept(StartupEntry(NotificationDestination.HOME))
            runCurrent()
            val request = requireNotNull(vm.beginAd())
            advanceTimeBy(2_000)
            runCurrent()
            vm.adFinished(request)
            runCurrent()
            assertTrue(vm.state.value.adCompleted)
            assertFalse(vm.state.value.ready)
            assertNull(vm.consume())
            advanceTimeBy(999)
            runCurrent()
            assertFalse(vm.state.value.ready)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(NotificationDestination.HOME, vm.consume()?.destination)
            assertNull(vm.consume())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun instantCallbackAndNewNotificationDoNotRestartMinimumStay() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            vm.accept(StartupEntry(NotificationDestination.CLEAN))
            runCurrent()
            val request = requireNotNull(vm.beginAd())
            vm.adFinished(request)
            runCurrent()
            advanceTimeBy(2_500)
            runCurrent()
            vm.accept(StartupEntry(NotificationDestination.NETWORK))
            vm.adFinished(request)
            advanceTimeBy(500)
            runCurrent()
            assertEquals(NotificationDestination.NETWORK, vm.consume()?.destination)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun closingPageCancelsPendingMinimumStay() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            val store = ViewModelStore().apply { put("startup", vm) }
            runCurrent()
            vm.adFinished(requireNotNull(vm.beginAd()))
            runCurrent()
            store.clear()
            advanceTimeBy(10_000)
            runCurrent()
            assertFalse(vm.state.value.ready)
            assertNull(vm.consume())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun languagePreparationCompletesBeforeRequestingAd() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val preparation = CompletableDeferred<Unit>()
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {
                        preparation.await()
                    }
                    .also { it.permissionFinished(); it.startAdPreparation() }
            store.put("startup", vm)
            runCurrent()
            assertNull(vm.beginAd())
            preparation.complete(Unit)
            runCurrent()
            assertNotNull(vm.beginAd())
            assertFalse(vm.state.value.ready)
        } finally {
            store.clear()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun failedPreparationStillRequiresAdCallback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {
                        throw java.io.IOException()
                    }
                    .also { it.permissionFinished(); it.startAdPreparation() }
            runCurrent()
            assertFalse(vm.state.value.ready)
            vm.adFinished(requireNotNull(vm.beginAd()))
            assertFalse(vm.state.value.ready)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(vm.state.value.ready)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun incomingNotificationKeepsRequestAndUsesLatestTarget() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            vm.accept(StartupEntry(NotificationDestination.PHOTOS))
            runCurrent()
            val request = requireNotNull(vm.beginAd())
            vm.accept(StartupEntry(NotificationDestination.SCREENSHOTS))
            assertNull(vm.beginAd())
            vm.adFinished(request)
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(NotificationDestination.SCREENSHOTS, vm.consume()?.destination)
            vm.accept(StartupEntry(NotificationDestination.CLEAN))
            val next = requireNotNull(vm.beginAd())
            vm.adFinished(request)
            assertFalse(vm.state.value.ready)
            vm.adFinished(next)
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(NotificationDestination.CLEAN, vm.consume()?.destination)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun processRestoreKeepsRouteButDoesNotPretendOldAdIsStillRunning() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val saved = SavedStateHandle()
            val first =
                StartupViewModel(saved, clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            store.put("original", first)
            first.accept(StartupEntry(NotificationDestination.UNUSED_FILES))
            runCurrent()
            first.beginAd()
            val copy = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
            val restored =
                StartupViewModel(copy, clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            store.put("restored", restored)
            runCurrent()
            assertEquals(NotificationDestination.UNUSED_FILES, restored.entry().destination)
            assertFalse(restored.state.value.ready)
            assertNotNull(restored.beginAd())
        } finally {
            store.clear()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun destroyedPageIgnoresLateCallback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm =
                StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
                    .also { it.permissionFinished(); it.startAdPreparation() }
            val store = ViewModelStore().apply { put("startup", vm) }
            runCurrent()
            val request = requireNotNull(vm.beginAd())
            store.clear()
            vm.adFinished(request)
            assertNull(vm.consume())
            assertNull(vm.beginAd())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun permissionFlowMustFinishBeforeAnyAdRequestEvenAfterMinimumStay() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
            vm.startAdPreparation()
            vm.accept(StartupEntry(NotificationDestination.NETWORK))
            runCurrent()
            advanceTimeBy(10_000)
            runCurrent()
            assertNull(vm.beginAd())
            assertNull(vm.consume())
            vm.accept(StartupEntry(NotificationDestination.LARGE_FILES))
            assertNull(vm.beginAd())
            vm.permissionFinished()
            val id = requireNotNull(vm.beginAd())
            assertNull(vm.beginAd())
            vm.adFinished(id)
            assertNull(vm.consume())
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(NotificationDestination.LARGE_FILES, vm.consume()?.destination)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun longPermissionSettingsVisitCannotConsumeMinimumVisibleStartupStay() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = StartupViewModel(SavedStateHandle(), clock = { testScheduler.currentTime }) {}
            vm.startAdPreparation()
            vm.accept(StartupEntry(NotificationDestination.NETWORK))
            runCurrent()
            // 模拟多次拒绝和系统设置页内停留；此时广告尚未请求。
            advanceTimeBy(45_000)
            runCurrent()
            vm.permissionFinished()
            // 授权结果先到达，窗口晚一点恢复焦点；计时必须等可见页面真正开始广告请求。
            advanceTimeBy(7_000)
            runCurrent()
            val request = requireNotNull(vm.beginAd())
            vm.adFinished(request)
            runCurrent()
            assertTrue(vm.state.value.adCompleted)
            assertFalse(vm.state.value.ready)
            assertNull(vm.consume())
            advanceTimeBy(2_999)
            runCurrent()
            vm.permissionFinished()
            vm.accept(StartupEntry(NotificationDestination.LARGE_FILES))
            assertNull(vm.beginAd())
            assertNull(vm.consume())
            advanceTimeBy(1)
            runCurrent()
            assertEquals(NotificationDestination.LARGE_FILES, vm.consume()?.destination)
            assertNull(vm.consume())
        } finally {
            Dispatchers.resetMain()
        }
    }
}
