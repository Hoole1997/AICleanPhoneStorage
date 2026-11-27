package com.example.aicleanphonestorage.app.ad

import com.example.aicleanphonestorage.core.lifecycle.ForegroundTransitionGuard
import org.junit.Assert.*
import org.junit.Test

class HotStartStateTest {
    @Test fun coldLaunchAndActivitySwitchDoNotCountAsHotStart() {
        val state = HotStartState()
        state.foreground()
        assertFalse(state.take())
        assertFalse(state.take())
        state.background(true)
        state.foreground()
        assertTrue(state.take())
        assertFalse(state.take())
    }

    @Test fun permissionAndAdReturnAreSkippedButNextNormalReturnIsEligible() {
        val state = HotStartState()
        state.foreground()
        state.background(false)
        state.foreground()
        assertFalse(state.take())
        state.background(true)
        state.foreground()
        assertTrue(state.take())
    }

    @Test fun rejectedSubmissionNeverMarksRequestSubmitted() {
        var callbacks = 0
        val request = FullscreenAdRequest(canPresent = { true }, submitted = { callbacks++ })
        assertTrue(request.beginSubmission())
        assertFalse(request.cancelBeforeShow())
        request.finishSubmission(accepted = false)
        assertFalse(request.isSubmitted)
        assertFalse(request.beginSubmission())
        assertEquals(0, callbacks)
    }

    @Test fun submissionRequiresEligibleWindowAndCommitsOnce() {
        var focused = false
        var callbacks = 0
        val request = FullscreenAdRequest(canPresent = { focused }, submitted = { callbacks++ })
        assertFalse(request.beginSubmission())
        focused = true
        assertTrue(request.beginSubmission())
        request.finishSubmission(accepted = true)
        assertTrue(request.isSubmitted)
        assertFalse(request.beginSubmission())
        assertEquals(1, callbacks)
    }

    @Test fun nestedExternalTransitionsReleaseIndependentlyAndOnlyOnce() {
        val first = ForegroundTransitionGuard.hold()
        val second = ForegroundTransitionGuard.hold()
        assertTrue(ForegroundTransitionGuard.blocked)
        first.close()
        first.close()
        assertTrue(ForegroundTransitionGuard.blocked)
        second.close()
        assertFalse(ForegroundTransitionGuard.blocked)
    }
}
