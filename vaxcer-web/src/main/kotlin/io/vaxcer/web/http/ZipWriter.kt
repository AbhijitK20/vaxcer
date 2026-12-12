package io.vaxcer.web.http

import io.vaxcer.runtime.BlockingDispatcher
import kotlinx.coroutines.flow.Flow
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
        zip.write(bytes)
        drain()
    }

    public suspend fun entry(name: String, chunks: Flow<ByteArray>): Unit = write(name) {
        chunks.collect {
            zip.write(it)
            drain()
        }
    }

    public suspend fun entry(name: String, file: Path): Unit = write(name) {
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(CHUNK)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                zip.write(buffer, 0, read)
                drain()
            }
        }
    }

    private inline fun write(name: String, content: () -> Unit) {
        require(name.isNotEmpty() && '\\' !in name && name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Unsafe ZIP entry name: '$name'" }
        zip.putNextEntry(ZipEntry(name))
        content()
        zip.closeEntry()
    }
}

private const val CHUNK = 64 * 1024

/** Holds about one chunk in memory. The client's read speed limits how fast [block] proceeds. */
internal fun zipStream(block: suspend ZipWriter.() -> Unit): Flow<ByteArray> = flow {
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
}.flowOn(BlockingDispatcher.dispatcher)
