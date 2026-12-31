---
description: Vaxel의 suspend 함수로 GraphQL 쿼리, 뮤테이션, 구독을 제공하는 방법
---

# GraphQL API

Vaxel의 함수를 스키마 필드에 연결해 GraphQL API를 제공할 수 있습니다. 쿼리와 뮤테이션은 HTTP로, 구독은 같은 경로의 WebSocket으로 받습니다.

앱의 `build.gradle.kts`에 [KSP 플러그인](./ksp)을 적용하고 다음 의존성을 추가하세요. KSP는 필수입니다. 빌드할 때 리졸버 함수의 선언을 검사하고 앱이 시작할 때 사용할 리졸버 목록을 생성합니다.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer:1.5.0")
    implementation("com.graphql-java:graphql-java:26.2")
    runtimeOnly("org.jetbrains.kotlinx:kotlinx-coroutines-reactive:1.11.0")
    ksp("org.vaxcer:vaxcer-ksp:1.5.0")
}
```

`profile.toml`에서 GraphQL을 켜세요. 기본 경로는 `/graphql`입니다.

```toml
[vaxcer.graphql]
enabled = true
```

다음 스키마를 GraphQL 스키마 정의 언어(SDL)로 작성해 `src/main/resources/graphql/schema.graphqls`에 저장하세요.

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

루트 필드마다 Vaxel의 `suspend` 멤버 함수를 하나씩 만들고 어노테이션을 붙이세요. `GraphQlContext`에서 SDL 타입으로 변환한 인수와 요청을 읽습니다. 필드 이름과 Kotlin 함수 이름이 다르면 어노테이션에 `name`을 지정하세요.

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

- 리졸버의 파라미터는 생략하거나 `null`을 허용하지 않는 `GraphQlContext` 하나만 선언하세요.
- 구독 리졸버는 `Flow`를 반환합니다. `Flow`와 이벤트 타입은 `null`을 허용하지 않습니다.
- 루트 필드에 연결된 리졸버가 없으면 앱이 시작되지 않습니다. 오류 메시지에서 해당 필드를 확인하세요.
- 사용자 정의 스칼라, 인터페이스와 유니언의 타입 리졸버, 중첩 필드의 데이터 페처는 `GraphQlWiringCustomizer` Vaxel로 등록하세요.

## 쿼리 또는 뮤테이션 보내기

앱을 실행하고 `POST`로 쿼리를 보내세요.

```bash
curl http://localhost:8080/graphql \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/graphql-response+json' \
  --data '{"query":"{ greeting(name: \"Ada\") }"}'
```

다음과 같이 응답합니다.

```json
{"data":{"greeting":"Hello, Ada!"}}
```

쿼리는 `GET`으로도 보낼 수 있습니다. URL에 `query`를 인코딩해 넣고 필요하면 `operationName`, `variables`, `extensions`를 추가하세요. `variables`와 `extensions`는 JSON 객체입니다. 뮤테이션은 `POST`로 보내세요.

기본 응답 형식은 `application/graphql-response+json`입니다. 클라이언트가 `Accept`로 `application/json`을 요청하면 2xx 응답에만 `application/json`을 사용합니다.

| 상태 코드 | 상황 |
|---|---|
| 200 | 오류 없이 실행함 |
| 294 | 일부 필드가 실패해 `data`와 `errors`를 함께 반환함 |
| 400 | JSON이나 GraphQL 문법이 잘못됐거나 HTTP로 구독을 요청함 |
| 405 | `GET`으로 뮤테이션을 요청함. `Allow: POST` 헤더를 붙입니다 |
| 406 | `Accept`에 지원하는 형식이 없음 |
| 415 | `POST`의 `Content-Type`이 `application/json`이 아님 |
| 422 | 요청 필드의 형식이 잘못됐거나 `data`를 만들지 못함 |

상태 코드 규칙은 [GraphQL over HTTP 명세](https://http-spec.graphql.org/draft/)를 참고하세요.

## WebSocket으로 구독하기

1. `graphql-transport-ws` 서브프로토콜로 `ws://localhost:8080/graphql`에 연결하세요. 서브프로토콜을 생략하면 서버가 400으로 응답합니다.
2. `{"type":"connection_init"}`을 보내고 `connection_ack`를 기다리세요.
3. 다음 구독 메시지를 보내세요.

   ```json
   {"id":"count-1","type":"subscribe","payload":{"query":"subscription { count }"}}
   ```

서버는 각 값을 `next` 메시지로 보냅니다. `Flow`가 끝나면 `complete`를 보냅니다. 그 전에 수집을 취소하려면 `{"id":"count-1","type":"complete"}`을 보내세요.

## 접근 정책과 실행 제한 설정하기 {#settings}

설정한 경로의 `GET`과 `POST`에 [라우트 접근 정책](./security)이 적용됩니다. WebSocket 업그레이드에는 `GET` 정책이 적용됩니다. 인증 정보는 업그레이드 요청에 넣으세요. 서버는 `connection_init`의 `payload`로 인증하지 않습니다.

리졸버에서 예외가 발생하면 서버는 `ErrorHandler`가 정한 상태 코드를 오류의 `extensions.status`에 넣습니다. `@ControllerAdvice`의 예외 핸들러는 적용하지 않습니다. 상태 코드가 4xx인 `ResponseStatusException`의 `reason`은 클라이언트에 보냅니다. 다른 예외의 메시지는 보내지 않고 `GraphQL resolver failed`로 바꿉니다.

[HTTP 메트릭](./metrics)과 [분산 추적](./tracing)은 HTTP 요청과 WebSocket 핸드셰이크를 기록합니다. 리졸버는 구독 중에도 요청 컨텍스트와 요청 ID를 읽을 수 있습니다.

| `vaxcer.graphql` 키 | 기본값 | 동작 |
| --- | --- | --- |
| `enabled` | `false` | `true`로 설정하면 엔드포인트를 등록합니다. |
| `path` | `"/graphql"` | HTTP와 WebSocket의 고정 경로입니다. |
| `schema` | `"classpath:graphql/schema.graphqls"` | 클래스패스에 있는 UTF-8 SDL 리소스입니다. |
| `max-depth` | `20` | 필드의 최대 중첩 깊이입니다. |
| `max-complexity` | `500` | 최대 필드 수입니다. 프래그먼트를 펼칠 때마다 포함된 필드를 셉니다. |
| `introspection` | `true` | 운영 환경에서 `__schema`와 `__type`을 끄려면 `false`로 설정하세요. |
| `connection-init-timeout-millis` | `5000` | `connection_init`을 기다리는 시간입니다. 단위는 밀리초입니다. 초과하면 `4408`로 연결을 닫습니다. |
| `max-concurrent-operations` | `32` | WebSocket 연결 한 개에서 동시에 실행할 수 있는 작업 수입니다. 초과한 작업에는 `error` 메시지를 보내고 연결은 유지합니다. |
