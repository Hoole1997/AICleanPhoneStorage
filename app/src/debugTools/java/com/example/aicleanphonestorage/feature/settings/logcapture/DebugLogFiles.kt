package com.example.aicleanphonestorage.feature.settings.logcapture

import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Single-process rolling storage. Call all file operations from an IO dispatcher. */
internal class DebugLogFiles(
    private val directory: File,
    private val segmentBytes: Int = 25 * 1024 * 1024,
    private val segmentCount: Int = 4,
) {
    init {
        require(segmentBytes > 0)
        require(segmentCount > 0)
    }

    private var writer: FileOutputStream? = null
    private var activeSize = 0L

    @Synchronized
    fun append(bytes: ByteArray, length: Int) {
        require(length in 0..bytes.size)
        var offset = 0
        while (offset < length) {
            val output = writerForAppend()
            val count = minOf(segmentBytes - activeSize, (length - offset).toLong()).toInt()
            try {
                output.write(bytes, offset, count)
                activeSize += count
            } catch (error: IOException) {
                // A failed write can still have persisted part of the chunk.
                activeSize = segment(0).length()
                throw error
            }
            offset += count
        }
    }

    @Synchronized
    fun hasLogs(): Boolean = (0 until segmentCount).any { segment(it).length() > 0L }

    @Synchronized
    fun closeWriter() {
        val current = writer
        writer = null
        current?.close()
    }

    suspend fun exportTo(output: OutputStream): Boolean {
        val context = currentCoroutineContext()
        context.ensureActive()
        val snapshot = openSnapshot()
        try {
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            for ((input, length) in snapshot) {
                var remaining = length
                while (remaining > 0) {
                    context.ensureActive()
                    val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    if (count < 0) throw EOFException("Debug log segment ended during export")
                    output.write(buffer, 0, count)
                    remaining -= count
                }
            }
            return snapshot.isNotEmpty()
        } finally {
            closeSnapshot(snapshot)
        }
    }

    private fun writerForAppend(): FileOutputStream {
        val active = segment(0)
        if (writer == null) {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                throw IOException("Could not create the debug log directory")
            }
            activeSize = active.length()
        }
        if (activeSize >= segmentBytes) rotate()
        return writer ?: FileOutputStream(active, true).also { writer = it }
    }

    private fun rotate() {
        closeWriter()
        val oldest = segment(segmentCount - 1)
        if (oldest.exists() && !oldest.delete()) throw IOException("Could not remove the oldest debug log segment")
        for (index in segmentCount - 2 downTo 0) {
            val source = segment(index)
            if (source.exists() && !source.renameTo(segment(index + 1))) {
                throw IOException("Could not rotate a debug log segment")
            }
        }
        activeSize = 0L
    }

    private fun segment(index: Int) =
        File(directory, if (index == 0) "logcat.log" else "logcat.$index.log")

    @Synchronized
    private fun openSnapshot(): List<SnapshotSegment> {
        val snapshot = mutableListOf<SnapshotSegment>()
        try {
            for (index in segmentCount - 1 downTo 0) {
                val file = segment(index)
                val length = file.length()
                if (length > 0) snapshot += SnapshotSegment(FileInputStream(file), length)
            }
            // Open handles survive rotation. Fixed lengths exclude bytes appended after this snapshot,
            // so writes to a slow external document never hold the capture lock.
            return snapshot
        } catch (error: Exception) {
            closeSnapshot(snapshot)
            throw error
        }
    }

    private fun closeSnapshot(snapshot: List<SnapshotSegment>) {
        snapshot.forEach { runCatching { it.input.close() } }
    }

    private data class SnapshotSegment(val input: FileInputStream, val length: Long)
}
