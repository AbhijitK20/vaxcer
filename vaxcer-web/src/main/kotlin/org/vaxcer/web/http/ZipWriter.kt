package org.vaxcer.web.http

import org.vaxcer.runtime.BlockingDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Adds entries to the archive that [ResponseEntity.zip] streams. Entries are compressed and sent in the order of the calls.
 *
 * Names use `/` as the separator. Absolute names and names with `.` or `..` segments are rejected,
 * so that extracting the archive cannot write outside the target directory.
 */
public class ZipWriter internal constructor(private val zip: ZipOutputStream, private val drain: suspend () -> Unit) {
    public suspend fun entry(name: String, text: String): Unit = entry(name, text.toByteArray(Charsets.UTF_8))

    public suspend fun entry(name: String, bytes: ByteArray): Unit = write(name) {
        writeBytes(bytes)
    }

    public suspend fun entry(name: String, chunks: Flow<ByteArray>): Unit = write(name) {
        chunks.collect { writeBytes(it) }
    }

    public suspend fun entry(name: String, file: Path): Unit = write(name) {
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(CHUNK)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                writeBytes(buffer, read)
            }
        }
    }

    private suspend fun writeBytes(bytes: ByteArray, size: Int = bytes.size) {
        var offset = 0
        while (offset < size) {
            val count = minOf(CHUNK, size - offset)
            zip.write(bytes, offset, count)
            drain()
            offset += count
        }
    }

    private suspend inline fun write(name: String, content: () -> Unit) {
        require(name.isNotEmpty() && '\\' !in name && name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Unsafe ZIP entry name: '$name'" }
        zip.putNextEntry(ZipEntry(name))
        content()
        zip.closeEntry()
        drain()
    }
}

private const val CHUNK = 64 * 1024

/** Drains compressed data as entries are written. The final ZIP directory grows with the number of entries. */
internal fun zipStream(block: suspend ZipWriter.() -> Unit): Flow<ByteArray> = flow {
    currentCoroutineContext().ensureActive()
    val buffer = ByteArrayOutputStream()
    ZipOutputStream(buffer).use { zip ->
        ZipWriter(zip) {
            if (buffer.size() >= CHUNK) {
                emit(buffer.toByteArray())
                buffer.reset()
            }
        }.block()
        zip.finish()
        emit(buffer.toByteArray())
    }
}.flowOn(BlockingDispatcher.dispatcher).buffer(0)
