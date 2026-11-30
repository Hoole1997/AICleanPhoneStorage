package com.example.aicleanphonestorage

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aicleanphonestorage.feature.settings.AdDebugActivity
import com.example.aicleanphonestorage.feature.settings.logcapture.DebugLogCapture
import com.example.aicleanphonestorage.feature.settings.logcapture.LogCaptureStatus
import com.example.aicleanphonestorage.feature.settings.logcapture.LogExportStatus
import com.example.aicleanphonestorage.testing.NoHotStartAdsRule
import com.google.android.material.switchmaterial.SwitchMaterial
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real logcat pipe and export regression. Probe messages contain no device or user data. */
@RunWith(AndroidJUnit4::class)
class DebugLogCaptureDeviceTest {
    @get:Rule val noHotStartAds = NoHotStartAdsRule()

    @Test
    fun debugSwitchRecordsAppLogsAcrossPagesAndCanExportAfterStopping() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val application = context.applicationContext as android.app.Application
        val capture = DebugLogCapture.get(application)
        val directory = File(context.noBackupFilesDir, "debug-logcat")
        val optInMarker = File(directory, ".enabled")
        val id = System.nanoTime().toString()
        val enabledMarker = "enabled-$id"
        val otherUidMarker = "other-uid-$id"
        val afterExitMarker = "after-exit-$id"
        val stoppedMarker = "stopped-$id"
        val output = File(context.cacheDir, "logcat-probe-$id.txt")
        waitUntil { capture.state.value.capture != LogCaptureStatus.INITIALIZING }
        val original = capture.state.value.enabled
        assertEquals("Capture starts only after a stored opt-in", optInMarker.isFile, original)

        try {
            instrumentation.runOnMainSync { capture.setEnabled(false) }
            waitUntil { !optInMarker.exists() }
            ActivityScenario.launch(AdDebugActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val control = activity.findViewById<SwitchMaterial>(R.id.debug_log_enabled)
                    assertFalse(control.isChecked)
                    control.performClick()
                    assertTrue(control.isChecked)
                }
                waitUntil { capture.state.value.capture == LogCaptureStatus.RECORDING && optInMarker.isFile }
                Log.i("DebugLogProbe", enabledMarker)
                val shell = instrumentation.uiAutomation.executeShellCommand("log -p i -t DebugLogProbe $otherUidMarker")
                ParcelFileDescriptor.AutoCloseInputStream(shell).use { it.readBytes() }
                waitUntil { capture.state.value.hasLogs && directory.containsLine(enabledMarker) }
                scenario.onActivity { activity ->
                    assertTrue(activity.findViewById<View>(R.id.debug_log_export).isEnabled)
                }
            }

            Log.i("DebugLogProbe", afterExitMarker)
            waitUntil { directory.containsLine(afterExitMarker) }
            instrumentation.runOnMainSync { capture.setEnabled(false) }
            // The opt-in is removed after the previous reader has released its writer.
            waitUntil { !optInMarker.exists() }
            Log.i("DebugLogProbe", stoppedMarker)
            instrumentation.runOnMainSync { capture.exportTo(Uri.fromFile(output)) }
            waitUntil { capture.state.value.export == LogExportStatus.COMPLETE }

            output.useLines { lines ->
                val probes = lines.filter { "DebugLogProbe" in it }.toList()
                assertTrue(probes.any { " I DebugLogProbe" in it && enabledMarker in it })
                assertTrue(probes.any { afterExitMarker in it })
                assertFalse(probes.any { otherUidMarker in it || stoppedMarker in it })
            }
        } finally {
            instrumentation.runOnMainSync { capture.setEnabled(original) }
            output.delete()
        }
    }

    private fun File.containsLine(marker: String): Boolean = listFiles().orEmpty().any { file ->
        runCatching { file.useLines { lines -> lines.any { marker in it } } }.getOrDefault(false)
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(30)
        assertTrue("Log capture state or output did not arrive", condition())
    }
}
