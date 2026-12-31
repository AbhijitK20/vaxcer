---
description: Serve GraphQL queries, mutations, and subscriptions with suspend Vaxel methods
---

# GraphQL APIs

Connect Vaxel functions to schema fields to serve a GraphQL API. The server accepts queries and mutations over HTTP and subscriptions over WebSocket at the same path.

In the app's `build.gradle.kts`, apply the [KSP plugin](./ksp) and add these dependencies. KSP is required. At build time, it checks the resolver signatures and generates the list of resolvers that the app loads at startup.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer:1.5.0")
    implementation("com.graphql-java:graphql-java:26.2")
    runtimeOnly("org.jetbrains.kotlinx:kotlinx-coroutines-reactive:1.11.0")
    ksp("org.vaxcer:vaxcer-ksp:1.5.0")
}
```

Enable GraphQL in `profile.toml`. The default path is `/graphql`.

```toml
[vaxcer.graphql]
enabled = true
```

Save this GraphQL Schema Definition Language (SDL) file as `src/main/resources/graphql/schema.graphqls`.

```graphql
type Query {
  greeting(name: String!): String!
}

type Mutation {
  echo(message: String!): String!
}

type Subscription {
  count: Int!
}
```

For each root field, write one `suspend` member function of a Vaxel and annotate it. Read the coerced SDL arguments and the request from `GraphQlContext`. If the field name differs from the Kotlin function name, set `name` in the annotation.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.graphql.GraphQlContext
import org.vaxcer.graphql.GraphQlMutation
import org.vaxcer.graphql.GraphQlQuery
import org.vaxcer.graphql.GraphQlSubscription
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

@Component
class GreetingResolvers {
    @GraphQlQuery
    suspend fun greeting(context: GraphQlContext): String =
        "Hello, ${requireNotNull(context.argument<String>("name"))}!"

    @GraphQlMutation
    suspend fun echo(context: GraphQlContext): String =
        requireNotNull(context.argument<String>("message"))

    @GraphQlSubscription
    suspend fun count(): Flow<Int> = flowOf(1, 2, 3)
}
```

- A resolver takes no parameters or one non-null `GraphQlContext`.
- A subscription resolver returns a non-null `Flow` of non-null events.
- If a root field has no resolver, the app does not start. The error message names the field.
- To register custom scalars, type resolvers for interfaces and unions, or nested field fetchers, use a `GraphQlWiringCustomizer` Vaxel.

## Send a query or mutation

Start the app and send a query with `POST`.

```bash
curl http://localhost:8080/graphql \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/graphql-response+json' \
  --data '{"query":"{ greeting(name: \"Ada\") }"}'
```

The server returns this response.

```json
{"data":{"greeting":"Hello, Ada!"}}
```

You can also send a query with `GET`. Put the URL-encoded `query` in the URL and add `operationName`, `variables`, or `extensions` if you need them. `variables` and `extensions` are JSON objects. Send mutations with `POST`.

The default response type is `application/graphql-response+json`. If the client requests `application/json` in `Accept`, the server uses `application/json` only for 2xx responses.

| Status | Situation |
|---|---|
| 200 | The operation ran without errors |
| 294 | Some fields failed, and the response contains both `data` and `errors` |
| 400 | The JSON or GraphQL syntax is invalid, or the client requested a subscription over HTTP |
| 405 | The client requested a mutation with `GET`. The response has `Allow: POST` |
| 406 | `Accept` contains no supported type |
| 415 | The `Content-Type` of a `POST` is not `application/json` |
| 422 | A request field has the wrong type, or the server could not produce `data` |

For the status code rules, see the [GraphQL over HTTP specification](https://http-spec.graphql.org/draft/).

## Subscribe over WebSocket

1. Connect to `ws://localhost:8080/graphql` with the `graphql-transport-ws` subprotocol. Without the subprotocol, the server returns 400.
2. Send `{"type":"connection_init"}` and wait for `connection_ack`.
3. Send this subscription message.

   ```json
   {"id":"count-1","type":"subscribe","payload":{"query":"subscription { count }"}}
   ```

The server sends each value in a `next` message. When the `Flow` finishes, it sends `complete`. To cancel collection earlier, send `{"id":"count-1","type":"complete"}`.

## Configure access and limits {#settings}

[Route access policies](./security) apply to `GET` and `POST` at the configured path. The `GET` rule applies to WebSocket upgrades. Pass credentials in the upgrade request. The server does not authenticate with the `payload` of `connection_init`.

When a resolver fails with an exception, the server puts the status code from the `ErrorHandler` in the error's `extensions.status`. Exception handlers in `@ControllerAdvice` do not apply. For a `ResponseStatusException` with a 4xx status, the server sends the `reason` to the client. For any other exception, it hides the message and sends `GraphQL resolver failed`.

[HTTP metrics](./metrics) and [tracing](./tracing) record HTTP requests and the WebSocket handshake. Resolvers can read the request context and its request ID, including during a subscription.

| `vaxcer.graphql` key | Default | Behavior |
| --- | --- | --- |
| `enabled` | `false` | Register the endpoint when set to `true`. |
| `path` | `"/graphql"` | Fixed path for HTTP and WebSocket. |
| `schema` | `"classpath:graphql/schema.graphqls"` | UTF-8 SDL resource on the classpath. |
| `max-depth` | `20` | Maximum nested field depth. |
| `max-complexity` | `500` | Maximum field count. Each fragment spread counts its fields. |
| `introspection` | `true` | Set to `false` in production to disable `__schema` and `__type`. |
| `connection-init-timeout-millis` | `5000` | Milliseconds to wait for `connection_init`. After that, the server closes the connection with `4408`. |
| `max-concurrent-operations` | `32` | Maximum active operations per WebSocket connection. An operation over the limit gets an `error` message, and the connection stays open. |
