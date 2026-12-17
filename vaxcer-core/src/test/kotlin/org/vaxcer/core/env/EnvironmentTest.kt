package org.vaxcer.core.env

import org.vaxcer.core.convert.DataSize
import org.junit.jupiter.api.Test
import kotlin.reflect.typeOf
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class EnvironmentTest {
    @Test
    fun `when sources overlap then higher priority values replace matching keys and lists`() {
        val high = PropertySource("override", mapOf("app.name" to "custom", "app.servers[0].host" to "primary"))
        val low = PropertySource("base", mapOf(
            "app.name" to "default",
            "app.greeting" to "hello \${app.name}",
            "app.servers[0].host" to "a",
            "app.servers[1].host" to "b",
        ))
        val env = Environment(listOf(high, low), emptyList(), emptyMap())

        assertEquals("hello custom", env["app.greeting"])
        assertEquals("primary", env["app.servers[0].host"])
        assertNull(env["app.servers[1].host"])
    }

    @Test
    fun `when a profile expression is negated then only inactive profiles satisfy it`() {
        val env = Environment.of(profiles = listOf("dev", "local"))
        assertTrue(env.acceptsProfiles("local"))
        assertTrue(env.acceptsProfiles("!prod"))
        assertTrue(!env.acceptsProfiles("prod", "!dev"))
    }

    @Test
    fun `when key spelling varies by case or separator then lookup finds the same property`() {
        val env = Environment.of("vaxcer.server.max-content-length" to "10MB")
        assertEquals("10MB", env["vaxcer.server.maxContentLength"])
        assertEquals("10MB", env["VAXCER.SERVER.MAX_CONTENT_LENGTH"])
    }

    @Test
    fun `when an environment key contains a numeric segment then it becomes a list index`() {
        assertEquals("app.servers[0].host", PropertyKeys.fromEnvironmentVariable("APP_SERVERS_0_HOST"))
    }

    // ---------- Placeholders ----------

    @Test
    fun `when placeholders reference other keys then resolution follows defaults and detects broken references`() {
        val env = Environment(
            sources = listOf(PropertySource("inline", mapOf(
                "a" to "\${missing:fallback}",
                "b" to "\${DB_PASSWORD}",
                "c" to "x-\${a}-\${missing2:\${a}}",
                "loop1" to "\${loop2}",
                "loop2" to "\${loop1}",
                "broken" to "\${nope}",
            ))),
            activeProfiles = emptyList(),
            environmentVariables = mapOf("DB_PASSWORD" to "s3cret"),
        )
        assertEquals("fallback", env["a"])
        assertEquals("s3cret", env["b"])
        assertEquals("x-fallback-fallback", env["c"])
        assertContains(assertFailsWith<ConfigurationException> { env["loop1"] }.message!!, "Circular property reference")
        assertContains(assertFailsWith<ConfigurationException> { env["broken"] }.message!!, "nope")
    }

    @Test
    fun `when a placeholder is unclosed then the error reports the property key without its value`() {
        val env = Environment.of("app.password" to "private-text\${")
        val error = assertFailsWith<ConfigurationException> { env.property<String>("app.password") }

        assertEquals("Unclosed placeholder in property 'app.password'", error.message)
    }

    // ---------- Binding ----------

    @Test
    fun `when a list has no scalar or indexed values then its placeholder falls back to the environment`() {
        fun hosts(vararg properties: Pair<String, String>): Any? {
            val env = Environment(
                listOf(PropertySource("config", properties.toMap())), emptyList(), mapOf("APP_HOSTS" to "a,b"),
            )
            return env.bindPlaceholder("APP_HOSTS", typeOf<List<String>>())
        }

        assertEquals(listOf("a", "b"), hosts("app-hosts.label" to "east"))
        assertEquals(listOf("west"), hosts("app-hosts.label" to "east", "app-hosts[0]" to "west"))
        assertEquals(listOf("local"), hosts("app-hosts.label" to "east", "app-hosts" to "local"))
    }

    data class Server(val host: String, val port: Int = 80)
    enum class Mode { READ_ONLY, READ_WRITE }
    data class Pool(val size: Int = 4, val idle: Duration = 30.seconds)
    data class AppProps(
        val name: String,
        val timeout: Duration = 1.seconds,
        val maxBody: DataSize = DataSize.ofMegabytes(1),
        val mode: Mode = Mode.READ_WRITE,
        val servers: List<Server> = emptyList(),
        val tags: Set<String> = emptySet(),
        val labels: Map<String, String> = emptyMap(),
        val pool: Pool = Pool(),
        val description: String? = null,
    )

    @Test
    fun `when configuration describes a nested object then binding converts its fields and keeps defaults`() {
        val env = Environment.of(
            "app.name" to "demo",
            "app.timeout" to "500ms",
            "app.max-body" to "10MB",
            "app.mode" to "read-only",
            "app.servers[0].host" to "a",
            "app.servers[1].host" to "b",
            "app.servers[1].port" to "8080",
            "app.tags" to "x, y, x",
            "app.labels.team-name" to "core",
            "app.pool.idle" to "5m",
        )
        val props = env.bind<AppProps>("app")
        assertEquals("demo", props.name)
        assertEquals(500.milliseconds, props.timeout)
        assertEquals(10L * 1024 * 1024, props.maxBody.bytes)
        assertEquals(Mode.READ_ONLY, props.mode)
        assertEquals(listOf(Server("a", 80), Server("b", 8080)), props.servers)
        assertEquals(setOf("x", "y"), props.tags)
        assertEquals(mapOf("team-name" to "core"), props.labels)
        assertEquals(Pool(4, 5.minutes), props.pool)
        assertNull(props.description)
    }

    @Test
    fun `when dotted and bracketed map keys overlap then source priority selects the value`() {
        val high = PropertySource("profile", mapOf(
            "options.ssl.protocol" to "\${protocol}",
            "options.[ssl.protocol.version]" to "TLSv1.3",
            "protocol" to "TLS",
        ))
        val low = PropertySource("base", mapOf(
            "options.[ssl.protocol]" to "\${missing}",
            "options.ssl.protocol.version" to "TLSv1.2",
            "options.[client.id]" to "app",
        ))
        val env = Environment(listOf(high, low), emptyList(), emptyMap())

        assertEquals(
            mapOf("ssl.protocol" to "TLS", "ssl.protocol.version" to "TLSv1.3", "client.id" to "app"),
            env.property<Map<String, String>>("options"),
        )
    }

    @Test
    fun `when map entries contain objects or lists then binding preserves their nested keys`() {
        val env = Environment.of(
            "pools.[east.primary].size" to "2",
            "labels.[east.primary][0]" to "a",
            "labels.[east.primary][1]" to "b",
        )

        assertEquals(mapOf("east.primary" to Pool(size = 2)), env.property<Map<String, Pool>>("pools"))
        assertEquals(mapOf("east.primary" to listOf("a", "b")), env.property<Map<String, List<String>>>("labels"))
        assertFailsWith<ConfigurationException> { env.property<Map<String, String>>("labels") }
    }

    @Test
    fun `when a property is missing or invalid then the error includes its full path`() {
        assertContains(
            assertFailsWith<ConfigurationException> { Environment.of().bind<AppProps>("app") }.message!!,
            "app.name",
        )
        val e = assertFailsWith<ConfigurationException> {
            Environment.of("app.name" to "x", "app.servers[0].host" to "a", "app.servers[0].port" to "eighty").bind<AppProps>("app")
        }
        assertEquals("Cannot convert property 'app.servers[0].port' to Int", e.message)
        assertNull(e.cause)
    }

    @Test
    fun `when a numeric constructor field is empty then binding reports its path`() {
        val env = Environment.of("pool.size" to "")
        val error = assertFailsWith<ConfigurationException> { env.bind<Pool>("pool") }
        assertEquals("Cannot convert property 'pool.size' to Int", error.message)
    }

    @Test
    fun `when a non-null list element is empty then binding reports its index`() {
        val env = Environment.of("ports[0]" to "")
        val error = assertFailsWith<ConfigurationException> { env.property<List<Int>>("ports") }
        assertEquals("Cannot convert property 'ports[0]' to Int", error.message)
        assertEquals(listOf(null), env.property<List<Int?>>("ports"))
        assertEquals(listOf(""), env.property<List<String>>("ports"))
    }

    @Test
    fun `when a non-null map value is empty then binding reports its key`() {
        val env = Environment.of("limits.read" to "")
        val error = assertFailsWith<ConfigurationException> { env.property<Map<String, Int>>("limits") }
        assertEquals("Cannot convert property 'limits.read' to Int", error.message)
        assertEquals(mapOf("read" to null), env.property<Map<String, Int?>>("limits"))
        assertNull(env.property<Int>("limits.read"))
    }

    @Test
    fun `when a typed property is requested then lookup converts available values and returns null for missing keys`() {
        val env = Environment.of("a.port" to "8080", "a.list[0]" to "1", "a.list[1]" to "2")
        assertEquals(8080, env.property<Int>("a.port"))
        assertEquals(listOf(1, 2), env.property<List<Int>>("a.list"))
        assertNull(env.property<Int>("a.nothing"))
    }
}
