package com.example.aicleanphonestorage.feature.settings.logcapture

import android.app.ActivityManager
import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.Process as AndroidProcess
import androidx.annotation.MainThread
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal enum class LogCaptureStatus { INITIALIZING, OFF, STARTING, RECORDING, FAILED }
internal enum class LogExportStatus { IDLE, EXPORTING, COMPLETE, EMPTY, FAILED }

internal data class DebugLogState(
    val enabled: Boolean = false,
    val capture: LogCaptureStatus = LogCaptureStatus.INITIALIZING,
    val hasLogs: Boolean = false,
    val export: LogExportStatus = LogExportStatus.IDLE,
)

/** One log reader for the main app process, independent of the settings screen. */
internal class DebugLogCapture private constructor(private val application: Application) {
    private class Request(val sinceMillis: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val processStartMillis = System.currentTimeMillis()
    private val directory by lazy { File(application.noBackupFilesDir, "debug-logcat") }
    // The old default-on setting did not record affirmative choices. Only a new opt-in resumes capture.
    private val enabledMarker by lazy { File(directory, ".enabled") }
    private val files by lazy { DebugLogFiles(directory) }
    private val requested = MutableStateFlow<Request?>(null)
    private val current = MutableStateFlow(DebugLogState())
    val state = current.asStateFlow()

    init {
        scope.launch {
            val initial = try {
                withContext(Dispatchers.IO) {
                    if (!isMainProcess()) return@withContext null
                    val resume = enabledMarker.isFile
                    DebugLogState(
                        enabled = resume,
                        capture = if (resume) LogCaptureStatus.STARTING else LogCaptureStatus.OFF,
                        hasLogs = runCatching { files.hasLogs() }.getOrDefault(false),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DebugLogState(capture = LogCaptureStatus.FAILED)
            } ?: return@launch
            if (initial.enabled) requested.value = Request(processStartMillis)
            current.value = initial
            // Cancel and join the old reader before starting another one or closing its writer.
            requested.collectLatest { request ->
                try {
                    withContext(Dispatchers.IO) { persistEnabled(request != null) }
                    if (request == null) {
                        setCaptureStatus(null, LogCaptureStatus.OFF)
                    } else {
                        record(request)
                        setCaptureStatus(request, LogCaptureStatus.FAILED)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    setCaptureStatus(request, LogCaptureStatus.FAILED)
                }
            }
        }
    }

    @MainThread
    fun setEnabled(enabled: Boolean) {
        val state = current.value
        if (state.capture == LogCaptureStatus.INITIALIZING || state.enabled == enabled) return
        current.update {
            it.copy(
                enabled = enabled,
                capture = if (enabled) LogCaptureStatus.STARTING else LogCaptureStatus.OFF,
            )
        }
        requested.value = if (enabled) Request(System.currentTimeMillis()) else null
    }

    @MainThread
    fun exportTo(destination: Uri) {
        if (current.value.export == LogExportStatus.EXPORTING) return
        current.update { it.copy(export = LogExportStatus.EXPORTING) }
        // User-selected exports finish even if the debug page is dismissed or recreated.
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val output = application.contentResolver.openOutputStream(destination)
                        ?: throw IOException("Could not open log destination")
                    output.use {
                        if (files.exportTo(it)) LogExportStatus.COMPLETE else LogExportStatus.EMPTY
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LogExportStatus.FAILED
            }
            current.update { it.copy(export = result) }
        }
    }

    private suspend fun record(request: Request) = withContext(Dispatchers.IO) {
        val since = logcatTime.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(request.sinceMillis))
        // Android 12 added UID filtering. On earlier versions restrict output to the current app PID.
        val filter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "--uid=" + AndroidProcess.myUid()
        } else {
            "--pid=" + AndroidProcess.myPid()
        }
        val process = ProcessBuilder("/system/bin/logcat", "-b", "all", "-v", "threadtime", filter, "-T", since, "*:V")
            .redirectErrorStream(true)
            .start()
        try {
            setCaptureStatus(request, LogCaptureStatus.RECORDING)
            coroutineScope {
                suspendCancellableCoroutine<Unit> { finished ->
                    // A blocked read cannot observe coroutine cancellation. Terminate logcat off
                    // main, so turning the switch off or rapidly re-enabling it cannot block UI.
                    finished.invokeOnCancellation { scope.launch(Dispatchers.IO) { process.destroy() } }
                    launch {
                        try {
                            process.inputStream.use { input ->
                                val bytes = ByteArray(8 * 1024)
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val count = input.read(bytes)
                                    if (count < 0) break
                                    if (count == 0) continue
                                    coroutineContext.ensureActive()
                                    files.append(bytes, count)
                                    if (!current.value.hasLogs) current.update { it.copy(hasLogs = true) }
                                }
                            }
                            finished.resume(Unit)
                        } catch (error: Exception) {
                            finished.resumeWithException(error)
                        }
                    }
                }
            }
        } finally {
            process.destroy()
            files.closeWriter()
        }
    }

    private fun persistEnabled(enabled: Boolean) {
        // Keeping opt-in beside the logs excludes it from Android's backup and restore.
        if (enabled) {
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the debug log directory")
            if (!enabledMarker.isFile && !enabledMarker.createNewFile()) throw IOException("Could not enable recording")
        } else if (enabledMarker.exists() && !enabledMarker.delete()) {
            throw IOException("Could not disable recording")
        }
    }

    private fun setCaptureStatus(request: Request?, status: LogCaptureStatus) {
        current.update { state ->
            if (requested.value === request && state.enabled == (request != null)) state.copy(capture = status)
            else state
        }
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            application.getSystemService(ActivityManager::class.java)?.runningAppProcesses
                ?.firstOrNull { it.pid == AndroidProcess.myPid() }?.processName
        }
        return name == application.packageName
    }

    companion object {
        private val logcatTime = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.US)
        private var instance: DebugLogCapture? = null

        @Synchronized
        fun get(application: Application): DebugLogCapture =
            instance ?: DebugLogCapture(application).also { instance = it }
    }
}
