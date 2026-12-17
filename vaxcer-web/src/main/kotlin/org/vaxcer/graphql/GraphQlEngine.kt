package org.vaxcer.graphql

import graphql.ErrorClassification
import graphql.ExecutionInput
import graphql.ExecutionResult
import graphql.GraphQL
import graphql.GraphQLContext
import graphql.GraphQLError
import graphql.GraphqlErrorBuilder
import graphql.execution.AbortExecutionException
import graphql.execution.DataFetcherExceptionHandlerResult
import graphql.execution.SubscriptionExecutionStrategy
import graphql.execution.instrumentation.DocumentAndVariables
import graphql.execution.instrumentation.InstrumentationState
import graphql.execution.instrumentation.SimplePerformantInstrumentation
import graphql.execution.instrumentation.parameters.InstrumentationExecutionParameters
import graphql.introspection.Introspection
import graphql.language.OperationDefinition
import graphql.language.OperationDefinition.Operation
import graphql.schema.DataFetcher
import graphql.schema.FieldCoordinates
import graphql.schema.idl.RuntimeWiring
import graphql.schema.idl.SchemaGenerator
import graphql.schema.idl.SchemaParser
import graphql.validation.QueryComplexityLimits
import org.vaxcer.runtime.BlockingWorkerRejectedException
import org.vaxcer.web.error.ErrorHandler
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.future.await
import kotlinx.coroutines.future.future
import kotlinx.coroutines.reactive.asPublisher
import kotlinx.coroutines.supervisorScope
import java.util.concurrent.CompletionException

internal data class BoundResolver(val binding: GraphQlResolverBinding, val target: Any)

internal enum class GraphQlTransport { GET, POST, WEBSOCKET }

internal enum class GraphQlTransportError : ErrorClassification {
    MUTATION_REQUIRES_POST,
    SUBSCRIPTION_REQUIRES_WEBSOCKET,
}

internal class GraphQlEngine(
    properties: GraphQlProperties,
    sdl: String,
    bindings: List<BoundResolver>,
    customizers: List<GraphQlWiringCustomizer>,
    private val errorHandler: ErrorHandler,
) {
    private val introspectionDisabled = !properties.introspection
    private val limits = QueryComplexityLimits.newLimits()
        .maxDepth(properties.maxDepth)
        .maxFieldsCount(properties.maxComplexity)
        .build()

    private val graphQl: GraphQL

    init {
        val wiring = RuntimeWiring.newRuntimeWiring()
        customizers.forEach { it.customize(wiring) }
        val schema = SchemaGenerator().makeExecutableSchema(SchemaParser().parse(sdl), wiring.build())
        val roots = mapOf(
            GraphQlOperation.QUERY to schema.queryType,
            GraphQlOperation.MUTATION to schema.mutationType,
            GraphQlOperation.SUBSCRIPTION to schema.subscriptionType,
        )
        val executable = schema.transformWithoutTypes { builder ->
            builder.codeRegistry(schema.codeRegistry.transform { registry ->
                val fields = HashSet<FieldCoordinates>()
                for ((binding, target) in bindings) {
                    val root = roots[binding.operation]
                    val field = binding.field
                    require(root != null && root.getFieldDefinition(field) != null) {
                        "GraphQL ${binding.operation.name.lowercase()} '$field' is missing from the schema"
                    }
                    val coordinates = FieldCoordinates.coordinates(root.name, field)
                    require(fields.add(coordinates)) { "Multiple GraphQL resolvers for $coordinates" }
                    registry.dataFetcher(coordinates, DataFetcher { environment ->
                        val execution = execution(environment.graphQlContext)
                        execution.scope.future {
                            val result = binding.invoke(target, GraphQlContext(execution.request, environment.arguments))
                            if (binding.operation == GraphQlOperation.SUBSCRIPTION) {
                                @Suppress("UNCHECKED_CAST")
                                val events = result as Flow<Any>
                                events.asPublisher(coroutineContext.minusKey(Job))
                            } else {
                                result
                            }
                        }
                    })
                }
                for (root in roots.values.filterNotNull()) {
                    for (field in root.fieldDefinitions) {
                        val coordinates = FieldCoordinates.coordinates(root.name, field.name)
                        require(coordinates in fields) {
                            "No GraphQL resolver for $coordinates. Register its Vaxel and run vaxcer-ksp."
                        }
                    }
                }
            })
        }
        graphQl = GraphQL.newGraphQL(executable)
            .instrumentation(TransportInstrumentation)
            .defaultDataFetcherExceptionHandler { parameters ->
                val environment = parameters.dataFetchingEnvironment
                val execution = execution(environment.graphQlContext)
                execution.scope.future {
                    val error = resolverError(execution.request, parameters.exception)
                    DataFetcherExceptionHandlerResult.newResult(
                        GraphqlErrorBuilder.newError(environment)
                            .message(error.message)
                            .extensions(error.extensions.orEmpty())
                            .build(),
                    ).build()
                }
            }
            .build()
    }

    suspend fun <T> execute(
        request: HttpRequest,
        operation: GraphQlRequest,
        transport: GraphQlTransport,
        consume: suspend (ExecutionResult, Operation?) -> T,
    ): T = supervisorScope {
        val execution = Execution(this, request, transport)
        val input = ExecutionInput.newExecutionInput()
            .query(operation.query)
            .operationName(operation.operationName?.takeIf(String::isNotEmpty))
            .variables(operation.variables)
            .extensions(operation.extensions)
            .graphQLContext { context ->
                context.put(Execution::class.java, execution)
                context.put(Introspection.INTROSPECTION_DISABLED, introspectionDisabled)
                context.put(QueryComplexityLimits.KEY, limits)
                context.put(SubscriptionExecutionStrategy.KEEP_SUBSCRIPTION_EVENTS_ORDERED, true)
            }
            .build()
        consume(graphQl.executeAsync(input).await(), execution.operation)
    }

    suspend fun resolverError(request: HttpRequest, failure: Throwable): GraphQLError {
        val error = if (failure is CompletionException) failure.cause ?: failure else failure
        if (error is CancellationException) currentCoroutineContext().ensureActive()
        val handled = if (error is BlockingWorkerRejectedException) {
            ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, cause = error)
        } else {
            error
        }
        val status = try {
            errorHandler.handle(request, handled).status
        } catch (_: BlockingWorkerRejectedException) {
            HttpStatus.SERVICE_UNAVAILABLE
        }
        val message = if (status.code in 400..499 && handled is ResponseStatusException) {
            handled.reason ?: status.reason
        } else {
            "GraphQL resolver failed"
        }
        return GraphqlErrorBuilder.newError().message(message).extensions(mapOf("status" to status.code)).build()
    }

    private class Execution(val scope: CoroutineScope, val request: HttpRequest, val transport: GraphQlTransport) {
        var operation: Operation? = null
    }

    private object TransportInstrumentation : SimplePerformantInstrumentation() {
        override fun instrumentDocumentAndVariables(
            documentAndVariables: DocumentAndVariables,
            parameters: InstrumentationExecutionParameters,
            state: InstrumentationState?,
        ): DocumentAndVariables {
            val execution = execution(parameters.graphQLContext)
            val definitions = documentAndVariables.document.getDefinitionsOfType(OperationDefinition::class.java)
            val name = parameters.operation
            val selected = if (name.isNullOrEmpty()) definitions.singleOrNull() else definitions.singleOrNull { it.name == name }
            val operation = selected?.operation ?: return documentAndVariables
            execution.operation = operation
            if (operation == Operation.MUTATION && execution.transport == GraphQlTransport.GET) {
                reject(GraphQlTransportError.MUTATION_REQUIRES_POST, "Use POST to execute a GraphQL mutation")
            }
            if (operation == Operation.SUBSCRIPTION && execution.transport != GraphQlTransport.WEBSOCKET) {
                reject(GraphQlTransportError.SUBSCRIPTION_REQUIRES_WEBSOCKET, "Use WebSocket to execute a GraphQL subscription")
            }
            return documentAndVariables
        }

        private fun reject(type: GraphQlTransportError, message: String): Nothing {
            throw AbortExecutionException(listOf(GraphqlErrorBuilder.newError().errorType(type).message(message).build()))
        }
    }

    private companion object {
        fun execution(context: GraphQLContext): Execution = checkNotNull(context.get(Execution::class.java))
    }
}
