package org.vaxcer.netty

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelPromise
import io.netty.handler.codec.http.DefaultHttpContent
import io.netty.handler.codec.http.DefaultHttpRequest
import io.netty.handler.codec.http.DefaultLastHttpContent
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.LastHttpContent
import io.netty.handler.codec.http3.Http3ErrorCode
import io.netty.handler.codec.http3.Http3Exception
import io.netty.handler.codec.quic.QuicStreamChannel
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class Http3StreamHandlerTest {
    private val handler = Http3StreamHandler()
    private val promise = mockk<ChannelPromise>()
    private val stream = mockk<QuicStreamChannel> {
        every { isActive } returns true
        every { shutdown(any<Int>()) } returns promise
    }
    private val ctx = mockk<ChannelHandlerContext> {
        every { channel() } returns stream
        every { fireChannelRead(any()) } returns this
        every { close() } returns promise
        every { close(promise) } returns promise
    }

    private fun startUpload(length: Long?) {
        val request = DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/")
        if (length != null) request.headers().set(HttpHeaderNames.CONTENT_LENGTH, length)
        handler.channelRead(ctx, request)
    }

    @Test
    fun `when FIN ends a short upload then the body cannot complete`() {
        startUpload(5)
        val chunk = DefaultHttpContent(Unpooled.wrappedBuffer(ByteArray(3)))
        handler.channelRead(ctx, chunk)
        chunk.release()
        handler.channelRead(ctx, LastHttpContent.EMPTY_LAST_CONTENT)
        verify(exactly = 0) { ctx.fireChannelRead(LastHttpContent.EMPTY_LAST_CONTENT) }
        verifyOrder {
            stream.shutdown(Http3ErrorCode.H3_MESSAGE_ERROR.code())
            ctx.close()
        }
    }

    @Test
    fun `when trailers end a short upload then the stream resets and releases the trailers`() {
        startUpload(1)
        val last = DefaultLastHttpContent(Unpooled.buffer(1))
        last.trailingHeaders().set("x-checksum", "abc")
        handler.channelRead(ctx, last)
        assertEquals(0, last.refCnt())
        verify(exactly = 0) { ctx.fireChannelRead(last) }
        verify { stream.shutdown(Http3ErrorCode.H3_MESSAGE_ERROR.code()) }
    }

    @Test
    fun `when the length matches or is absent then the last content reaches the reader`() {
        for (length in listOf(5L, null)) {
            startUpload(length)
            val chunk = DefaultHttpContent(Unpooled.wrappedBuffer(ByteArray(2)))
            handler.channelRead(ctx, chunk)
            verify { ctx.fireChannelRead(chunk) }
            chunk.release()
            val last = DefaultLastHttpContent(Unpooled.wrappedBuffer(ByteArray(3)))
            handler.channelRead(ctx, last)
            verify { ctx.fireChannelRead(last) }
            last.release()
        }
        verify(exactly = 0) { stream.shutdown(any<Int>()) }
    }

    @Test
    fun `when the declared length is zero then unexpected content is released`() {
        startUpload(0)
        val extra = DefaultHttpContent(Unpooled.wrappedBuffer(byteArrayOf(1)))
        handler.channelRead(ctx, extra)
        assertEquals(0, extra.refCnt())
        verify { stream.shutdown(Http3ErrorCode.H3_MESSAGE_ERROR.code()) }
    }

    @Test
    fun `when Netty rejects excess DATA then the stream keeps the message error code`() {
        handler.exceptionCaught(ctx, Http3Exception(Http3ErrorCode.H3_MESSAGE_ERROR, "Extra DATA"))
        verify { stream.shutdown(Http3ErrorCode.H3_MESSAGE_ERROR.code()) }
    }

    @Test
    fun `when a response ends early then the stream resets before close`() {
        every { stream.isOutputShutdown } returns false
        handler.close(ctx, promise)
        verifyOrder {
            stream.shutdown(Http3ErrorCode.H3_INTERNAL_ERROR.code())
            ctx.close(promise)
        }
    }

    @Test
    fun `when the codec has sent FIN then close preserves the completed response`() {
        every { stream.isOutputShutdown } returns true
        handler.close(ctx, promise)
        verify(exactly = 0) { stream.shutdown(any<Int>()) }
        verify { ctx.close(promise) }
    }
}
