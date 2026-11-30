package com.example.aicleanphonestorage.feature.settings.logcapture

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DebugLogFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun retainedBytesStayInOrderAcrossRotationAndReopen() = runBlocking {
        val directory = temporary.newFolder()
        val first = DebugLogFiles(directory, segmentBytes = 4, segmentCount = 3)
        assertFalse(first.hasLogs())
        assertFalse(first.exportTo(ByteArrayOutputStream()))
        val payload = ByteArray(14) { it.toByte() }
        try {
            first.append(payload, payload.size)
        } finally {
            first.closeWriter()
        }

        val reopened = DebugLogFiles(directory, segmentBytes = 4, segmentCount = 3)
        try {
            reopened.append(byteArrayOf(14, 15, 16, 17, 99), length = 4)
            val output = ByteArrayOutputStream()
            assertTrue(reopened.hasLogs())
            assertTrue(reopened.exportTo(output))
            assertArrayEquals(ByteArray(10) { (it + 8).toByte() }, output.toByteArray())
            assertEquals(3, directory.listFiles()?.size)
            assertTrue(directory.listFiles().orEmpty().all { it.length() <= 4L })
        } finally {
            reopened.closeWriter()
        }
    }

    @Test
    fun slowExportKeepsItsSnapshotWhileWriterRotates() = runBlocking {
        val directory = temporary.newFolder()
        val files = DebugLogFiles(directory, segmentBytes = 4, segmentCount = 2)
        val worker = Executors.newSingleThreadExecutor()
        val before = byteArrayOf(0, 1, 2, 3, 4, 5)
        val during = byteArrayOf(6, 7, 8, 9, 10, 11)
        val result = ByteArrayOutputStream()
        var rotated = false
        var outputClosed = false
        val output = object : OutputStream() {
            override fun write(value: Int) = result.write(value)

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (!rotated) {
                    // The first write to the document overlaps an append on a different thread.
                    worker.submit { files.append(during, during.size) }.get(5, TimeUnit.SECONDS)
                    rotated = true
                }
                result.write(bytes, offset, length)
            }

            override fun close() {
                outputClosed = true
            }
        }

        try {
            files.append(before, before.size)
            assertTrue(files.exportTo(output))
            assertTrue(rotated)
            assertArrayEquals(before, result.toByteArray())
            assertFalse(outputClosed)

            val after = ByteArrayOutputStream()
            assertTrue(files.exportTo(after))
            assertArrayEquals(byteArrayOf(4, 5, 6, 7, 8, 9, 10, 11), after.toByteArray())
        } finally {
            worker.shutdownNow()
            files.closeWriter()
        }
    }
}
