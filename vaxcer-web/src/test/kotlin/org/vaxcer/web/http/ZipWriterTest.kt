package org.vaxcer.web.http

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ZipWriterTest {
    private fun unzip(chunks: List<ByteArray>): Map<String, ByteArray> {
        val input = ZipInputStream(ByteArrayInputStream(chunks.fold(ByteArray(0)) { all, next -> all + next }))
        return generateSequence { input.nextEntry }.associate { it.name to input.readAllBytes() }
    }

    @Test
    fun `an archive contains text, bytes, files, and streams`(@TempDir directory: Path) = runTest {
        val large = Random(1).nextBytes(300_000)
        val file = Files.write(directory.resolve("large.bin"), large)
        val response = ResponseEntity.zip("보고서.zip") {
            entry("한글/메모.txt", "안녕")
            entry("raw.bin", byteArrayOf(1, 2))
            entry("large.bin", file)
            entry("stream.txt", flowOf("a".toByteArray(), "b".toByteArray()))
        }
        assertEquals("application/zip", response.headers["Content-Type"])
        assertEquals("attachment; filename=\"___.zip\"; filename*=UTF-8''%EB%B3%B4%EA%B3%A0%EC%84%9C.zip", response.headers["Content-Disposition"])
        val chunks = response.body!!.toList()
        assertTrue(chunks.size > 1, "A large archive is sent in several chunks")
        val entries = unzip(chunks)
        assertEquals(listOf("한글/메모.txt", "raw.bin", "large.bin", "stream.txt"), entries.keys.toList())
        assertEquals("안녕", entries.getValue("한글/메모.txt").decodeToString())
        assertContentEquals(large, entries.getValue("large.bin"))
        assertEquals("ab", entries.getValue("stream.txt").decodeToString())
        assertTrue(unzip(ResponseEntity.zip("empty.zip") {}.body!!.toList()).isEmpty())
    }

    @Test
    fun `a client that stops reading stops the source`() = runTest {
        var produced = 0
        val source = flow { repeat(1_000) { produced++; emit(Random(it).nextBytes(64 * 1024)) } }
        ResponseEntity.zip("a.zip") { entry("a.bin", source) }.body!!.take(1).toList()
        assertTrue(produced < 1_000, "produced $produced chunks")
    }

    @Test
    fun `unsafe names and failures reach the collector`() = runTest {
        for (name in listOf("", "/etc/passwd", "../a", "a/../../b", "a\\b", "a//b")) {
            assertFailsWith<IllegalArgumentException>(name) { ResponseEntity.zip("a.zip") { entry(name, "x") }.body!!.toList() }
        }
        val error = assertFailsWith<IllegalStateException> {
            ResponseEntity.zip("a.zip") { entry("a", flow { error("source failed") }) }.body!!.toList()
        }
        assertEquals("source failed", error.message)
    }
}
