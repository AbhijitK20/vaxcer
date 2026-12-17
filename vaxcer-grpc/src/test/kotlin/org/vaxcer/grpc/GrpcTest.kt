package org.vaxcer.grpc

import io.grpc.CallOptions
import io.grpc.Deadline
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class GrpcTest {
    @Test
    fun `only native gRPC media types select the shared transport`() {
        assertTrue(isGrpcContentType("application/grpc"))
        assertTrue(isGrpcContentType("application/grpc+proto"))
        assertTrue(isGrpcContentType("application/grpc; charset=utf-8"))
        assertTrue(isGrpcContentType("APPLICATION/GRPC"))
        assertTrue(isGrpcContentType("Application/Grpc+proto"))
        assertTrue(isGrpcContentType("Application/gRPC; charset=utf-8"))
        assertFalse(isGrpcContentType("application/grpc-web+proto"))
        assertFalse(isGrpcContentType("application/grpcxyz"))
        assertFalse(isGrpcContentType("application/json"))
    }

    @Test
    fun `the configured timeout starts fresh for each call`() {
        val limit = CallDeadline(2.seconds)
        val first = limit.options(CallOptions.DEFAULT).deadline
        val second = limit.options(CallOptions.DEFAULT).deadline
        assertNotSame(first, second)
        assertTrue(checkNotNull(second).timeRemaining(TimeUnit.MILLISECONDS) in 1..2000)
    }

    @Test
    fun `a shorter caller deadline takes precedence but cannot extend the configured limit`() {
        val limit = CallDeadline(5.seconds)
        val short = Deadline.after(1, TimeUnit.SECONDS)
        val long = Deadline.after(1, TimeUnit.MINUTES)
        assertSame(short, limit.options(CallOptions.DEFAULT.withDeadline(short)).deadline)
        assertTrue(checkNotNull(limit.options(CallOptions.DEFAULT.withDeadline(long)).deadline).isBefore(long))
    }

    @Test
    fun `clients require a target and a finite positive deadline`() {
        assertFailsWith<IllegalArgumentException> { GrpcClientProperties(" ") }
        for (duration in listOf(Duration.ZERO, (-1).seconds, Duration.INFINITE)) {
            assertFailsWith<IllegalArgumentException> { GrpcClientProperties("example.org:443", deadline = duration) }
        }
    }

    @Test
    fun `dedicated TLS requires both files and cannot override shared TLS`() {
        assertFailsWith<IllegalArgumentException> { GrpcProperties(certificateChain = "cert.pem") }
        assertFailsWith<IllegalArgumentException> { GrpcProperties(privateKey = "key.pem") }
        assertFailsWith<IllegalArgumentException> {
            GrpcProperties(sharePort = true, certificateChain = "cert.pem", privateKey = "key.pem")
        }
    }
}
