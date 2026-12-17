package org.vaxcer.data.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.SetArgs
import io.lettuce.core.api.coroutines.RedisCoroutinesCommands
import io.lettuce.core.codec.StringCodec
import io.lettuce.core.protocol.CommandArgs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalLettuceCoroutinesApi::class)
class RedisLookupCacheTest {
    private val clientCommands = mockk<RedisCoroutinesCommands<String, String>>()
    private val redis = mockk<Redis> { coEvery { awaitCommands() } returns clientCommands }
    private val cache = RedisOperations(redis)

    @Test
    fun `a cache hit returns an empty string and keeps its expiry`() = runBlocking {
        coEvery { clientCommands.get("product") } returns ""
        assertEquals("", cache.getOrLoad("product", 1.minutes) { error("Unexpected load") })
        coVerify(exactly = 0) { clientCommands.set(any(), any(), any<SetArgs>()) }
    }

    @Test
    fun `invalid expiry is rejected before reading the key`() = runBlocking {
        assertFailsWith<IllegalArgumentException> { cache.getOrLoad("product", Duration.ZERO) { "value" } }
        coVerify(exactly = 0) { redis.awaitCommands() }
    }

    @Test
    fun `a miss writes the loader result and a later call reads it`() = runBlocking {
        coEvery { clientCommands.get("product") } returnsMany listOf(null, "value")
        val options = slot<SetArgs>()
        coEvery { clientCommands.set("product", "value", capture(options)) } returns "OK"
        assertEquals("value", cache.getOrLoad("product", 1.minutes) { "value" })
        assertEquals("value", cache.getOrLoad("product", 1.minutes) { error("Unexpected load") })
        coVerify(exactly = 1) { clientCommands.set("product", "value", any<SetArgs>()) }
        val args = CommandArgs(StringCodec.UTF8)
        options.captured.build(args)
        assertEquals("PX 60000 NX", args.toCommandString())
    }

    @Test
    fun `a concurrent fill wins over a slower loader`() = runBlocking {
        coEvery { clientCommands.get("product") } returnsMany listOf(null, "winner")
        coEvery { clientCommands.set("product", "late", any<SetArgs>()) } returns null
        assertEquals("winner", cache.getOrLoad("product", 1.minutes) { "late" })
    }

    @Test
    fun `losing a fill race does not recreate a subsequently invalidated key`() = runBlocking {
        coEvery { clientCommands.get("product") } returns null
        coEvery { clientCommands.set("product", "late", any<SetArgs>()) } returns null
        assertEquals("late", cache.getOrLoad("product", 1.minutes) { "late" })
        coVerify(exactly = 1) { clientCommands.set("product", "late", any<SetArgs>()) }
    }

    @Test
    fun `a loader failure propagates without filling the cache`() = runBlocking {
        coEvery { clientCommands.get("product") } returns null
        assertFailsWith<IllegalStateException> { cache.getOrLoad("product", 1.minutes) { error("Load failed") } }
        coVerify(exactly = 0) { clientCommands.set(any(), any(), any<SetArgs>()) }
    }

    @Test
    fun `invalidation reports whether the key existed`() = runBlocking {
        coEvery { clientCommands.del("product") } returnsMany listOf(1L, 0L)
        assertTrue(cache.invalidate("product"))
        assertFalse(cache.invalidate("product"))
    }
}
