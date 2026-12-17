package org.vaxcer.graphql

import graphql.schema.idl.RuntimeWiring
import org.vaxcer.web.http.HttpRequest
import kotlin.reflect.KClass

/** Binds a suspend Vaxel method to a query field. An empty [name] uses the method name. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class GraphQlQuery(val name: String = "")

/** Binds a suspend Vaxel method to a mutation field. An empty [name] uses the method name. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class GraphQlMutation(val name: String = "")

/** Binds a suspend Vaxel method returning a Flow of non-null events to a subscription field. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class GraphQlSubscription(val name: String = "")

/** The HTTP request or WebSocket upgrade request and the coerced arguments for one resolver call. */
public class GraphQlContext internal constructor(
    public val request: HttpRequest,
    public val arguments: Map<String, Any?>,
) {
    /** Returns a coerced SDL argument by name. Use [arguments] to distinguish missing values from explicit nulls. */
    @Suppress("UNCHECKED_CAST")
    public fun <T> argument(name: String): T? = arguments[name] as T?
}

/** Adds wiring for custom scalars, abstract types, directives, or nested fields. Register it as a Vaxel. */
public fun interface GraphQlWiringCustomizer {
    public fun customize(wiring: RuntimeWiring.Builder)
}

/** The root operation of a generated resolver. */
public enum class GraphQlOperation {
    QUERY,
    MUTATION,
    SUBSCRIPTION,
}

/** A direct call from a generated registry to a resolver on a Vaxel. */
public class GraphQlResolverBinding(
    public val type: KClass<*>,
    public val operation: GraphQlOperation,
    public val field: String,
    public val invoke: suspend (Any, GraphQlContext) -> Any?,
)

/** Service provider implemented by vaxcer-ksp. */
public interface GraphQlResolverRegistry {
    public val resolvers: List<GraphQlResolverBinding>
}
