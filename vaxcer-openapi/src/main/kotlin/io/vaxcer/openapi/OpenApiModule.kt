package io.vaxcer.openapi

import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.InjectionPoint
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.core.env.Environment
import io.vaxcer.core.sortedByOrder
import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.json.JsonCodec
import io.vaxcer.web.routing.ApiVersionConfig
import io.vaxcer.web.routing.Route
import io.vaxcer.web.routing.RouteContributor
import io.vaxcer.web.routing.RoutesBuilder
import org.slf4j.LoggerFactory
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonToken
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.json.JsonFactory

/**
 * Settings under `vaxcer.openapi.*`.
 * ```toml
 * [vaxcer.openapi]
 * enabled = true
 * title = "Orders API"
 * version = "1.3.0"
 * ui = true
 * ```
 */
public data class OpenApiProperties(
    val enabled: Boolean = false,
    val path: String = "/openapi.json",
    val title: String = "API",
    val version: String = "1.0.0",
    val description: String? = null,
    val servers: List<String> = emptyList(),
    /** Serves Swagger UI at [uiPath]. The page loads Swagger UI from the jsDelivr CDN. */
    val ui: Boolean = false,
    val uiPath: String = "/swagger-ui",
    /**
     * Declares a JWT bearer scheme and requires it on operations. Routes with a PUBLIC policy under `vaxcer.security.routes`
     * are marked as open. Leave unset to follow `vaxcer.security.enabled`.
     */
    val bearerAuth: Boolean? = null,
) {
    init {
        for (value in listOf(path, uiPath)) {
            require(value.startsWith("/") && value.none { it in "{}?#\"'<>\\ " }) { "vaxcer.openapi paths must be fixed paths starting with /: $value" }
        }
    }

    internal fun excludedPaths(environment: Environment): Set<String> = buildSet {
        add(path)
        if (ui) add(uiPath)
        addAll(environment.property<Set<String>>("vaxcer.openapi.exclude-paths").orEmpty())
    }
}

/** Serves the classpath document selected by `vaxcer.openapi.source`, or generates one from the routes. */
public class OpenApiModule : VaxcerModule {
    override val name: String = "openapi"

    override fun configure(container: VaxelContainer) {
        val environment = container.environment
        if (environment.property<Boolean>("vaxcer.openapi.enabled") != true) return
        val properties = environment.bind<OpenApiProperties>("vaxcer.openapi")
        val source = environment.property<String>("vaxcer.openapi.source")
        container.register(VaxelDefinition("openApiEndpoint", OpenApiEndpoint::class, source = "vaxcer-openapi") { resolver ->
            if (source != null) {
                val bytes = readOpenApiResource(source)
                OpenApiEndpoint(properties) { bytes }
            } else {
                val specVersion = environment.property<String>("vaxcer.openapi.spec-version") ?: DEFAULT_SPEC_VERSION
                val info = generatedInfo(properties, environment)
                val configuredRoutes = configuredSecurityRoutes(info, environment)
                val defaultVersion = environment.property<String>("vaxcer.server.api-version.default-version")
                val versionHeader = environment.property<String>("vaxcer.server.api-version.header")
                val versionQuery = environment.property<String>("vaxcer.server.api-version.query-parameter")
                val apiVersion = if (versionHeader == null && versionQuery == null) null
                    else ApiVersionConfig(versionHeader, versionQuery, defaultVersion)
                val customizers = container.getAll<OpenApiDocumentCustomizer>().sortedByOrder()
                val codec = resolver.resolve(InjectionPoint(JsonCodec::class))!!
                val excluded = properties.excludedPaths(environment)
                OpenApiEndpoint(properties) { registered ->
                    val routes = documentedRoutes(registered, defaultVersion)
                    val annotated = if (configuredRoutes == null) emptySet() else publicAnnotatedRoutes(routes, configuredRoutes)
                    val generator = OpenApiGenerator(specVersion, info.copy(publicRoutes = info.publicRoutes + annotated))
                    generator.apiVersion = apiVersion
                    val result = generator.prepare(routes, customizers, excluded)
                    if (result.omitted.isNotEmpty()) {
                        LoggerFactory.getLogger(OpenApiModule::class.java).warn(
                            "OpenAPI {} omitted features that require OpenAPI 3.2: {}",
                            specVersion, result.omitted.joinToString(),
                        )
                    }
                    codec.write(result.document)
                }
            }
        })
    }

    private fun generatedInfo(properties: OpenApiProperties, environment: Environment): OpenApiInfo {
        val securityEnabled = environment.property<Boolean>("vaxcer.security.enabled") == true
        val bearerAuth = properties.bearerAuth ?: securityEnabled
        // Read the route policies without a dependency on vaxcer-security.
        val publicRoutes = if (bearerAuth && securityEnabled) {
            environment.bind<SecurityRoutes>("vaxcer.security").routes
                .filter { it.access.equals("public", ignoreCase = true) }
                .mapTo(HashSet()) { "${it.method.name} ${it.path}" }
        } else {
            emptySet()
        }
        return OpenApiInfo(properties.title, properties.version, properties.description, properties.servers, bearerAuth, publicRoutes)
    }

    /** Routes with a rule under `vaxcer.security.routes`, or null when the document does not mark public routes. */
    private fun configuredSecurityRoutes(info: OpenApiInfo, environment: Environment): Set<String>? {
        if (!info.bearerAuth || environment.property<Boolean>("vaxcer.security.enabled") != true) return null
        // A custom RouteAccess can enable security without vaxcer-security. Then no route has @AccessPolicy.
        if (!securityAnnotationsPresent) return null
        return environment.bind<SecurityRoutes>("vaxcer.security").routes.mapTo(HashSet()) { "${it.method.name} ${it.path}" }
    }
}

private val securityAnnotationsPresent: Boolean = try {
    Class.forName("io.vaxcer.security.AccessPolicy", false, OpenApiModule::class.java.classLoader)
    true
} catch (_: ClassNotFoundException) {
    false
}

/**
 * Keeps one route for each method and path, because an OpenAPI path item has one operation per method.
 * Prefers the route of [defaultVersion], then the route without a version, then the highest version.
 */
internal fun documentedRoutes(routes: List<Route>, defaultVersion: String?): List<Route> {
    val chosen = LinkedHashMap<Pair<HttpMethod, String>, Route>()
    for (route in routes) {
        val key = route.method to route.pattern.raw
        val current = chosen[key]
        if (current == null || documentationRank(route, defaultVersion) > documentationRank(current, defaultVersion)) chosen[key] = route
    }
    val kept = chosen.values.toSet()
    return routes.filter { it in kept }
}

private class DocumentationRank(val tier: Int, val version: String?) : Comparable<DocumentationRank> {
    override fun compareTo(other: DocumentationRank): Int =
        if (tier != other.tier) tier.compareTo(other.tier) else compareVersions(version.orEmpty(), other.version.orEmpty())
}

private fun documentationRank(route: Route, defaultVersion: String?): DocumentationRank = when (route.version) {
    null -> DocumentationRank(1, null)
    defaultVersion -> DocumentationRank(2, route.version)
    else -> DocumentationRank(0, route.version)
}

/** Compares dot-separated versions by number where both parts are numbers, for example `1.10` after `1.9`. */
private fun compareVersions(a: String, b: String): Int {
    val left = a.split('.')
    val right = b.split('.')
    for (i in 0 until maxOf(left.size, right.size)) {
        val l = left.getOrElse(i) { "" }
        val r = right.getOrElse(i) { "" }
        val ln = l.toLongOrNull()
        val rn = r.toLongOrNull()
        val result = if (ln != null && rn != null) ln.compareTo(rn) else l.compareTo(r)
        if (result != 0) return result
    }
    return 0
}

/** The part of `vaxcer.security` that the document needs. */
internal data class SecurityRoutes(val routes: List<SecurityRoute> = emptyList())

internal data class SecurityRoute(val method: HttpMethod, val path: String, val access: String)

internal fun readOpenApiResource(
    source: String,
    loader: ClassLoader = Thread.currentThread().contextClassLoader ?: OpenApiModule::class.java.classLoader,
): ByteArray {
    require(source.startsWith("classpath:")) { "vaxcer.openapi.source must be a classpath resource: $source" }
    val path = source.removePrefix("classpath:").removePrefix("/")
    require(path.isNotBlank() && !path.endsWith('/')) { "vaxcer.openapi.source must name a JSON resource: $source" }
    val bytes = requireNotNull(loader.getResourceAsStream(path)) { "OpenAPI resource not found: $source" }.use { it.readBytes() }
    val invalidDocument = "OpenAPI resource must contain a single JSON object: $source"
    try {
        JsonFactory().createParser(ObjectReadContext.empty(), bytes).use { parser ->
            require(parser.nextToken() == JsonToken.START_OBJECT) { invalidDocument }
            parser.skipChildren()
            require(parser.nextToken() == null) { invalidDocument }
        }
    } catch (e: JacksonException) {
        throw IllegalArgumentException(invalidDocument, e)
    }
    return bytes
}

internal class OpenApiEndpoint(
    private val properties: OpenApiProperties,
    private val loadDocument: (List<Route>) -> ByteArray,
) : RouteContributor {
    private lateinit var document: Lazy<ByteArray>

    override fun register(routes: RoutesBuilder) {
        document = lazy { loadDocument(routes.registeredRoutes) }
        routes.get(properties.path) {
            HttpResponse(headers = HttpHeaders.of(HttpHeaders.CONTENT_TYPE to JsonCodec.CONTENT_TYPE), body = document.value)
        }
        if (properties.ui) {
            val page = swaggerUi(properties.title, properties.path).toByteArray(Charsets.UTF_8)
            routes.get(properties.uiPath) {
                HttpResponse(headers = HttpHeaders.of(HttpHeaders.CONTENT_TYPE to "text/html; charset=UTF-8"), body = page)
            }
        }
    }

    @Suppress("RETURN_VALUE_NOT_USED") // Initialize the cached bytes before the server binds.
    override fun afterRoutesRegistered() {
        document.value
    }

    private fun swaggerUi(title: String, documentPath: String): String {
        val escaped = title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <title>$escaped</title>
              <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5/swagger-ui.css">
            </head>
            <body>
              <div id="swagger-ui"></div>
              <script src="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5/swagger-ui-bundle.js"></script>
              <script>SwaggerUIBundle({ url: "$documentPath", dom_id: "#swagger-ui" });</script>
            </body>
            </html>
        """.trimIndent()
    }
}
