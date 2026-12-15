---
description: JWT 액세스 토큰, 라우트별 접근 정책, 컨트롤러 어노테이션 정책
---

# 인증과 인가

외부 인증 서버가 발급한 액세스 토큰으로 API를 보호하려면 `vaxcer-security`를 추가하세요.

인증·인가는 기본으로 꺼져 있습니다. 활성화 설정과 라우트 규칙을 함께 `vaxcer.security` 아래에 두세요.

```kotlin
implementation("io.github.vaxcer:vaxcer-security:1.5.0")
```

## 라우트별 접근 정책

`runVaxcer<App>()`으로 시작하는 앱은 `vaxcer.security.enabled`로 인증·인가를 켜세요. 경량 `vaxcer { }` 빌더에서는 `routeAccess = JwtRouteAccess(properties)`를 직접 지정하세요.

클라이언트는 HTTPS 요청의 `Authorization: Bearer <access-token>` 헤더로 토큰을 보냅니다. Vaxcer에서 [HTTPS를 켜거나](./server#https) 앞단 프록시에서 TLS를 종료하세요.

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

| 접근 정책 | 예제 경로 | 허용 조건 |
|---|---|---|
| `PUBLIC` | `/health` | 토큰을 읽지 않고 허용 |
| `AUTHENTICATED` | `/me` | 유효한 토큰 필요 |
| `REQUIRE` | `/orders/{id}` | 유효한 토큰에 지정한 scope와 role이 모두 있어야 함 |

scope는 토큰의 `scope` 문자열을 공백으로 나눠 읽습니다. role은 `roles-claim`으로 지정한 최상위 클레임의 문자열 배열에서 읽습니다.

정책의 경로는 라우터에 등록한 템플릿과 일치해야 합니다. 어노테이션 컨트롤러와 람다 라우트에 같은 규칙이 적용됩니다. 등록된 라우트를 정책에서 생략하면 접근을 거부합니다. GET 라우트가 HEAD 요청을 처리하면 해당 GET 규칙을 따릅니다.

CORS 필터는 라우팅 전에 사전 요청에 응답합니다. 요청을 직접 끝내는 애플리케이션 필터도 라우트 정책보다 먼저 실행됩니다. 보호할 기능은 라우트에 등록하세요. 메트릭을 켰다면 수집 경로에도 요청 메서드와 접근 정책을 지정하세요. [헬스 체크](./health#보안-모듈과-함께-쓰기) 경로와 [OpenAPI 문서](./openapi) 경로도 마찬가지입니다. [정적 파일](./static-files)은 라우트가 아니므로 접근 정책을 거치지 않습니다.

## 컨트롤러에 접근 정책 지정하기 {#access-policy}

설정 파일 대신 컨트롤러 코드에 정책을 두려면 `@AccessPolicy`를 붙이세요. 함수에 붙이면 그 핸들러에 적용합니다. 클래스에 붙이면 클래스의 모든 핸들러에 적용합니다.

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

이 예제에서 `GET /orders/{id}`는 함수의 `REQUIRE` 정책을 따르고, `GET /orders`는 클래스의 `AUTHENTICATED` 정책을 따릅니다.

정책은 다음 순서로 하나만 고릅니다. 둘 이상을 합쳐서 검사하지 않습니다.

1. `vaxcer.security.routes`에서 같은 메서드와 경로를 지정한 규칙
2. 함수의 `@AccessPolicy`
3. 클래스의 `@AccessPolicy`

셋 다 없으면 접근을 거부합니다. 어노테이션에도 설정 파일의 규칙과 같은 제약이 있습니다. 예를 들어 `REQUIRE`에 scope와 role이 모두 없으면 앱이 시작되지 않습니다. 람다 라우트에는 어노테이션을 붙일 수 없으므로 설정 파일에 규칙을 두세요.

## 토큰 검증과 사용자 정보

`JwtRouteAccess`는 Nimbus JOSE + JWT로 서명, 토큰 유형(`at+jwt`, `application/at+jwt`), 발급자, 대상 API, 사용자 식별자(`sub`), 만료 시각을 검증합니다. `nbf`가 있으면 사용 시작 시각도 검사합니다. 허용하는 시계 오차는 60초입니다.

기본으로 RS256 서명만 허용합니다. 인증 서버가 다른 알고리즘으로 서명하면 `algorithms`에 지정하세요. 지정하지 않은 알고리즘의 토큰은 거부합니다.

```toml
[vaxcer.security]
algorithms = ["ES256"]
```

| 키 유형 | 알고리즘 |
|---|---|
| RSA | `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512` |
| EC | `ES256`, `ES384`, `ES512` |

JWKS에는 지정한 알고리즘에 맞는 유형의 공개 키가 있어야 합니다. 공유 비밀 키를 쓰는 HMAC 알고리즘(`HS256` 등)과 `EdDSA`는 지정할 수 없습니다.

공개 키는 설정한 HTTPS JWKS 주소에서 받아 캐시합니다. 키가 바뀌면 조회 횟수를 제한해 다시 가져옵니다. 키 조회는 이벤트 루프 밖에서 실행합니다.

핸들러는 `io.vaxcer.security.currentPrincipalOrNull`로 인증된 사용자 정보를 읽습니다.

```kotlin
@GetMapping("/me")
suspend fun me(): String = checkNotNull(currentPrincipalOrNull()).subject
```

## 오류 응답

| 상태 코드 | 조건 |
|---|---|
| `401` | 토큰이 없거나 유효하지 않습니다. 응답에 `WWW-Authenticate: Bearer` 헤더가 포함됩니다. |
| `403` | 토큰은 유효하지만 라우트에 필요한 권한이 없습니다. |
| `503` | 공개 키 서버에서 키를 가져올 수 없습니다. |
