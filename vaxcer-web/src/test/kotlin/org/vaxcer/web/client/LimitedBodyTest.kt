package org.vaxcer.web.client

import org.vaxcer.web.http.HttpMethod
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpHeaders
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LimitedBodyTest {
    private class Subscription : Flow.Subscription {
        var cancelled = false
        override fun request(n: Long) = Unit
        override fun cancel() { cancelled = true }
    }

    private fun subscriber(
        limit: Long,
        contentLength: Long? = null,
        method: HttpMethod = HttpMethod.GET,
        status: Int = 200,
    ): Pair<HttpResponse.BodySubscriber<ByteArray>, Subscription> {
        val headers = HttpHeaders.of(contentLength?.let { mapOf("Content-Length" to listOf(it.toString())) } ?: emptyMap()) { _, _ -> true }
        val info = object : HttpResponse.ResponseInfo {
            override fun statusCode() = status
            override fun headers() = headers
            override fun version() = HttpClient.Version.HTTP_1_1
        }
        val subscriber = limitedBody(limit, method).apply(info)
        return subscriber to Subscription().also(subscriber::onSubscribe)
    }

    private fun failure(subscriber: HttpResponse.BodySubscriber<ByteArray>): Throwable =
        assertFailsWith<ExecutionException> { subscriber.body.toCompletableFuture().get() }.cause!!

    @Test
    fun `when the body fits the limit then it is read whole across buffers`() {
        val (subscriber, _) = subscriber(limit = 4)
        subscriber.onNext(listOf(ByteBuffer.wrap(byteArrayOf(1, 2)), ByteBuffer.wrap(byteArrayOf(3))))
        subscriber.onNext(listOf(ByteBuffer.wrap(byteArrayOf(4))))
        subscriber.onComplete()
        assertContentEquals(byteArrayOf(1, 2, 3, 4), subscriber.body.toCompletableFuture().get())
    }

    @Test
    fun `when the body grows past the limit then reading stops and fails`() {
        val (subscriber, subscription) = subscriber(limit = 4)
        subscriber.onNext(listOf(ByteBuffer.wrap(ByteArray(3))))
        subscriber.onNext(listOf(ByteBuffer.wrap(ByteArray(2))))
        subscriber.onComplete()
        assertTrue(subscription.cancelled)
        assertIs<IOException>(failure(subscriber))
    }

    @Test
    fun `when Content-Length exceeds the limit then the body is refused before it arrives`() {
        val (subscriber, subscription) = subscriber(limit = 4, contentLength = 5)
        assertTrue(subscription.cancelled)
        assertIs<IOException>(failure(subscriber))
    }

    @Test
    fun `HEAD and 304 responses accept a representation larger than the buffer limit`() {
        for ((method, status) in listOf(HttpMethod.HEAD to 200, HttpMethod.GET to 304)) {
            val (subscriber, _) = subscriber(limit = 4, contentLength = 5, method = method, status = status)
            subscriber.onComplete()
            assertContentEquals(byteArrayOf(), subscriber.body.toCompletableFuture().get())
        }
    }
}
