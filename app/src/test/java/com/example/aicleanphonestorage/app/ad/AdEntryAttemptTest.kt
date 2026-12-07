package com.example.aicleanphonestorage.app.ad

import com.remax.ads.AdFailure
import com.remax.ads.AdFormat
import com.remax.ads.ShowResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AdEntryAttemptTest {
    @Test
    fun firstSkipWinsOverLifecycleCleanupAndLateSubmission() {
        val fixture = Fixture(AdFormat.INTERSTITIAL)
        fixture.attempt.loadingShown = true
        fixture.now = 1_200L

        fixture.attempt.skip(AdEntrySkip.LOADING_DISMISSED)
        fixture.attempt.skip(AdEntrySkip.HOST_DESTROYED)
        fixture.attempt.handOff(ShowResult.Submitted("late"), awaitRelease = true)
        fixture.attempt.releaseHostWait(AdHostRelease.LISTENER)

        val (name, fields) = fixture.events.single()
        assertEquals("ad_entry_result", name)
        assertEquals("skipped", fields["result"])
        assertEquals("loading_dismissed", fields["reason"])
        assertEquals(true, fields["loading_shown"])
        assertEquals(true, fields["risk_blocked"])
        assertEquals(200L, fields["wait_ms"])
        assertFalse(fields.containsKey("session_id"))
    }

    @Test
    fun submittedFullscreenIsRecordedBeforeWaitAndUsesFirstRelease() {
        val fixture = Fixture(AdFormat.OPEN, "cold")
        fixture.now = 1_500L
        fixture.attempt.handOff(ShowResult.Submitted("sdk-session"), awaitRelease = true)
        assertEquals("ad_entry_result", fixture.events.single().first)

        fixture.now = 3_000L
        fixture.attempt.releaseHostWait(AdHostRelease.SDK_CLOSE_EVENT)
        fixture.attempt.releaseHostWait(AdHostRelease.LISTENER)
        fixture.attempt.releaseHostWait(AdHostRelease.HOST_CANCELLED)

        val (_, entry) = fixture.events.first()
        val (releaseName, release) = fixture.events.last()
        assertEquals(2, fixture.events.size)
        assertEquals("sdk_called", entry["result"])
        assertEquals("cold", entry["launch_type"])
        assertEquals("ad_host_wait_end", releaseName)
        assertEquals(entry["entry_id"], release["entry_id"])
        assertEquals("sdk-session", entry["session_id"])
        assertEquals(entry["session_id"], release["session_id"])
        assertEquals("sdk_close_event", release["release_path"])
        assertEquals(1_500L, release["held_ms"])
    }

    @Test
    fun sdkRejectionAndNoInventoryDoNotProduceAnAppFailureOrWait() {
        listOf(ShowResult.NoInventory, ShowResult.Rejected(AdFailure.from("frequency_capped"))).forEach { result ->
            val fixture = Fixture(AdFormat.INTERSTITIAL)
            fixture.attempt.handOff(result, awaitRelease = true)
            fixture.attempt.releaseHostWait(AdHostRelease.HOST_CANCELLED)

            val (_, fields) = fixture.events.single()
            assertEquals("sdk_called", fields["result"])
            assertFalse(fields.containsKey("reason"))
            assertFalse(fields.containsKey("session_id"))
        }
    }

    @Test
    fun nativeSubmissionDoesNotTrackFullscreenWait() {
        val fixture = Fixture(AdFormat.NATIVE)
        fixture.attempt.handOff(ShowResult.Submitted("native-session"))
        fixture.attempt.releaseHostWait(AdHostRelease.HOST_CANCELLED)

        val (_, fields) = fixture.events.single()
        assertEquals("native-session", fields["session_id"])
        assertFalse(fields.containsKey("loading_shown"))
    }

    private class Fixture(format: AdFormat, launchType: String? = null) {
        var now = 1_000L
        val events = mutableListOf<Pair<String, Map<String, Any>>>()
        val attempt = AdEntryAttempt(
            "fixture", format, launchType,
            clock = { now },
            riskBlocked = { true },
            emit = { name, fields -> events += name to fields },
        )
    }
}
