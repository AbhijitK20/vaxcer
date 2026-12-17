package org.vaxcer.web.http

import org.vaxcer.web.error.ResponseStatusException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RequestBodyStreamTest {
    private class Body(override val contentLength: Long?, chunks: Flow<ByteArray>) :
        RequestBodyStream, Flow<ByteArray> by chunks

    @Test
    fun `when chunks exactly fill the size limit then collection returns all bytes in order`() = runTest {
        val body = Body(null, flowOf(byteArrayOf(1, 2), byteArrayOf(3)))
        assertContentEquals(byteArrayOf(1, 2, 3), body.readAll(maxBytes = 3))
    }

    @Test
    fun `when declared length exceeds the limit then collection fails with 413 before reading`() = runTest {
        val body = Body(4, flow { error("Unexpected body collection") })
        val error = assertFailsWith<ResponseStatusException> { body.readAll(maxBytes = 3) }
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, error.status)
    }

    @Test
    fun `when a stream of unknown length exceeds the limit then collection fails with 413`() = runTest {
        val body = Body(null, flowOf(byteArrayOf(1, 2), byteArrayOf(3, 4)))
        val error = assertFailsWith<ResponseStatusException> { body.readAll(maxBytes = 3) }
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, error.status)
    }
}
