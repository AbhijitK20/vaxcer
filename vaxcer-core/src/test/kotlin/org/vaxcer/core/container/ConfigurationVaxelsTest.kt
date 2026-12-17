package org.vaxcer.core.container

import org.vaxcer.core.Vaxel
import org.vaxcer.core.ConditionalOnProperty
import org.vaxcer.core.Configuration
import org.vaxcer.core.ConfigurationProperties
import org.vaxcer.core.Profile
import org.vaxcer.core.Value
import org.vaxcer.core.env.Environment
import org.vaxcer.core.env.PropertySource
import org.junit.jupiter.api.Test
import kotlin.reflect.KClass
import kotlin.reflect.typeOf
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ConfigurationVaxelsTest {
    private fun container(env: Environment, vararg types: KClass<*>) =
        VaxelContainer(env).apply { types.forEach(::registerClass); refresh() }

    @ConfigurationProperties("payment")
    data class PaymentProperties(val apiUrl: String, val timeout: Duration = 3.seconds)

    class PaymentClient(val props: PaymentProperties)

    @Test
    fun `when a constructor needs configuration properties then it receives the bound object`() {
        val c = container(Environment.of("payment.api-url" to "https://pay", "payment.timeout" to "10s"), PaymentProperties::class, PaymentClient::class)
        assertEquals(PaymentProperties("https://pay", 10.seconds), c.get<PaymentClient>().props)
    }

    @Test
    fun `when required configuration is missing then creation identifies the property key`() {
        val e = assertFailsWith<VaxelCreationException> { container(Environment.of(), PaymentProperties::class) }
        assertContains(e.message!!, "payment.api-url")
    }

    class Greeter(
        @Value("\${app.greeting:hello}") val greeting: String,
        @Value("\${app.retries}") val retries: Int,
        @Value("\${app.hosts:a,b}") val hosts: List<String>,
        @Value("prefix-\${app.name:none}") val label: String,
        @Value("\${app.optional}") val optional: String?,
    )

    @Test
    fun `when constructor values use placeholders then injection converts them and applies defaults`() {
        val greeter = container(Environment.of("app.retries" to "3", "app.name" to "vx"), Greeter::class).get<Greeter>()
        assertEquals("hello", greeter.greeting)
        assertEquals(3, greeter.retries)
        assertEquals(listOf("a", "b"), greeter.hosts)
        assertEquals("prefix-vx", greeter.label)
        assertNull(greeter.optional)
    }

    @Test
    fun `when a required value has no source then creation reports the missing key`() {
        val e = assertFailsWith<VaxelCreationException> { container(Environment.of(), Greeter::class) }
        assertContains(e.message!!, "app.retries")
    }

    @Test
    fun `when an embedded value cannot convert then its text is absent from the exception`() {
        val env = Environment.of("app.password" to "private-text")
        for (type in listOf(typeOf<Int>(), typeOf<List<Int>>())) {
            val error = assertFailsWith<VaxelCreationException> {
                VaxelSupport.value(env, "prefix-\${app.password}", type, optional = false, description = "port")
            }
            assertEquals("port: cannot convert configuration value to $type", error.message)
            assertNull(error.cause)
        }
    }

    class Region(
        @Value("\${APP_REGION:local}") val direct: String,
        @Value("region=\${APP_REGION:local}") val embedded: String,
        @Value("\${APP_REGION:local}/\${app.zone:west}") val regionAndZone: String,
        @Value("\${APP_PORT}") val port: Int?,
    )

    @Test
    fun `when a value has several sources then direct and embedded placeholders use the same precedence`() {
        fun checkRegion(sources: List<PropertySource>, variables: Map<String, String>, expected: String, port: Int?) {
            val env = Environment(sources, emptyList(), variables)
            val region = container(env, Region::class).get<Region>()
            assertEquals(expected, region.direct)
            assertEquals("region=$expected", region.embedded)
            assertEquals("$expected/west", region.regionAndZone)
            assertEquals(port, region.port)
        }

        val variables = mapOf("APP_REGION" to "\${DEPLOY_REGION}", "DEPLOY_REGION" to "prod", "APP_PORT" to "8080")
        checkRegion(emptyList(), variables, "prod", 8080)
        checkRegion(listOf(PropertySource("nested", mapOf("appregion.label" to "east"))), variables, "prod", 8080)
        checkRegion(listOf(PropertySource("overrides", mapOf("APP_REGION" to "override"))), variables, "override", 8080)
        checkRegion(emptyList(), emptyMap(), "local", null)
    }

    class StructuredValues(
        @Value("\${payment}") val payment: PaymentProperties,
        @Value("\${app.hosts}") val hosts: List<String>,
    )

    @Test
    fun `when a placeholder names structured data then it binds objects and indexed lists`() {
        val env = Environment.of("payment.api-url" to "https://pay", "app.hosts[0]" to "a", "app.hosts[1]" to "b")
        val values = container(env, StructuredValues::class).get<StructuredValues>()
        assertEquals(PaymentProperties("https://pay"), values.payment)
        assertEquals(listOf("a", "b"), values.hosts)
    }

    interface Mailer
    @Profile("prod")
    class SmtpMailer : Mailer
    @Profile("!prod")
    class LogMailer : Mailer

    @Test
    fun `when profiles change then the matching implementation is selected`() {
        assertEquals(SmtpMailer::class, container(Environment.of(profiles = listOf("prod")), SmtpMailer::class, LogMailer::class).get<Mailer>()::class)
        assertEquals(LogMailer::class, container(Environment.of(), SmtpMailer::class, LogMailer::class).get<Mailer>()::class)
    }

    @ConditionalOnProperty("features.cache.enabled")
    class CacheFeature

    @ConditionalOnProperty("features.mode", havingValue = "fast", matchIfMissing = true)
    class FastMode

    @Test
    fun `when a property condition has no target value then a missing or false value disables it`() {
        assertNull(container(Environment.of(), CacheFeature::class).getOrNull<CacheFeature>())
        assertNull(container(Environment.of("features.cache.enabled" to "false"), CacheFeature::class).getOrNull<CacheFeature>())
        assertNotNull(container(Environment.of("features.cache.enabled" to "true"), CacheFeature::class).getOrNull<CacheFeature>())
    }

    @Test
    fun `when a property condition accepts a missing key then a conflicting value still disables it`() {
        assertNotNull(container(Environment.of(), FastMode::class).getOrNull<FastMode>())
        assertNotNull(container(Environment.of("features.mode" to "FAST"), FastMode::class).getOrNull<FastMode>())
        assertNull(container(Environment.of("features.mode" to "slow"), FastMode::class).getOrNull<FastMode>())
    }

    class Store(val kind: String)

    @Configuration
    class StoreConfig {
        @Vaxel
        @Profile("test")
        fun memoryStore() = Store("memory")

        @Vaxel
        @Profile("!test")
        fun diskStore(@Value("\${store.path:/tmp}") path: String) = Store("disk:$path")
    }

    @Test
    fun `when a factory has a profile condition then only the active factory supplies the dependency`() {
        assertEquals("memory", container(Environment.of(profiles = listOf("test")), StoreConfig::class).get<Store>().kind)
        assertEquals("disk:/data", container(Environment.of("store.path" to "/data"), StoreConfig::class).get<Store>().kind)
    }

    @Test
    fun `when the environment is requested then the container supplies the configured instance`() {
        val env = Environment.of("a" to "1")
        assertSame(env, container(env).get<Environment>())
    }
}
