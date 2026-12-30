---
description: JWT 액세스 토큰, 폼 로그인, 라우트별 접근 정책, HTTP 세션, CSRF 보호 설정
---

# 인증과 인가

인증한 사용자만 라우트를 호출하게 하려면 `vaxcer-security`를 추가하세요.

```kotlin
implementation("org.vaxcer:vaxcer-security:1.5.0")
```

클라이언트에 맞는 인증 방식을 고르세요.

| 클라이언트 | 사용할 기능 |
|---|---|
| 외부 인증 서버가 발급한 토큰을 보내는 API 클라이언트 | [JWT 액세스 토큰](#jwt) |
| 사용자 이름과 비밀번호로 로그인하는 브라우저 | [폼 로그인](#form-login) |
| 앱에 직접 구현한 로그인을 쓰는 브라우저 | [HTTP 세션](#sessions)과 [CSRF 보호](#csrf) |

네 기능은 모두 기본으로 꺼져 있습니다. **`vaxcer.security.enabled`와 `vaxcer.form-login.enabled`가 모두 꺼져 있고 `RouteAccess`도 직접 등록하지 않았으면, `@AccessPolicy`를 붙인 라우트도 인증 없이 호출할 수 있습니다.**

두 설정을 함께 켜면 앱이 시작되지 않습니다. 두 방식을 함께 쓰려면 두 설정을 모두 끄고 `RouteAccess`를 구현한 Vaxel을 등록하세요. 토큰 검증과 로그인·로그아웃 라우트 등록도 이 구현에서 처리해야 합니다.

예제에 나오는 보안 타입과 함수는 `org.vaxcer.security` 패키지에 있습니다. `runVaxcer` 대신 `vaxcer { }` 빌더로 앱을 시작한다면 [빌더에서 보안 기능 등록하기](#builder)를 참고하세요.

## JWT 액세스 토큰 {#jwt}

인증 서버의 정보와 라우트별 규칙을 `vaxcer.security`에 지정하세요.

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

클라이언트는 `Authorization: Bearer <access-token>` 헤더로 토큰을 보냅니다. 토큰이 노출되지 않도록 [vaxcer에서 HTTPS를 켜거나](./server#https) 앞단 프록시에서 TLS를 종료하세요.

이 설정에서 `/health`는 토큰 없이 응답합니다. `/me`는 유효한 토큰이 없으면 `401`을 반환합니다. `/orders/{id}`는 토큰에 `orders.read` 스코프와 `operator` 역할이 모두 있어야 응답하고, 하나라도 없으면 `403`을 반환합니다. 다른 규칙이 필요하면 [라우트별 접근 정책](#라우트별-접근-정책)을 참고하세요.

### 토큰 검증과 사용자 정보

vaxcer는 서명과 다음 값을 확인합니다. 조건에 맞지 않는 토큰은 `401`로 거부합니다.

| 값 | 조건 |
|---|---|
| `typ` 헤더 | `at+jwt` 또는 `application/at+jwt`. `JWT`이거나 값이 없으면 거부합니다. |
| `alg` 헤더 | `algorithms`에 지정한 알고리즘 |
| `iss` | `issuer`와 같은 값 |
| `aud` | `audience`를 포함 |
| `sub` | 공백이 아닌 값 |
| `exp`, `nbf` | `exp`는 필수, `nbf`는 있을 때만 검사. 허용하는 시계 오차는 60초 |
| `scope` | 선택. 공백으로 구분한 문자열. 배열이면 거부합니다. |
| `roles-claim`으로 지정한 클레임 | 선택. 최상위에 있는 문자열 배열. 다른 형식이면 거부합니다. |

기본으로 RS256 서명만 허용합니다. 인증 서버가 다른 알고리즘으로 서명하면 `[vaxcer.security]`에 `algorithms`를 추가하세요.

```toml
algorithms = ["ES256"]
```

| 키 유형 | 알고리즘 |
|---|---|
| RSA | `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512` |
| EC | `ES256`, `ES384`, `ES512` |

`HS256`처럼 공유 비밀 키를 쓰는 HMAC 알고리즘이나 `EdDSA`를 지정하면 앱이 시작되지 않습니다.

공개 키는 `jwks-uri`에서 받아 5분 동안 캐시합니다. 인증 서버에서 키를 제거해도 캐시가 만료될 때까지 그 키로 서명한 토큰을 받아들입니다. 캐시에 없는 키로 서명한 토큰을 받으면 키를 다시 가져옵니다. 이때 30초에 두 번까지만 조회합니다.

## 폼 로그인 {#form-login}

브라우저 사용자가 이름과 비밀번호로 로그인하게 하려면 폼 로그인을 켜세요. 로그인 페이지와 사용자 조회는 앱에서 구현합니다. vaxcer는 비밀번호를 확인하고, 사용자를 세션에 저장하고, 접근 정책을 적용합니다.

폼 로그인에는 [HTTP 세션](#sessions)과 [CSRF 보호](#csrf)가 필요합니다. 둘 중 하나라도 꺼져 있으면 앱이 시작되지 않습니다.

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

로그인 페이지와 로그인·로그아웃 경로에는 규칙이 필요 없습니다. 다른 라우트에는 `vaxcer.form-login.routes`나 `@AccessPolicy`로 [접근 정책](#라우트별-접근-정책)을 지정하세요. HTTPS 없이 로컬에서 개발한다면 [세션 쿠키의 `secure`](#만료-시간과-쿠키)를 끄세요.

### 사용자 조회

`UserDetailsService` Vaxel을 등록하세요. 사용자가 없거나 계정이 잠겨 로그인하면 안 될 때는 `null`을 반환하세요.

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

세션은 로그인할 때의 스코프와 역할을 유지합니다. 역할을 바꾸거나 계정을 잠가도 이미 로그인한 세션에는 적용되지 않습니다. 그 세션은 사용자가 로그아웃하거나 세션이 만료될 때까지 유지됩니다. 기본 설정에서 세션은 생성 후 최대 8시간 유지됩니다.

### 비밀번호 해시 저장하기

비밀번호는 해시만 저장하세요. `PasswordEncoder`를 주입받아 해시를 만들 수 있습니다. 해시 계산은 CPU를 오래 사용하므로 `blocking { }` 안에서 실행하세요.

```kotlin
import org.vaxcer.core.Service
import org.vaxcer.runtime.blocking
import org.vaxcer.security.PasswordEncoder

@Service
class Accounts(private val passwords: PasswordEncoder) {
    suspend fun hash(password: String): String = blocking { passwords.encode(password) }
}
```

기본 `BCryptPasswordEncoder`는 비용 12의 bcrypt를 사용합니다. 다른 bcrypt 라이브러리가 만든 `$2a$`, `$2b$`, `$2y$` 해시도 확인합니다.

bcrypt는 비밀번호의 처음 72바이트만 사용합니다. UTF-8로 72바이트를 넘는 비밀번호를 `encode`에 넘기면 `IllegalArgumentException`이 발생하고, 로그인은 실패합니다. 사용자가 비밀번호를 설정할 때 길이를 확인하세요.

비용을 바꾸려면 Vaxel을 직접 등록하세요. 기존 해시로도 계속 로그인할 수 있습니다.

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

### 로그인 페이지 만들기

폼은 `username`, `password`와 CSRF 토큰을 `processing-path`로 보냅니다. 로그인에 실패하면 vaxcer가 로그인 페이지를 `?error`와 함께 엽니다. 다음 예제는 [HTML 템플릿](./templates)으로 로그인 페이지를 만듭니다.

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

로그아웃하려면 CSRF 토큰을 담아 `logout-path`로 `POST` 요청을 보내세요. vaxcer가 세션을 삭제하고 로그인 페이지를 엽니다.

로그인 실패 횟수는 제한하지 않습니다. 비밀번호 대입 공격을 막으려면 [`RateLimitFilter`](./rate-limiting)로 로그인 경로의 `POST` 요청 횟수를 제한하세요.

### 로그인 동작

- 로그인하지 않은 브라우저가 보호된 페이지를 열면 로그인 페이지로 이동합니다. 로그인하면 원래 페이지로 돌아갑니다. `GET`으로 연 페이지의 주소만 기억합니다.
- 요청의 `Accept` 헤더에 `text/html`이 없거나 `q=0`으로 거부하면 이동하지 않고 `401`을 반환합니다.
- 로그인하면 세션 ID를 바꾸고 기존 CSRF 토큰을 버립니다. 공격자가 로그인 전에 심어 둔 세션 ID는 쓸 수 없습니다.
- 세션이 만료된 뒤 폼을 제출하면 로그인 페이지로 이동하지 않고 CSRF 검사에서 `403`을 반환합니다. 오래 열어 둔 로그인 페이지에서도 같습니다.
- 사용자가 없어도 비밀번호 해시를 계산합니다. 응답 시간으로 가입 여부를 알아내기 어렵게 하기 위해서입니다.

| 키 | 기본값 | 설명 |
|---|---|---|
| `login-page` | `/login` | 앱이 제공하는 로그인 페이지 경로 |
| `processing-path` | `/login` | 사용자 이름과 비밀번호를 확인하는 `POST` 경로 |
| `logout-path` | `/logout` | 로그아웃하는 `POST` 경로 |
| `default-target` | `/` | 보호된 페이지를 거치지 않고 로그인했을 때 이동할 경로 |
| `routes` | 없음 | 메서드와 경로별 접근 정책 |

## 라우트별 접근 정책

JWT 인증과 폼 로그인은 같은 형식의 규칙을 사용합니다. JWT 규칙은 `vaxcer.security.routes`에, 폼 로그인 규칙은 `vaxcer.form-login.routes`에 두세요. **규칙이 없는 라우트는 접근을 거부합니다.**

| `access` | 허용 조건 |
|---|---|
| `PUBLIC` | 인증 정보를 읽지 않고 허용 |
| `AUTHENTICATED` | 유효한 토큰이나 로그인한 세션 필요 |
| `REQUIRE` | 인증한 사용자에게 `scopes`와 `roles`의 값이 모두 있어야 함 |

`path`에는 라우터에 등록한 전체 템플릿을 경로 변수 이름까지 똑같이 쓰세요. 예를 들어 `/orders/{id}` 라우트에는 `/orders/{orderId}` 규칙이 적용되지 않습니다. `GET` 라우트가 `HEAD` 요청에 응답할 때는 `GET` 규칙을 따릅니다.

`REQUIRE`에는 스코프나 역할을 하나 이상 지정해야 합니다. `PUBLIC`과 `AUTHENTICATED`에는 둘 다 지정할 수 없습니다. 이 조건을 어기거나 메서드와 경로가 같은 규칙을 두 번 쓰면 앱이 시작되지 않습니다.

### 컨트롤러에 접근 정책 지정하기 {#access-policy}

정책을 컨트롤러 코드에 두려면 `@AccessPolicy`를 붙이세요. 함수에 붙이면 그 핸들러에, 클래스에 붙이면 클래스의 모든 핸들러에 적용합니다.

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

`GET /orders/{id}`는 함수의 `REQUIRE` 정책을, `GET /orders`는 클래스의 `AUTHENTICATED` 정책을 따릅니다.

vaxcer는 다음 순서로 정책을 하나만 고릅니다. 여러 정책의 조건을 합치지 않습니다.

1. 설정 파일에서 메서드와 경로가 같은 규칙
2. 함수의 `@AccessPolicy`
3. 클래스의 `@AccessPolicy`

**설정 파일에 `PUBLIC` 규칙이 있으면 어노테이션이 `REQUIRE`여도 인증 없이 호출할 수 있습니다.** 람다 라우트에는 어노테이션을 붙일 수 없으므로 설정 파일에 규칙을 두세요.

### 정책이 필요한 경로

프레임워크가 등록하는 라우트에도 설정 파일의 규칙이 필요합니다. [헬스 체크](./health#보안-모듈과-함께-쓰기), [메트릭](./metrics), [OpenAPI 문서](./openapi), [GraphQL](./graphql) 경로가 여기에 해당합니다.

다음 응답은 라우트 정책을 거치지 않습니다.

- [정적 파일](./static-files). 보호할 파일은 라우트에서 제공하세요.
- 앱에 등록한 `WebFilter`가 라우팅 전에 직접 보낸 응답
- CORS 필터가 보낸 사전 요청 응답

### 인증한 사용자 읽기

`AUTHENTICATED`와 `REQUIRE` 라우트의 핸들러에서 `currentPrincipalOrNull()`을 호출하면 사용자 식별자, 스코프, 역할을 읽을 수 있습니다.

```kotlin
@GetMapping("/me")
suspend fun me(): String = checkNotNull(currentPrincipalOrNull()).subject
```

`PUBLIC` 라우트에서는 클라이언트가 토큰을 보내거나 로그인했더라도 `null`을 반환합니다.

## HTTP 세션 {#sessions}

브라우저별 값을 요청 사이에 유지하려면 HTTP 세션을 켜세요. 값은 서버에 저장하고, 브라우저에는 무작위 세션 ID만 쿠키로 보냅니다.

```toml
[vaxcer.session]
enabled = true
```

핸들러에서 `currentSession()`을 호출해 세션을 읽고 쓰세요. 값은 문자열입니다. 객체는 문자열로 변환해서 저장하세요.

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

| 함수 | 결과 |
|---|---|
| `currentSession()` | 요청의 세션을 반환합니다. 세션이 없으면 새로 만듭니다. |
| `currentSessionOrNull()` | 요청의 세션을 반환합니다. 세션이 없으면 `null`을 반환합니다. |
| `Session.rotateId()` | 값은 유지하고 세션 ID만 새로 발급합니다. |
| `Session.invalidate()` | 세션과 쿠키를 삭제합니다. |

로그인을 직접 구현한다면 로그인에 성공했을 때 `rotateId()`를, 로그아웃할 때 `invalidate()`를 호출하세요. `rotateId()`를 호출하지 않으면 공격자가 로그인 전에 심어 둔 세션 ID로 로그인한 사용자의 세션을 쓸 수 있습니다(세션 고정 공격). 폼 로그인은 두 함수를 자동으로 호출합니다.

### 세션 저장 시점과 동시 요청

vaxcer는 핸들러가 반환된 뒤 세션을 저장합니다. 그 후에 세션을 변경하면 `IllegalStateException`이 발생합니다. 스트리밍 응답이라면 본문을 쓰기 전에 변경하세요.

저장소에는 요청이 변경한 이름만 씁니다. 같은 브라우저의 요청이 동시에 실행되면 결과는 다음과 같습니다.

- 서로 다른 이름을 변경하면 모두 남습니다.
- 같은 이름을 변경하면 나중에 끝난 요청의 값이 남습니다.
- 다른 요청이 먼저 세션을 삭제하면 변경을 저장하지 않고 쿠키를 만료시킵니다.

세션을 사용한 응답에는 `Cache-Control: private`를 붙이고 `public`을 제거합니다. 공유 캐시가 한 사용자의 응답을 다른 사용자에게 보내지 않게 하기 위해서입니다. 핸들러가 `no-store`나 `private`를 지정했다면 헤더를 바꾸지 않습니다.

### 만료 시간과 쿠키

| 키 | 기본값 | 설명 |
|---|---|---|
| `idle-timeout` | `30m` | 이 시간 동안 세션을 사용하는 요청이 없으면 세션이 만료됩니다. |
| `absolute-timeout` | `8h` | 요청이 계속 세션을 사용해도 생성 후 이 시간이 지나면 세션이 만료됩니다. |
| `cookie-name` | `VAXCER_SESSION` | 세션 쿠키 이름 |
| `secure` | `true` | HTTPS로만 쿠키를 보냅니다. 일부 브라우저는 `http://localhost`에서 받은 secure 쿠키를 저장하지 않습니다. HTTPS 없이 로컬에서 개발할 때만 `false`로 설정하세요. |
| `http-only` | `true` | 페이지의 스크립트가 쿠키를 읽지 못하게 합니다. |
| `same-site` | `LAX` | `STRICT`, `LAX`, `NONE` 중 하나입니다. `NONE`은 `secure = true`가 필요합니다. |
| `path` | `/` | 쿠키 경로 |
| `domain` | 없음 | 쿠키 도메인. 지정하지 않으면 쿠키를 설정한 호스트만 쿠키를 받습니다. |

### 여러 인스턴스에서 세션 공유하기

기본 저장소인 `InMemorySessionStore`는 프로세스 메모리에 세션을 저장합니다. 앱을 재시작하면 세션이 사라지고, 로드 밸런서 뒤의 다른 인스턴스는 세션을 읽을 수 없습니다.

세션을 공유하려면 [`vaxcer-data-redis`](./redis)를 추가하고 `RedisSessionStore`를 Vaxel로 등록하세요.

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

세션마다 `vaxcer:session:`으로 시작하는 Redis 해시 키를 하나 만들고 만료 시간을 설정합니다. 다른 저장소를 쓰려면 `SessionStore`를 구현하세요. `update`는 세션이 있는지 확인하는 작업과 변경하는 작업을 원자적으로 실행해야 합니다.

## CSRF 보호 {#csrf}

쿠키로 사용자를 인증한다면 CSRF 보호를 켜세요. 브라우저는 다른 사이트의 페이지가 보낸 요청에도 우리 사이트의 쿠키를 붙일 수 있습니다. 악성 페이지는 이 점을 이용해 로그인한 사용자 몰래 상태를 바꾸는 요청을 보냅니다. `Authorization: Bearer` 헤더로만 인증하는 API에는 CSRF 보호가 필요 없습니다. 브라우저가 이 헤더를 자동으로 보내지 않기 때문입니다.

```toml
[vaxcer.session]
enabled = true

[vaxcer.csrf]
enabled = true
```

CSRF 보호를 켜면 `GET`, `HEAD`, `OPTIONS`, `TRACE`, `QUERY`가 아닌 요청에는 올바른 토큰이 있어야 합니다. 토큰이 없거나 틀리면 `403`을 반환합니다. 상태를 바꾸는 작업을 `GET` 핸들러에 두지 마세요.

핸들러에서 `currentCsrfToken()`으로 토큰을 받아 페이지에 넣으세요. 토큰이 없으면 이 함수가 새로 만듭니다. 클라이언트는 토큰을 `X-CSRF-Token` 헤더나 `_csrf` 폼 필드로 보냅니다.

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

WebSocket 업그레이드는 `GET` 요청이므로 토큰과 출처를 검사하지 않습니다. 쿠키로 인증하는 WebSocket은 [출처를 직접 확인](./websocket)하세요.

### 토큰 저장 방식

| `token-store` | 동작 |
|---|---|
| `SESSION` | 토큰을 세션에 저장하고 요청의 토큰과 비교합니다(synchronizer token pattern). `vaxcer.session.enabled = true`가 필요합니다. |
| `COOKIE` | 핸들러가 `currentCsrfToken()`을 호출하면 토큰을 `XSRF-TOKEN` 쿠키로 보냅니다. 요청 헤더나 폼 필드의 토큰이 쿠키 값과 같은지 비교합니다(double-submit cookie pattern). 세션이 필요 없습니다. |

`COOKIE` 방식에서는 페이지의 스크립트가 쿠키에서 토큰을 읽어 헤더로 보냅니다. 그래서 이 쿠키에는 `HttpOnly`를 붙이지 않습니다. 하위 도메인이 같은 이름의 쿠키를 심을 수 있는 환경이면 `SESSION` 방식을 사용하세요.

### 출처 확인과 제외 경로

`check-origin`이 켜져 있으면 토큰을 비교하기 전에 요청의 출처를 확인합니다. 출처를 통과한 요청에도 올바른 토큰이 필요합니다.

1. `Origin`이 `trusted-origins`에 있으면 통과합니다.
2. `Sec-Fetch-Site`가 있으면 값이 `same-origin` 또는 `none`일 때만 통과합니다.
3. `Sec-Fetch-Site`가 없고 `Origin`이 있으면 `Origin`의 스킴, 호스트, 포트가 요청 주소(`request.scheme`과 `request.host`)와 모두 같을 때만 통과합니다.
4. 두 헤더가 모두 없으면 통과합니다.

프록시가 TLS를 종료하거나 `Host`를 바꾸면 [forwarded 헤더 처리](./server#리버스-프록시-뒤에서-실행하기)를 켜거나, 공개 주소를 `trusted-origins`에 추가하세요.

자체 서명으로 요청을 검증하는 웹훅처럼 CSRF 검사가 필요 없는 경로는 `ignored-paths`에 지정하세요. 이 경로에서는 토큰과 출처를 모두 검사하지 않습니다.

```toml
[vaxcer.csrf]
enabled = true
ignored-paths = ["/webhooks/**", "/hooks/*/events"]
```

`*`는 경로 세그먼트 하나와 일치합니다. `**`는 마지막에만 쓸 수 있으며 나머지 경로 전체와 일치합니다. `/webhooks/**`는 `/webhooks`도 제외합니다. 폼 로그인의 로그인·로그아웃 경로는 제외하지 마세요. 제외하면 두 요청이 `500`으로 실패합니다.

| 키 | 기본값 | 설명 |
|---|---|---|
| `token-store` | `SESSION` | `SESSION` 또는 `COOKIE` |
| `header-name` | `X-CSRF-Token` | 토큰을 담는 요청 헤더 |
| `form-field` | `_csrf` | 헤더가 없을 때 토큰을 담는 폼 필드 |
| `cookie-name` | `XSRF-TOKEN` | `COOKIE` 방식의 쿠키 이름 |
| `secure` | `true` | `COOKIE` 방식의 쿠키를 HTTPS로만 보냅니다. |
| `same-site` | `LAX` | `COOKIE` 방식의 쿠키에 붙일 `SameSite` 값 |
| `check-origin` | `true` | 다른 출처에서 온 요청을 거절합니다. |
| `trusted-origins` | 없음 | 출처 확인을 통과할 출처. 예: `https://admin.example.com` |
| `ignored-paths` | 없음 | 검사하지 않을 경로 |

## 빌더에서 보안 기능 등록하기 {#builder}

경량 `vaxcer { }` 빌더는 설정 파일을 보고 보안 기능을 등록하지 않습니다. 필요한 정책과 필터를 코드로 추가하세요.

| 기능 | 추가할 코드 |
|---|---|
| JWT 액세스 토큰 | `routeAccess = JwtRouteAccess(properties)` |
| HTTP 세션 | `filter(SessionFilter(SessionProperties(), InMemorySessionStore()))` |
| CSRF 보호 | `filter(CsrfFilter(CsrfProperties()))`. `SESSION` 방식이면 `SessionFilter`도 추가하세요. |

폼 로그인을 쓰려면 `routeAccess`와 두 필터를 지정하고, 마지막 `routes { }` 블록에서 로그인·로그아웃 라우트를 등록하세요. 다음 예제의 `properties`는 `FormLoginProperties`, `users`는 `UserDetailsService`입니다. `loginPage()`는 로그인 페이지를 만드는 앱의 함수입니다.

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

## 오류 응답

| 상태 코드 | 조건 |
|---|---|
| `401` | JWT 인증에서 토큰이 없거나 유효하지 않습니다. 또는 30초에 두 번인 공개 키 조회 한도를 넘어 토큰을 확인할 수 없습니다. 이때는 유효한 토큰도 거부됩니다. 응답에 `WWW-Authenticate: Bearer` 헤더가 포함됩니다. |
| `401` | 폼 로그인에서 HTML을 받지 않는 클라이언트가 로그인하지 않았습니다. |
| `403` | 인증한 사용자에게 필요한 스코프나 역할이 없습니다. 또는 라우트에 접근 정책이 없습니다. |
| `403` | CSRF 토큰이 없거나 맞지 않습니다. 또는 다른 출처에서 온 요청입니다. |
| `503` | JWKS 주소에서 공개 키를 가져올 수 없습니다. 장애가 이어져 조회 한도를 넘으면 `401`로 바뀝니다. |

CSRF 검사의 `403`과 공개 키 조회 실패의 `503`은 예외로 처리하므로 [`problem-details` 설정](./errors#problem-details)과 [`@ControllerAdvice`](./errors#exceptionhandler)가 적용됩니다. 토큰 인증과 폼 로그인이 보내는 `401`과 `403`에는 적용되지 않습니다.
