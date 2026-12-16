---
description: Protect routes with JWT access tokens, route-specific access policies, and controller annotations
---

# Authentication and authorization

Add `vaxcer-security` to protect an API with access tokens issued by an external authorization server.

Authentication and authorization are disabled by default. Put both the enable flag and the route rules under `vaxcer.security`.

```kotlin
implementation("io.github.vaxcer:vaxcer-security:1.5.0")
```

## Route access policies

For applications started with `runVaxcer<App>()`, enable route security with `vaxcer.security.enabled`. With the lightweight `vaxcer { }` builder, set `routeAccess = JwtRouteAccess(properties)` directly.

Clients send tokens in the `Authorization: Bearer <access-token>` header over HTTPS. [Enable HTTPS in vaxcer](./server#https) or terminate TLS at the proxy in front of it.

```toml
[vaxcer.security]
enabled = true
issuer = "https://id.example.com"
audience = "orders-api"
jwks-uri = "https://id.example.com/.well-known/jwks.json"
roles-claim = "roles"

[[vaxcer.security.routes]]
method = "GET"
path = "/health"
access = "PUBLIC"

[[vaxcer.security.routes]]
method = "GET"
path = "/me"
access = "AUTHENTICATED"

[[vaxcer.security.routes]]
method = "GET"
path = "/orders/{id}"
access = "REQUIRE"
scopes = ["orders.read"]
roles = ["operator"]
```

| Policy | Example route | Requirement |
|---|---|---|
| `PUBLIC` | `/health` | Allows access without reading a token |
| `AUTHENTICATED` | `/me` | Requires a valid token |
| `REQUIRE` | `/orders/{id}` | Requires a valid token with all specified scopes and roles |

vaxcer reads scopes from the space-separated `scope` string in the token. It reads roles from the string array in the top-level claim named by `roles-claim`.

Use the route template registered with the router as the policy path. The same rules apply to annotated controllers and lambda routes. vaxcer denies access to registered routes that have no policy. When a GET route handles a HEAD request, the GET rule applies.

The CORS filter responds to preflight requests before routing. Application filters that send their own responses also run before route policies. Register operations that need protection as routes. If metrics are enabled, configure a method and an access policy for the scrape endpoint. The same applies to the [health check](./health#with-the-security-module) and [OpenAPI document](./openapi) paths. [Static files](./static-files) are not routes, so access policies do not apply to them.

## Set access policies on controllers {#access-policy}

To keep a policy in the controller code instead of the configuration file, use `@AccessPolicy`. On a function, it applies to that handler. On a class, it applies to every handler in the class.

```kotlin
@Controller
@AccessPolicy(AccessMode.AUTHENTICATED)
class OrderController(private val orders: OrderService) {
    @GetMapping("/orders/{id}")
    @AccessPolicy(AccessMode.REQUIRE, scopes = ["orders.read"], roles = ["operator"])
    suspend fun find(@PathVariable id: Long): Order = orders.find(id)

    @GetMapping("/orders")
    suspend fun mine(): List<Order> = orders.mine()
}
```

In this example, `GET /orders/{id}` uses the `REQUIRE` policy of the function, and `GET /orders` uses the `AUTHENTICATED` policy of the class.

vaxcer selects one policy in this order. It does not combine policies.

1. A rule in `vaxcer.security.routes` for the same method and path
2. The `@AccessPolicy` of the function
3. The `@AccessPolicy` of the class

If none of them exists, vaxcer denies access. An annotation has the same constraints as a configured rule. For example, the application does not start if a `REQUIRE` policy has no scope and no role. Lambda routes cannot have annotations, so put their rules in the configuration file.

## Token validation and user identity

`JwtRouteAccess` uses Nimbus JOSE + JWT to check the signature, token type (`at+jwt` or `application/at+jwt`), issuer, audience, subject (`sub`), and expiration. It also checks the start of the validity period if `nbf` is present. It allows 60 seconds of clock skew.

By default, vaxcer accepts only RS256 signatures. If the authorization server signs with another algorithm, list it in `algorithms`. vaxcer rejects tokens signed with an algorithm that is not in the list.

```toml
[vaxcer.security]
algorithms = ["ES256"]
```

| Key type | Algorithms |
|---|---|
| RSA | `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512` |
| EC | `ES256`, `ES384`, `ES512` |

The JWKS must contain a public key whose type matches each listed algorithm. You cannot list HMAC algorithms that use a shared secret, such as `HS256`, or `EdDSA`.

vaxcer fetches public keys from the configured HTTPS JWKS endpoint and caches them. When keys rotate, it rate-limits refresh requests. Key retrieval runs outside the event loop.

Handlers can read the authenticated principal with `io.vaxcer.security.currentPrincipalOrNull`.

```kotlin
@GetMapping("/me")
suspend fun me(): String = checkNotNull(currentPrincipalOrNull()).subject
```

## Error responses

| Status | Cause |
|---|---|
| `401` | The token is missing or invalid. The response includes the `WWW-Authenticate: Bearer` header. |
| `403` | The token is valid but lacks the permissions required for the route. |
| `503` | vaxcer cannot retrieve a key from the public key server. |
