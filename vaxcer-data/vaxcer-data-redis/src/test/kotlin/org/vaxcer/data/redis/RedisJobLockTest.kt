package org.vaxcer.data.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.ScriptOutputType
import io.lettuce.core.SetArgs
import io.lettuce.core.api.coroutines.RedisCoroutinesCommands
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalLettuceCoroutinesApi::class)
class RedisJobLockTest {
    private val clientCommands = mockk<RedisCoroutinesCommands<String, String>>()
    private val redis = mockk<Redis> { coEvery { awaitCommands() } returns clientCommands }

    @Test
    fun `when the caller is cancelled while awaiting the SET reply then the lock is released with its token`() = runBlocking {
        val token = slot<String>()
        coEvery { clientCommands.set("vaxcer:lock:cleanup", capture(token), any<SetArgs>()) } throws CancellationException("cancelled")
        coEvery { clientCommands.eval<Long>(any<String>(), ScriptOutputType.INTEGER, arrayOf("vaxcer:lock:cleanup"), any(), "0") } returns 1L

        assertFailsWith<CancellationException> { RedisJobLock(redis).tryLock("cleanup", 10.minutes) }
        coVerify { clientCommands.eval<Long>(any<String>(), ScriptOutputType.INTEGER, arrayOf("vaxcer:lock:cleanup"), token.captured, "0") }
    }
}
