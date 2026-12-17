package org.vaxcer.web.routing

import org.vaxcer.web.http.HttpMethod
import java.util.EnumMap

/**
 * Routes requests using a trie of path segments.
 *
 * - Register routes only during startup. After registration, multiple threads can call [match] concurrently.
 * - Literal segments take precedence over path variables. The router backtracks to a variable if the literal branch has no match.
 * - Each route supplies its own variable names. Methods on the same complete path must use the same names.
 * - HEAD falls back to the GET handler. The transport omits the body.
 * - One method and path can have a route for each API version, and one route without a version.
 *   A request with a version selects that version's route, or else the route without a version.
 *   If the complete path and method match but no route serves the version, the search stops with [RouteMatch.UnsupportedVersion].
 */
@OptIn(ExperimentalVersionOverloading::class)
public class Router {
    private val root = Node()
    private val registered = mutableListOf<Route>()

    public val routes: List<Route> get() = registered.toList()

    public fun add(method: HttpMethod, pattern: String, handler: RouteHandler): Route = add(method, pattern, null, handler)

    /** Registers [handler]. A non-null [version] limits the route to requests that ask for that API version. */
    public fun add(method: HttpMethod, pattern: String, version: String?, handler: RouteHandler): Route {
        require(version == null || (version.isNotEmpty() && version.none(Char::isWhitespace))) {
            "API version must be nonblank and contain no whitespace: '$version'"
        }
        val parsed = PathPattern.parse(pattern)
        var node = root
        for (segment in parsed.segments) {
            node = when (segment) {
                is PathPattern.Segment.Literal -> node.literals.getOrPut(segment.value) { Node() }
                is PathPattern.Segment.Variable -> node.variable ?: Node().also { node.variable = it }
            }
        }
        val versions = node.routes[method]
        val duplicate = versions?.get(version)
        check(duplicate == null) { "Route already registered: ${describe(method, pattern, version)} (existing: ${duplicate!!.pattern})" }
        val existing = node.routes.values.firstOrNull()?.all()?.firstOrNull()
        check(existing == null || existing.pattern.segments == parsed.segments) {
            "Use the same path variable names for $method $pattern and $existing"
        }
        // Access rules and the OpenAPI document key routes by the template, so all versions must share it.
        check(versions == null || versions.all().all { it.pattern.raw == parsed.raw }) {
            "All API versions of $method $pattern must use the same path template: ${versions!!.all().first().pattern.raw}"
        }
        // The transport chooses streaming from the method and path before it reads the version.
        check(versions == null || versions.all().all { it.handler.streamingBody == handler.streamingBody }) {
            "All API versions of $method $pattern must agree on whether they stream the request body"
        }
        val route = Route(method, parsed, handler, version)
        node.routes.getOrPut(method) { Versions() }.put(route)
        registered += route
        return route
    }

    /**
     * [rawPath] is the raw path before decoding, without the query string.
     * [version] is the API version that the request asks for, or null if it asks for none.
     */
    public fun match(method: HttpMethod, rawPath: String, @IntroducedAt("1.5.0") version: String? = null): RouteMatch =
        match(method, rawPath, version, anyVersion = false)

    /** Finds a route regardless of its version. All versions of a method and path stream alike, so the transport can ask before it reads headers. */
    internal fun matchAnyVersion(method: HttpMethod, rawPath: String): RouteMatch = match(method, rawPath, null, anyVersion = true)

    private fun match(method: HttpMethod, rawPath: String, version: String?, anyVersion: Boolean): RouteMatch {
        val segments = PathPattern.splitPath(rawPath).map(PathDecoder::decode)
        val search = Search(method, segments, version, anyVersion)
        search.walk(root, 0)
        search.found?.let { return it }
        search.unsupported?.let { return it }
        search.allowed?.let { return RouteMatch.MethodNotAllowed(it) }
        return RouteMatch.NotFound
    }

    /** Routes of one method and path, keyed by API version. */
    private class Versions {
        var unversioned: Route? = null
        val versioned = LinkedHashMap<String, Route>()

        operator fun get(version: String?): Route? = if (version == null) unversioned else versioned[version]

        fun put(route: Route) {
            val version = route.version
            if (version == null) unversioned = route else versioned[version] = route
            if (versioned.isNotEmpty()) all().forEach { it.selectedByVersion = true }
        }

        fun select(version: String?, anyVersion: Boolean): Route? =
            if (anyVersion) unversioned ?: versioned.values.first()
            else version?.let { versioned[it] } ?: unversioned

        fun all(): List<Route> = listOfNotNull(unversioned) + versioned.values
    }

    private class Node {
        val literals = HashMap<String, Node>()
        var variable: Node? = null
        val routes = EnumMap<HttpMethod, Versions>(HttpMethod::class.java)

        fun versionsFor(method: HttpMethod): Versions? =
            routes[method] ?: if (method == HttpMethod.HEAD) routes[HttpMethod.GET] else null
    }

    private class Search(val method: HttpMethod, val segments: List<String>, val version: String?, val anyVersion: Boolean) {
        var found: RouteMatch.Found? = null
        var unsupported: RouteMatch.UnsupportedVersion? = null
        var allowed: MutableSet<HttpMethod>? = null
        private val values = ArrayList<String>()

        fun walk(node: Node, index: Int): Boolean {
            if (index == segments.size) {
                if (node.routes.isEmpty()) return false
                val versions = node.versionsFor(method)
                if (versions == null) {
                    val methods = allowed ?: mutableSetOf<HttpMethod>().also { allowed = it }
                    methods.addAll(node.routes.keys)
                    if (HttpMethod.GET in node.routes) methods.add(HttpMethod.HEAD)
                    return false
                }
                val route = versions.select(version, anyVersion)
                if (route == null) {
                    // Stop here. A variable route elsewhere could stream differently from what the transport chose.
                    unsupported = RouteMatch.UnsupportedVersion(version, versions.versioned.keys.toSet())
                    return true
                }
                found = RouteMatch.Found(route, route.pattern.variableNames.zip(values).toMap())
                return true
            }
            val segment = segments[index]
            node.literals[segment]?.let { if (walk(it, index + 1)) return true }
            val variable = node.variable ?: return false
            values += segment
            if (walk(variable, index + 1)) return true
            values.removeAt(values.lastIndex)
            return false
        }
    }

    private companion object {
        fun describe(method: HttpMethod, pattern: String, version: String?) =
            if (version == null) "$method $pattern" else "$method $pattern (API version $version)"
    }
}

public class Route internal constructor(
    public val method: HttpMethod,
    public val pattern: PathPattern,
    public val handler: RouteHandler,
    /** The API version that this route serves, or null if it serves requests of any version. */
    public val version: String? = null,
) {
    /** True if another route has the same method and path with a version, so the requested version selected this route. */
    internal var selectedByVersion: Boolean = false

    override fun toString(): String = if (version == null) "$method $pattern" else "$method $pattern (API version $version)"
}

public sealed interface RouteMatch {
    public class Found(public val route: Route, public val pathVariables: Map<String, String>) : RouteMatch
    public data object NotFound : RouteMatch
    public class MethodNotAllowed(public val allowed: Set<HttpMethod>) : RouteMatch

    /**
     * The method and path have routes, but none for the requested [version] and none without a version.
     * A null [version] means that the request did not ask for one.
     */
    public class UnsupportedVersion(public val version: String?, public val supported: Set<String>) : RouteMatch
}
