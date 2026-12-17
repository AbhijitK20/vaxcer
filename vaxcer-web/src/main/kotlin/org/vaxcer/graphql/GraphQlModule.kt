package org.vaxcer.graphql

import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.core.sortedByOrder
import org.vaxcer.web.error.ErrorHandler
import org.vaxcer.web.json.JsonCodec
import org.vaxcer.web.routing.RouteContributor
import org.vaxcer.web.routing.RoutesBuilder
import java.util.ServiceLoader

/** Settings under `vaxcer.graphql`. */
public data class GraphQlProperties(
    val enabled: Boolean = false,
    val path: String = "/graphql",
    val schema: String = "classpath:graphql/schema.graphqls",
    val maxDepth: Int = 20,
    val maxComplexity: Int = 500,
    val introspection: Boolean = true,
    val connectionInitTimeoutMillis: Long = 5000,
    val maxConcurrentOperations: Int = 32,
) {
    init {
        require(path.startsWith('/') && path.none { it in "{}*?#\\%" || it.isWhitespace() || it.isISOControl() }) {
            "vaxcer.graphql.path must be a fixed path starting with /"
        }
        require(schema.startsWith("classpath:") && schema.removePrefix("classpath:").trim('/').isNotBlank() && !schema.endsWith('/')) {
            "vaxcer.graphql.schema must name a classpath resource"
        }
        require(maxDepth > 0) { "vaxcer.graphql.max-depth must be positive" }
        require(maxComplexity > 0) { "vaxcer.graphql.max-complexity must be positive" }
        require(connectionInitTimeoutMillis > 0) { "vaxcer.graphql.connection-init-timeout-millis must be positive" }
        require(maxConcurrentOperations > 0) { "vaxcer.graphql.max-concurrent-operations must be positive" }
    }
}

/** Registers the GraphQL endpoint when `vaxcer.graphql.enabled` is true. */
public class GraphQlModule : VaxcerModule {
    override val name: String = "graphql"

    override fun configure(container: VaxelContainer) {
        val environment = container.environment
        if (environment.property<Boolean>("vaxcer.graphql.enabled") != true) return
        try {
            Class.forName("graphql.GraphQL", false, javaClass.classLoader)
            Class.forName("kotlinx.coroutines.reactive.ReactiveFlowKt", false, javaClass.classLoader)
        } catch (e: ClassNotFoundException) {
            throw IllegalStateException(
                "vaxcer.graphql.enabled=true requires com.graphql-java:graphql-java and org.jetbrains.kotlinx:kotlinx-coroutines-reactive",
                e,
            )
        }
        val properties = environment.bind<GraphQlProperties>("vaxcer.graphql")
        val loader = Thread.currentThread().contextClassLoader ?: javaClass.classLoader
        container.register(VaxelDefinition("graphQlEndpoint", GraphQlEndpoint::class, source = "vaxcer-web") {
            GraphQlEndpoint(properties, loader, container, container.get<JsonCodec>(), container.get<ErrorHandler>())
        })
    }
}

private class GraphQlEndpoint(
    private val properties: GraphQlProperties,
    private val loader: ClassLoader,
    private val container: VaxelContainer,
    private val codec: JsonCodec,
    private val errorHandler: ErrorHandler,
) : RouteContributor {
    override fun register(routes: RoutesBuilder) {
        val resource = properties.schema.removePrefix("classpath:").removePrefix("/")
        val sdl = requireNotNull(loader.getResourceAsStream(resource)) {
            "GraphQL schema resource not found: ${properties.schema}"
        }.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val bindings = ServiceLoader.load(GraphQlResolverRegistry::class.java, loader)
            .flatMap { it.resolvers }
            .mapNotNull { binding -> container.getOrNull(binding.type)?.let { BoundResolver(binding, it) } }
        val customizers = container.getAll<GraphQlWiringCustomizer>().sortedByOrder()
        val engine = GraphQlEngine(properties, sdl, bindings, customizers, errorHandler)
        val http = GraphQlHttp(engine, codec)
        val socket = GraphQlSocket(engine, codec, properties)
        routes.get(properties.path) { socket.upgrade(it) ?: http.handle(it) }
        routes.post(properties.path, handler = http::handle)
    }
}
