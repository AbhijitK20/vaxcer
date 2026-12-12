package io.vaxcer.web.routing

import io.vaxcer.web.http.HttpMethod
import java.util.EnumMap

/**
 * Routes requests using a trie of path segments.
 *
 * - Register routes only during startup. After registration, multiple threads can call [match] concurrently.
 * - Literal segments take precedence over path variables. The router backtracks to a variable if the literal branch has no match.
 * - Each route supplies its own variable names. Methods on the same complete path must use the same names.
 * - HEAD falls back to the GET handler. The transport omits the body.
 */
public class Router {
    private val root = Node()
    private val registered = mutableListOf<Route>()

    public val routes: List<Route> get() = registered.toList()

    public fun add(method: HttpMethod, pattern: String, handler: RouteHandler): Route {
        val parsed = PathPattern.parse(pattern)
        var node = root
        for (segment in parsed.segments) {
            node = when (segment) {
                is PathPattern.Segment.Literal -> node.literals.getOrPut(segment.value) { Node() }
                is PathPattern.Segment.Variable -> node.variable ?: Node().also { node.variable = it }
            }
        }
        val duplicate = node.routes[method]
        check(duplicate == null) { "Route already registered: $method $pattern (existing: ${duplicate!!.pattern})" }
        val existing = node.routes.values.firstOrNull()
        check(existing == null || existing.pattern.segments == parsed.segments) {
            "Use the same path variable names for $method $pattern and $existing"
        }
        val route = Route(method, parsed, handler)
        node.routes[method] = route
        registered += route
        return route
    }

    /** [rawPath] is the raw path before decoding, without the query string. */
    public fun match(method: HttpMethod, rawPath: String): RouteMatch {
        val segments = PathPattern.splitPath(rawPath).map(PathDecoder::decode)
        val search = Search(method, segments)
        search.walk(root, 0)
        search.found?.let { return it }
        search.allowed?.let { return RouteMatch.MethodNotAllowed(it) }
        return RouteMatch.NotFound
    }

    private class Node {
        val literals = HashMap<String, Node>()
        var variable: Node? = null
        val routes = EnumMap<HttpMethod, Route>(HttpMethod::class.java)

        fun routeFor(method: HttpMethod): Route? =
            routes[method] ?: if (method == HttpMethod.HEAD) routes[HttpMethod.GET] else null
    }

    private class Search(val method: HttpMethod, val segments: List<String>) {
        var found: RouteMatch.Found? = null
        var allowed: MutableSet<HttpMethod>? = null
        private val values = ArrayList<String>()

        fun walk(node: Node, index: Int): Boolean {
            if (index == segments.size) {
                if (node.routes.isEmpty()) return false
                val route = node.routeFor(method)
                if (route == null) {
                    val methods = allowed ?: mutableSetOf<HttpMethod>().also { allowed = it }
                    methods.addAll(node.routes.keys)
                    if (HttpMethod.GET in node.routes) methods.add(HttpMethod.HEAD)
                    return false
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
}

public class Route internal constructor(
    public val method: HttpMethod,
    public val pattern: PathPattern,
    public val handler: RouteHandler,
) {
    override fun toString(): String = "$method $pattern"
}

public sealed interface RouteMatch {
    public class Found(public val route: Route, public val pathVariables: Map<String, String>) : RouteMatch
    public data object NotFound : RouteMatch
    public class MethodNotAllowed(public val allowed: Set<HttpMethod>) : RouteMatch
}
