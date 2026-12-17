package org.vaxcer.data.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.ScriptOutputType.INTEGER
import io.lettuce.core.ScriptOutputType.VALUE
import io.lettuce.core.api.coroutines.RedisCoroutinesCommands
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart.UNDISPATCHED
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalLettuceCoroutinesApi::class)
class RedisCacheTest {
    private val clientCommands = mockk<RedisCoroutinesCommands<String, String>>()
    private val redis = mockk<Redis> { coEvery { awaitCommands() } returns clientCommands }
    private val operations = RedisOperations(redis)
    private val cache = operations.cache("names", ttl = 5.minutes)
    private val item = "vaxcer:cache:v1:5:names:item"

    @Test
    fun `namespace boundaries keep keys distinct and typed values use the supplied decoder`() = runTest {
        val prices = operations.cache<Int, Long>(
            namespace = "shop:eu",
            ttl = 1.minutes,
            encodeKey = Int::toString,
            encodeValue = Long::toString,
            decodeValue = String::toLong,
        )
        val shop = operations.cache("shop", ttl = 1.minutes)
        coEvery { clientCommands.hget("vaxcer:cache:v1:7:shop:eu:7", "value") } returns "42"
        coEvery { clientCommands.hget("vaxcer:cache:v1:4:shop:eu:7", "value") } returns null
        assertEquals(42L, prices.get(7))
        assertNull(shop.get("eu:7"))
    }

    @Test
    fun `a caller waiting for another owner returns its empty value without loading`() = runTest {
        coEvery { clientCommands.eval<String>(any<String>(), VALUE, arrayOf(item), any(), "30000") } returnsMany listOf("W", "V")
        assertEquals("", cache.getOrLoad("item") { error("Unexpected load") })
        coVerify(exactly = 2) { clientCommands.eval<String>(any<String>(), VALUE, arrayOf(item), any(), "30000") }
    }

    @Test
    fun `a waiter that acquires an expired lease publishes its encoded value with the cache TTL`() = runTest {
        val prices = operations.cache<Int, Long>(
            namespace = "prices",
            ttl = 1.minutes,
            encodeKey = { "p-$it" },
            encodeValue = { "cents-$it" },
            decodeValue = { it.removePrefix("cents-").toLong() },
            loadLease = 2.seconds,
        )
        val key = arrayOf("vaxcer:cache:v1:6:prices:p-7")
        val tokens = mutableListOf<String>()
        coEvery { clientCommands.eval<String>(any<String>(), VALUE, key, capture(tokens), "2000") } returnsMany listOf("W", "L")
        coEvery { clientCommands.eval<Long>(any<String>(), INTEGER, key, any(), "cents-42", "60000") } returns 1L
        assertEquals(42L, prices.getOrLoad(7) { 42L })
        coVerify(exactly = 1) { clientCommands.eval<Long>(any<String>(), INTEGER, key, tokens.last(), "cents-42", "60000") }
    }

    @Test
    fun `invalidation allows a second owner and the old caller only returns its own result`() = runTest {
        val otherClient = RedisOperations(redis).cache("names", ttl = 5.minutes)
        val tokens = mutableListOf<String>()
        coEvery { clientCommands.eval<String>(any<String>(), VALUE, arrayOf(item), capture(tokens), "30000") } returns "L"
        coEvery { clientCommands.eval<Long>(any<String>(), INTEGER, item) } returnsMany listOf(0L, 1L)
        coEvery { clientCommands.eval<Long>(any<String>(), INTEGER, arrayOf(item), any(), "new", "300000") } returns 1L
        coEvery { clientCommands.eval<Long>(any<String>(), INTEGER, arrayOf(item), any(), "old", "300000") } returns 0L

        val finish = CompletableDeferred<Unit>()
        val old = async(start = UNDISPATCHED) {
            cache.getOrLoad("item") {
                finish.await()
                "old"
            }
        }
        assertFalse(otherClient.invalidate("item"))
        assertEquals("new", otherClient.getOrLoad("item") { "new" })
        finish.complete(Unit)
        assertEquals("old", old.await())

        assertEquals(2, tokens.size)
        assertNotEquals(tokens[0], tokens[1])
        coVerify(exactly = 1) { clientCommands.eval<Long>(any<String>(), INTEGER, arrayOf(item), tokens[0], "old", "300000") }
        coVerify(exactly = 1) { clientCommands.eval<Long>(any<String>(), INTEGER, arrayOf(item), tokens[1], "new", "300000") }
        assertTrue(cache.invalidate("item"))
    }

    @Test
    fun `a failed loader releases only its token and preserves the cause if Redis cleanup fails`() = runTest {
        val tokens = mutableListOf<String>()
        val readFailure = IllegalArgumentException("Read failed")
        val cleanupFailure = IllegalStateException("Redis unavailable")
        coEvery { clientCommands.eval<String>(any<String>(), VALUE, arrayOf(item), capture(tokens), "30000") } returns "L"
        coEvery { clientCommands.eval<Long>(any<String>(), INTEGER, arrayOf(item), any()) } throws cleanupFailure
        val thrown = assertFailsWith<IllegalArgumentException> { cache.getOrLoad("item") { throw readFailure } }
        assertSame(readFailure, thrown)
        assertEquals(listOf(cleanupFailure), thrown.suppressedExceptions)
        coVerify(exactly = 1) { clientCommands.eval<Long>(any<String>(), INTEGER, arrayOf(item), tokens.single()) }
    }

    @Test
    fun `invalid cache and lease durations are rejected before connecting`() {
        assertFailsWith<IllegalArgumentException> { operations.cache("n", ttl = Duration.ZERO) }
        assertFailsWith<IllegalArgumentException> { operations.cache("n", ttl = 1.minutes, loadLease = Duration.INFINITE) }
        coVerify(exactly = 0) { redis.awaitCommands() }
    }
}
