package org.vaxcer.data.redis

import org.vaxcer.core.health.Health
import org.vaxcer.core.health.HealthIndicator

/** Reports DOWN when Redis does not answer PING with PONG. */
internal class RedisHealthIndicator(private val redis: Redis) : HealthIndicator {
    override val name: String = "redis"

    override suspend fun check(): Health =
        if (redis.awaitCommands().ping() == "PONG") Health.up() else Health.down()
}
