---
description: Set up JWT access tokens, form login, route access policies, HTTP sessions, and CSRF protection
---

# Authentication and authorization

Add `vaxcer-security` to let only authenticated users call your routes.

```kotlin
implementation("org.vaxcer:vaxcer-security:1.5.0")
```

Choose the authentication method that fits your clients.

| Client | Feature |
|---|---|
| API client that sends a token from an external authorization server | [JWT access tokens](#jwt) |
| Browser user who signs in with a user name and a password | [Form login](#form-login) |
| Browser user who signs in through your own code | [HTTP sessions](#sessions) and [CSRF protection](#csrf) |

All four features are off by default. **If both `vaxcer.security.enabled` and `vaxcer.form-login.enabled` are off and you have not registered your own `RouteAccess`, anyone can call a route, even if it has an `@AccessPolicy` annotation.**

The app does not start with both settings on. To use both methods, turn both settings off and register a Vaxel that implements `RouteAccess`. That implementation must also verify tokens and register the sign-in and sign-out routes.

The security types and functions in the examples are in the `org.vaxcer.security` package. If you start the app with the `vaxcer { }` builder instead of `runVaxcer`, see [Register security features in the builder](#builder).

## JWT access tokens {#jwt}

Put the authorization server details and the rule for each route under `vaxcer.security`.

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

Clients send the token in the `Authorization: Bearer <access-token>` header. To keep tokens from being exposed, [enable HTTPS in vaxcer](./server#https) or terminate TLS at the proxy in front of it.

With this configuration, `/health` responds without a token. `/me` returns `401` without a valid token. `/orders/{id}` responds only if the token has both the `orders.read` scope and the `operator` role. If one is missing, it returns `403`. For other rules, see [Route access policies](#route-access-policies).

### Token validation and user identity

vaxcer checks the signature and the following values. It rejects a token that does not meet a condition with `401`.

| Value | Condition |
|---|---|
| `typ` header | `at+jwt` or `application/at+jwt`. `JWT` or a missing value is rejected. |
| `alg` header | An algorithm listed in `algorithms` |
| `iss` | Equal to `issuer` |
| `aud` | Contains `audience` |
| `sub` | Not blank |
| `exp`, `nbf` | `exp` is required. `nbf` is checked if present. The allowed clock skew is 60 seconds. |
| `scope` | Optional. A space-separated string. An array is rejected. |
| Claim named by `roles-claim` | Optional. A top-level array of strings. Another format is rejected. |

By default, vaxcer accepts only RS256 signatures. If the authorization server signs with another algorithm, add `algorithms` to `[vaxcer.security]`.

```toml
algorithms = ["ES256"]
```

| Key type | Algorithms |
|---|---|
| RSA | `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512` |
| EC | `ES256`, `ES384`, `ES512` |

The app does not start if you list an HMAC algorithm that uses a shared secret, such as `HS256`, or `EdDSA`.

vaxcer fetches public keys from `jwks-uri` and caches them for 5 minutes. If the authorization server removes a key, vaxcer accepts tokens signed with that key until the cache expires. When a token is signed with a key that is not in the cache, vaxcer fetches the keys again, at most twice in 30 seconds.

## Form login {#form-login}

Turn on form login to let browser users sign in with a user name and a password. Your app supplies the login page and the user lookup. vaxcer checks the password, keeps the user in the session, and applies the access policies.

Form login requires [HTTP sessions](#sessions) and [CSRF protection](#csrf). The app does not start if one of them is off.

```toml
[vaxcer.session]
enabled = true

[vaxcer.csrf]
enabled = true

[vaxcer.form-login]
enabled = true
login-page = "/login"
default-target = "/admin"

[[vaxcer.form-login.routes]]
method = "GET"
path = "/admin"
access = "REQUIRE"
roles = ["admin"]
```

The login page and the sign-in and sign-out paths need no rule. Give every other route an [access policy](#route-access-policies) in `vaxcer.form-login.routes` or with `@AccessPolicy`. For local development without HTTPS, turn off [`secure` for the session cookie](#timeouts-and-cookies).

### Look up users

Register a `UserDetailsService` Vaxel. Return `null` if the user does not exist or must not sign in, for example because the account is locked.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.data.DatabaseClient
import org.vaxcer.security.SecurityPrincipal
import org.vaxcer.security.UserDetails
import org.vaxcer.security.UserDetailsService

data class Account(val id: Long, val passwordHash: String, val role: String)

@Component
class AccountUsers(private val db: DatabaseClient) : UserDetailsService {
    override suspend fun findByUsername(username: String): UserDetails? {
        val account = db.sql("select id, password_hash, role from accounts where username = :username and active = true")
            .bind("username", username).mapTo<Account>().oneOrNull() ?: return null
        val principal = SecurityPrincipal(account.id.toString(), scopes = emptySet(), roles = setOf(account.role))
        return UserDetails(principal, account.passwordHash)
    }
}
```

The session keeps the scopes and roles from the time of sign-in. If you change a user's roles or lock the account, sessions that are already signed in do not change. They stay valid until the user signs out or the session expires. By default, a session lasts at most 8 hours after it was created.

### Store password hashes

Store only password hashes. Inject `PasswordEncoder` to create a hash. Hashing uses the CPU for a long time, so run it in `blocking { }`.

```kotlin
import org.vaxcer.core.Service
import org.vaxcer.runtime.blocking
import org.vaxcer.security.PasswordEncoder

@Service
class Accounts(private val passwords: PasswordEncoder) {
    suspend fun hash(password: String): String = blocking { passwords.encode(password) }
}
```

The default `BCryptPasswordEncoder` uses bcrypt with cost 12. It also checks `$2a$`, `$2b$`, and `$2y$` hashes from other bcrypt libraries.

bcrypt reads only the first 72 bytes of a password. For a password longer than 72 bytes in UTF-8, `encode` throws `IllegalArgumentException` and sign-in fails. Check the length when a user sets a password.

To change the cost, register your own Vaxel. Users can still sign in with existing hashes.

```kotlin
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.security.BCryptPasswordEncoder
import org.vaxcer.security.PasswordEncoder

@Configuration
class PasswordConfig {
    @Vaxel
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder(cost = 13)
}
```

### Create the login page

The form sends `username`, `password`, and the CSRF token to `processing-path`. After a failed sign-in, vaxcer opens the login page with `?error`. This example builds the login page with an [HTML template](./templates).

```kotlin
import org.vaxcer.security.currentCsrfToken
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.RequestParam
import org.vaxcer.web.template.View

@Controller
class LoginPage {
    @GetMapping("/login")
    suspend fun login(@RequestParam error: String?): View =
        View("login", "csrfToken" to currentCsrfToken(), "failed" to (error != null))
}
```

```html
<!-- src/main/resources/templates/login.html (Thymeleaf) -->
<form method="post" action="/login">
  <p th:if="${failed}" role="alert">Check your user name and password.</p>
  <input type="hidden" name="_csrf" th:value="${csrfToken}">
  <label>User name <input name="username" autocomplete="username" required></label>
  <label>Password <input name="password" type="password" autocomplete="current-password" required></label>
  <button>Sign in</button>
</form>
```

To sign out, send a `POST` request with the CSRF token to `logout-path`. vaxcer deletes the session and opens the login page.

vaxcer does not limit failed sign-in attempts. To slow down password guessing, limit `POST` requests to the sign-in path with a [`RateLimitFilter`](./rate-limiting).

### Sign-in behavior

- If a browser opens a protected page without signing in, vaxcer redirects it to the login page. After sign-in, the browser returns to that page. vaxcer remembers only pages opened with `GET`.
- If the `Accept` header of the request does not contain `text/html` or rejects it with `q=0`, vaxcer returns `401` without a redirect.
- After sign-in, vaxcer changes the session ID and discards the old CSRF token. A session ID that an attacker set before sign-in does not work.
- If a user submits a form after the session expired, the CSRF check returns `403` without a redirect to the login page. The same applies to a login page that was open for a long time.
- vaxcer computes a password hash even if the user does not exist. This makes it hard to find out from the response time which users exist.

| Key | Default | Description |
|---|---|---|
| `login-page` | `/login` | The path of your login page |
| `processing-path` | `/login` | The `POST` path that checks the user name and password |
| `logout-path` | `/logout` | The `POST` path that signs the user out |
| `default-target` | `/` | Where to go after sign-in if the user did not open a protected page first |
| `routes` | None | Access policies by method and path |

## Route access policies

JWT authentication and form login use rules in the same format. Put JWT rules in `vaxcer.security.routes` and form login rules in `vaxcer.form-login.routes`. **vaxcer denies access to a route that has no policy.**

| `access` | Requirement |
|---|---|
| `PUBLIC` | Allows access without reading credentials |
| `AUTHENTICATED` | Requires a valid token or a signed-in session |
| `REQUIRE` | The authenticated user must have all values in `scopes` and `roles` |

In `path`, write the full template that is registered with the router, including the names of path variables. For example, a rule for `/orders/{orderId}` does not apply to the route `/orders/{id}`. When a `GET` route responds to a `HEAD` request, the `GET` rule applies.

`REQUIRE` needs at least one scope or role. `PUBLIC` and `AUTHENTICATED` cannot have either. The app does not start if a rule breaks these conditions or if two rules have the same method and path.

### Set access policies on controllers {#access-policy}

To keep policies in the controller code, use `@AccessPolicy`. On a function, it applies to that handler. On a class, it applies to every handler in the class.

```kotlin
import org.vaxcer.security.AccessMode
import org.vaxcer.security.AccessPolicy
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.PathVariable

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

`GET /orders/{id}` uses the `REQUIRE` policy of the function, and `GET /orders` uses the `AUTHENTICATED` policy of the class.

vaxcer selects one policy in this order. It does not combine the conditions of several policies.

1. The configured rule with the same method and path
2. The `@AccessPolicy` of the function
3. The `@AccessPolicy` of the class

**If a configured rule is `PUBLIC`, anyone can call the route, even if its annotation is `REQUIRE`.** Lambda routes cannot have annotations, so put their rules in the configuration file.

### Paths that need a policy

Routes that the framework registers also need a configured rule. These are the [health check](./health#with-the-security-module), [metrics](./metrics), [OpenAPI document](./openapi), and [GraphQL](./graphql) paths.

The following responses do not go through route policies.

- [Static files](./static-files). Serve files that need protection from a route.
- Responses that a `WebFilter` in your app sends before routing
- Preflight responses from the CORS filter

### Read the authenticated user

In a handler for an `AUTHENTICATED` or `REQUIRE` route, call `currentPrincipalOrNull()` to read the user identifier, scopes, and roles.

```kotlin
@GetMapping("/me")
suspend fun me(): String = checkNotNull(currentPrincipalOrNull()).subject
```

On a `PUBLIC` route, it returns `null` even if the client sent a token or has signed in.

## HTTP sessions {#sessions}

Turn on HTTP sessions to keep values for a browser between requests. vaxcer keeps the values on the server and sends the browser only a random session ID in a cookie.

```toml
[vaxcer.session]
enabled = true
```

Call `currentSession()` in a handler to read and write the session. Values are strings. Encode objects before you store them.

```kotlin
@PostMapping("/cart")
suspend fun add(@RequestParam item: String): String {
    val session = currentSession()
    session["cart"] = listOfNotNull(session["cart"], item).joinToString(",")
    return "added"
}

@GetMapping("/cart")
suspend fun cart(): String = currentSessionOrNull()?.get("cart").orEmpty()
```

| Function | Result |
|---|---|
| `currentSession()` | Returns the session of the request. Creates a session if the request has none. |
| `currentSessionOrNull()` | Returns the session of the request, or `null` if the request has none. |
| `Session.rotateId()` | Gives the session a new ID and keeps its values. |
| `Session.invalidate()` | Deletes the session and its cookie. |

If you write your own sign-in code, call `rotateId()` after a successful sign-in and `invalidate()` at sign-out. Without `rotateId()`, an attacker who set a session ID before sign-in can use the session of the signed-in user (session fixation). Form login calls both functions for you.

### Save time and concurrent requests

vaxcer saves the session after the handler returns. A later change throws `IllegalStateException`. For a streaming response, change the session before you write the body.

vaxcer writes only the names that a request changed. When requests from one browser run at the same time, the results are as follows.

- Changes to different names are all kept.
- If two requests change the same name, the value of the request that finishes last is kept.
- If another request deleted the session first, vaxcer does not save the change and expires the cookie.

A response that used the session gets `Cache-Control: private`, and vaxcer removes `public`. This keeps a shared cache from sending one user's response to another user. If the handler set `no-store` or `private`, vaxcer does not change the header.

### Timeouts and cookies

| Key | Default | Description |
|---|---|---|
| `idle-timeout` | `30m` | The session expires when no request uses it for this time. |
| `absolute-timeout` | `8h` | The session expires this long after it was created, even when requests keep using it. |
| `cookie-name` | `VAXCER_SESSION` | The name of the session cookie |
| `secure` | `true` | Sends the cookie only over HTTPS. Some browsers ignore a secure cookie from `http://localhost`. Set `false` only for local development without HTTPS. |
| `http-only` | `true` | Prevents scripts in the page from reading the cookie |
| `same-site` | `LAX` | `STRICT`, `LAX`, or `NONE`. `NONE` requires `secure = true`. |
| `path` | `/` | The cookie path |
| `domain` | None | The cookie domain. Without a value, only the host that set the cookie gets it. |

### Share sessions across instances

By default, `InMemorySessionStore` keeps sessions in the memory of the process. Sessions are lost when the app restarts, and other instances behind a load balancer cannot read them.

To share sessions, add [`vaxcer-data-redis`](./redis) and register a `RedisSessionStore` Vaxel.

```kotlin
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.data.redis.Redis
import org.vaxcer.security.RedisSessionStore
import org.vaxcer.security.SessionStore

@Configuration
class SessionConfig {
    @Vaxel
    fun sessionStore(redis: Redis): SessionStore = RedisSessionStore(redis)
}
```

Each session is one Redis hash key that starts with `vaxcer:session:` and has a time to live. To use another storage, implement `SessionStore`. Its `update` must check that the session exists and apply the change in one atomic step.

## CSRF protection {#csrf}

Turn on CSRF protection if you authenticate users with cookies. A browser can attach the cookies of your site to a request that a page on another site sends. A malicious page uses this to send requests that change state without the signed-in user knowing. An API that authenticates only with the `Authorization: Bearer` header does not need CSRF protection, because the browser does not send that header automatically.

```toml
[vaxcer.session]
enabled = true

[vaxcer.csrf]
enabled = true
```

With CSRF protection on, every request except `GET`, `HEAD`, `OPTIONS`, `TRACE`, and `QUERY` needs a valid token. If the token is missing or wrong, vaxcer returns `403`. Do not change state in a `GET` handler.

Call `currentCsrfToken()` in a handler and put the token into the page. The function creates a token if there is none. The client sends the token in the `X-CSRF-Token` header or the `_csrf` form field.

```kotlin
@GetMapping("/profile")
suspend fun profile(): View = View("profile", "csrfToken" to currentCsrfToken())
```

```html
<!-- src/main/resources/templates/profile.html (Thymeleaf) -->
<form method="post" action="/profile">
  <input type="hidden" name="_csrf" th:value="${csrfToken}">
  <button>Save</button>
</form>
```

A WebSocket upgrade is a `GET` request, so the filter does not check its token or origin. For a WebSocket that authenticates with cookies, [check the origin yourself](./websocket).

### Token stores

| `token-store` | Behavior |
|---|---|
| `SESSION` | Keeps the token in the session and compares it with the token of the request (synchronizer token pattern). Requires `vaxcer.session.enabled = true`. |
| `COOKIE` | Sends the token in the `XSRF-TOKEN` cookie when a handler calls `currentCsrfToken()`. Checks that the token in the request header or form field is equal to the cookie value (double-submit cookie pattern). Needs no session. |

With `COOKIE`, a script in the page reads the token from the cookie and sends it in the header. For this reason, the cookie is not `HttpOnly`. If a subdomain can set a cookie with the same name, use `SESSION`.

### Origin check and ignored paths

When `check-origin` is on, the filter checks the origin of the request before it compares tokens. A request that passes the origin check still needs a valid token.

1. If `Origin` is in `trusted-origins`, the request passes.
2. If `Sec-Fetch-Site` is present, the request passes only when the value is `same-origin` or `none`.
3. If `Sec-Fetch-Site` is absent and `Origin` is present, the request passes only when the scheme, host, and port of `Origin` are equal to those of the request (`request.scheme` and `request.host`).
4. If both headers are absent, the request passes.

If a proxy terminates TLS or changes `Host`, turn on [forwarded header handling](./server#behind-a-reverse-proxy) or add the public address to `trusted-origins`.

Put paths that do not need a CSRF check in `ignored-paths`, for example webhooks that verify their own signature. The filter checks neither the token nor the origin on these paths.

```toml
[vaxcer.csrf]
enabled = true
ignored-paths = ["/webhooks/**", "/hooks/*/events"]
```

`*` matches one path segment. `**` is allowed only at the end and matches the rest of the path. `/webhooks/**` also ignores `/webhooks`. Do not ignore the sign-in and sign-out paths of form login. If you do, both requests fail with `500`.

| Key | Default | Description |
|---|---|---|
| `token-store` | `SESSION` | `SESSION` or `COOKIE` |
| `header-name` | `X-CSRF-Token` | The request header that carries the token |
| `form-field` | `_csrf` | The form field that carries the token when the header is absent |
| `cookie-name` | `XSRF-TOKEN` | The cookie name for `COOKIE` |
| `secure` | `true` | Sends the `COOKIE` cookie only over HTTPS. |
| `same-site` | `LAX` | The `SameSite` value of the `COOKIE` cookie |
| `check-origin` | `true` | Rejects requests from another origin. |
| `trusted-origins` | None | Origins that pass the origin check, for example `https://admin.example.com` |
| `ignored-paths` | None | Paths that the filter does not check |

## Register security features in the builder {#builder}

The lightweight `vaxcer { }` builder does not register security features from the configuration file. Add the policy and the filters you need in code.

| Feature | Code to add |
|---|---|
| JWT access tokens | `routeAccess = JwtRouteAccess(properties)` |
| HTTP sessions | `filter(SessionFilter(SessionProperties(), InMemorySessionStore()))` |
| CSRF protection | `filter(CsrfFilter(CsrfProperties()))`. For `SESSION`, also add a `SessionFilter`. |

For form login, set `routeAccess`, add both filters, and register the sign-in and sign-out routes in the last `routes { }` block. In this example, `properties` is a `FormLoginProperties` and `users` is a `UserDetailsService`. `loginPage()` is your function that builds the login page.

```kotlin
val policy = FormLoginRouteAccess(properties, users)

vaxcer {
    routeAccess = policy
    filter(SessionFilter(SessionProperties(), InMemorySessionStore()))
    filter(CsrfFilter(CsrfProperties()))
    routes { get("/login") { loginPage() } }
    // Keep this block last so that it checks the policies of every route.
    routes {
        policy.register(this)
        policy.afterRoutesRegistered()
    }
}
```

## Error responses

| Status | Cause |
|---|---|
| `401` | With JWT authentication, the token is missing or invalid. Or vaxcer cannot check the token because it reached the limit of two public key fetches in 30 seconds. Valid tokens are rejected too in that case. The response includes the `WWW-Authenticate: Bearer` header. |
| `401` | With form login, a client that does not accept HTML has not signed in. |
| `403` | The authenticated user lacks a required scope or role, or the route has no access policy. |
| `403` | The CSRF token is missing or invalid, or the request comes from another origin. |
| `503` | vaxcer cannot fetch the public keys from the JWKS address. If the outage continues past the fetch limit, the status changes to `401`. |

The `403` of the CSRF check and the `503` of a failed public key fetch are handled as exceptions, so the [`problem-details` setting](./errors#problem-details) and [`@ControllerAdvice`](./errors#exceptionhandler) apply to them. They do not apply to the `401` and `403` responses of token authentication and form login.
