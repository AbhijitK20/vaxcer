package org.vaxcer.core.health

public enum class HealthStatus { UP, DOWN }

/** The result of one health check. [details] must be serializable to JSON and must not contain secrets. */
public class Health(
    public val status: HealthStatus,
    public val details: Map<String, Any?> = emptyMap(),
) {
    override fun toString(): String = "Health($status, $details)"

    public companion object {
        public fun up(details: Map<String, Any?> = emptyMap()): Health = Health(HealthStatus.UP, details)
        public fun down(details: Map<String, Any?> = emptyMap()): Health = Health(HealthStatus.DOWN, details)
    }
}

/**
 * Checks one dependency for the readiness endpoint, such as a database or a message broker.
 * Register implementations as Vaxels. A check that throws or exceeds the timeout counts as DOWN.
 *
 * ```
 * @Component
 * class PaymentApiHealth(private val client: WebClient) : HealthIndicator {
 *     override val name = "paymentApi"
 *     override suspend fun check() =
 *         if (client.get("/ping").exchange().status.isError) Health.down() else Health.up()
 * }
 * ```
 */
public interface HealthIndicator {
    /** The key of this check in the response. */
    public val name: String

    public suspend fun check(): Health
}
