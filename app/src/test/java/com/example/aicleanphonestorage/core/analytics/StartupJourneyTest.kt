package com.example.aicleanphonestorage.core.analytics

import androidx.lifecycle.SavedStateHandle
import io.docview.push.NotificationDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupJourneyTest {
    @Test
    fun backgroundDuringAdCanRecoverAndLandWithSameId() {
        val fixture = Fixture()
        val saved = SavedStateHandle()
        val splash = fixture.journey(saved)
        splash.begin(StartupSource.LAUNCHER, NotificationDestination.HOME)
        splash.step("splash_ad_submitted")
        fixture.now += 250
        splash.exit("fullscreen_ad_background", adSubmitted = true)

        // 复用小状态模拟重建，同一阶段的退后台只记录一次，恢复后可以继续路由。
        val recreated = fixture.journey(saved)
        recreated.exit("fullscreen_ad_background", adSubmitted = true)
        recreated.step("splash_ad_submitted")
        fixture.now += 150
        val home = fixture.journey()
        home.adopt(recreated.route("home"))
        home.land("home", terminal = true)
        home.land("home", terminal = true)
        home.exit("closed", terminal = true)

        val events = fixture.events
        assertEquals(listOf(MetricEvent.STARTUP_STEP, MetricEvent.STARTUP_STEP, MetricEvent.STARTUP_EXIT,
            MetricEvent.STARTUP_ROUTE, MetricEvent.STARTUP_LANDING), events.map { it.first })
        assertEquals(1, events.map { it.second["startup_id"] }.distinct().size)
        assertEquals("splash_ad_submitted", events[2].second["last_stage"])
        assertEquals(true, events[2].second["ad_submitted"])
        assertEquals(400L, events.last().second["elapsed_ms"])
    }

    @Test
    fun homeIntermediateLandingPreservesFeaturePermissionAsLastStage() {
        val fixture = Fixture()
        val splash = fixture.journey()
        splash.begin(StartupSource.NOTIFICATION, NotificationDestination.NETWORK)
        val home = fixture.journey()
        home.adopt(splash.route("home"))
        home.step("feature_permission")
        home.land("home", preserveStage = true)
        home.exit("background")
        assertEquals("feature_permission", fixture.events.last().second["last_stage"])

        val feature = fixture.journey()
        feature.adopt(home.route("feature"))
        feature.land("feature", terminal = true)
        assertEquals("network", fixture.events.last().second["destination"])
        assertEquals("feature", fixture.events.last().second["page"])
    }

    @Test
    fun retargetKeepsInitialSourceAndConsumedLaunchGetsANewId() {
        val fixture = Fixture()
        val splash = fixture.journey()
        splash.begin(StartupSource.LAUNCHER, NotificationDestination.HOME)
        val first = splash.trace!!.id
        splash.retarget(NotificationDestination.BATTERY, StartupSource.RESIDENT)
        val route = splash.route("home")
        assertEquals(first, route?.id)
        assertEquals(StartupSource.LAUNCHER, route?.source)
        assertEquals(NotificationDestination.BATTERY, route?.destination)
        assertNull(splash.route("home"))

        splash.begin(StartupSource.RESIDENT, NotificationDestination.HOME)
        assertNotEquals(first, splash.trace!!.id)
        assertTrue(fixture.events.none { it.first == MetricEvent.STARTUP_EXIT })
    }

    private class Fixture {
        var now = 1_000L
        val events = mutableListOf<Pair<MetricEvent, Map<String, Any>>>()
        fun journey(saved: SavedStateHandle = SavedStateHandle()) =
            StartupJourney(saved, clock = { now }, sink = EventSink { event, attributes ->
                events += event to attributes
            })
    }
}
