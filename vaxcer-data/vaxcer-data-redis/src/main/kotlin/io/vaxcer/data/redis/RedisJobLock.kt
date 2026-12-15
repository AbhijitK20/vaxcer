package io.vaxcer.data.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.ScriptOutputType
import io.lettuce.core.SetArgs
import io.vaxcer.core.JobLease
import io.vaxcer.core.JobLock
import java.util.UUID
import kotlin.time.Duration

/**
 * Stores [JobLock] locks as Redis keys under `vaxcer:lock:`. Each key holds the token of its holder and expires with the lock.
 * Redis measures the expiry, so the clocks of application instances do not need to agree.
 */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
public class RedisJobLock(private val redis: Redis) : JobLock {
    override suspend fun tryLock(name: String, lockAtMostFor: Duration): JobLease? {
        require(name.isNotBlank()) { "Lock name must not be blank" }
        val key = PREFIX + name
        val token = UUID.randomUUID().toString()
        val reply = redis.awaitCommands().set(key, token, SetArgs().nx().px(lockAtMostFor.toRedisTtlMillis()))
        if (reply != "OK") return null
        return JobLease { keepFor ->
            val millis = if (keepFor.isPositive()) keepFor.toRedisTtlMillis() else 0L
            redis.awaitCommands().eval<Long>(RELEASE, ScriptOutputType.INTEGER, arrayOf(key), token, millis.toString())
        }
    }

    private companion object {
        const val PREFIX = "vaxcer:lock:"

        /** Changes the lock only while this lease still holds it. */
        val RELEASE = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            if tonumber(ARGV[2]) > 0 then return redis.call('PEXPIRE', KEYS[1], ARGV[2]) end
            return redis.call('DEL', KEYS[1])
        """.trimIndent()
    }
}
