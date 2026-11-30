package com.example.aicleanphonestorage.feature.settings.logcapture

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.aicleanphonestorage.R
import com.example.aicleanphonestorage.databinding.ViewDebugLogCaptureBinding
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/** Settings UI observes capture and opens the system document picker for exports. */
internal class DebugLogControls(
    private val activity: AppCompatActivity,
    private val binding: ViewDebugLogCaptureBinding,
) {
    private val capture = DebugLogCapture.get(activity.application)
    private var pickingDestination = false
    private val exportPicker = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        pickingDestination = false
        uri?.let(capture::exportTo)
        render(capture.state.value)
    }

    init {
        ViewCompat.setAccessibilityHeading(binding.debugLogTitle, true)
        binding.debugLogEnabled.setOnCheckedChangeListener { _, checked ->
            if (checked != capture.state.value.enabled) capture.setEnabled(checked)
        }
        binding.debugLogExport.setOnClickListener {
            if (!pickingDestination) {
                pickingDestination = true
                render(capture.state.value)
                try {
                    exportPicker.launch("aiclean-logcat-" + LocalDateTime.now().format(filenameTime) + ".txt")
                } catch (_: ActivityNotFoundException) {
                    pickingDestination = false
                    render(capture.state.value)
                    Toast.makeText(activity, R.string.debug_log_export_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) { capture.state.collect(::render) }
        }
    }

    private fun render(state: DebugLogState) {
        binding.debugLogEnabled.isEnabled = state.capture != LogCaptureStatus.INITIALIZING
        binding.debugLogEnabled.isChecked = state.enabled
        binding.debugLogStatus.setText(when (state.capture) {
            LogCaptureStatus.INITIALIZING, LogCaptureStatus.STARTING -> R.string.debug_log_capture_starting
            LogCaptureStatus.OFF -> R.string.debug_log_capture_off
            LogCaptureStatus.RECORDING -> R.string.debug_log_capture_recording
            LogCaptureStatus.FAILED -> R.string.debug_log_capture_failed
        })
        binding.debugLogExport.isEnabled =
            state.hasLogs && state.export != LogExportStatus.EXPORTING && !pickingDestination
        val message = when (state.export) {
            LogExportStatus.IDLE -> null
            LogExportStatus.EXPORTING -> R.string.debug_log_export_running
            LogExportStatus.COMPLETE -> R.string.debug_log_export_done
            LogExportStatus.EMPTY -> R.string.debug_log_export_empty
            LogExportStatus.FAILED -> R.string.debug_log_export_failed
        }
        binding.debugLogExportStatus.isVisible = message != null
        message?.let(binding.debugLogExportStatus::setText)
    }

    private companion object {
        val filenameTime: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)
    }
}
