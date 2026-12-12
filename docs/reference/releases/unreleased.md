---
description: OpenAPI 3.2, Flyway 마이그레이션, HTTP 파라미터 검증
---

# 미출시 변경 사항 (1.4.0-SNAPSHOT)

`main`에는 1.3.0 이후의 변경 사항이 들어 있습니다. 이 기능을 사용하려면 `main`에서 빌드하거나 해당 변경을 포함한 스냅샷을 사용하세요. [개발 스냅샷 사용 방법](../../guide/getting-started#development-snapshot)

- **로깅** — `vaxcer`가 Logback을 런타임 의존성으로 가져옵니다. 기존 앱이 다른 SLF4J 구현체를 쓰면 Logback을 제외하세요. [로깅 구현체 교체](../../guide/getting-started#replace-the-logging-provider)
- **OpenAPI** — 1.3.0에서는 첫 문서 요청 때 OpenAPI 3.1.0 문서를 생성했습니다. 이제 앱 시작 시 문서를 준비합니다. 3.1.0이 기본값이며 3.2.0과 3.2.1도 선택할 수 있습니다. 클래스패스의 JSON 파일을 그대로 제공하거나, 생성 문서에서 경로를 제외하고 요청·응답 스키마를 참조할 수 있습니다. [OpenAPI 가이드](../../guide/openapi)
- **요청 검증** — 경로·쿼리 파라미터에 Jakarta Validation 제약을 적용할 수 있습니다. 정수나 열거형의 입력 형식까지 검사하려면 `@PathVariable` 또는 `@RequestParam`에 `strict = true`를 지정하세요. [요청 검증](../../guide/validation)
- **SQL** — 서버가 요청을 받기 전에 Flyway 마이그레이션을 실행할 수 있습니다. KSP는 `@Repository` 인터페이스에 선언한 `@Select` 메서드의 구현을 생성합니다. [Flyway 설정](../../guide/data/flyway) · [SQL 저장소](../../guide/data/sql-repositories)
- **Kafka** — 토픽 ID와 파티션별 오프셋 범위를 조회할 수 있습니다. 기존 프로젝션에서 `verifyTopicId = true`를 켜려면 먼저 체크포인트에 `topic_id` 열을 추가하고 기존 행의 ID를 확인해 채우세요. 기본값은 `false`입니다. [토픽 조회](../../guide/messaging#topic-state) · [체크포인트 이관](../../guide/kafka-projection)
- **설정** — `[vaxcer.env]`에서 속성별로 환경 변수 이름을 지정할 수 있습니다. [환경 변수 연결](../../guide/configuration#env-bindings)
- **백그라운드 작업** — `fixedDelayWorker`는 작업이 끝난 뒤 지정한 시간만큼 기다립니다. `cronWorker`는 지정한 시간대에서 cron 식과 일치하는 시각에 실행합니다. [백그라운드 작업 가이드](../../guide/background-jobs)
- **WebClient** — `retrieveNdjson<T>()`로 응답을 한 레코드씩 읽습니다. 수집을 중단하면 HTTP 구독도 취소됩니다. [NDJSON 응답 읽기](../../guide/http-client#ndjson)
- **요청 횟수 제한** — 컨트롤러 메서드에 `@RateLimit`을 붙이거나 여러 경로에 `RateLimitFilter`를 적용할 수 있습니다. [429 응답과 재시도 시간](../../guide/rate-limiting#http-429)
- **조회 캐시** — 서비스에 `Cache<K, V>`를 주입하고 `@Configuration` 팩토리 메서드에서 로컬 캐시 또는 Redis를 선택할 수 있습니다. 로컬 캐시의 최대 항목 수와 만료 시간을 지정할 수 있습니다. [캐시 가이드](../../guide/local-cache)
- **Redis** — `RedisOperations.cache`로 여러 서버가 같은 키의 조회를 조율합니다. 키를 무효화하면 이전 조회가 결과를 저장하지 못합니다. 문자열 키에는 `RedisOperations.getOrLoad`와 `invalidate`도 사용할 수 있습니다. [Redis 캐시](../../guide/redis#named-cache)
- **Kafka 아웃박스** — 업무 데이터와 발행할 이벤트를 같은 SQL 트랜잭션에 저장합니다. 워커는 커밋된 이벤트를 Kafka로 발행합니다. [아웃박스 이벤트 발행](../../guide/kafka-outbox)
- **HTTP** — 중첩 경로는 상위 경로와 다른 변수 이름을 쓸 수 있습니다. 허용 출처를 목록으로 지정한 CORS 응답은 출처에 따라 캐시를 구분합니다. HTTP/1.0 스트리밍 응답은 길이를 모르면 연결을 닫아 본문의 끝을 알립니다. [라우팅](../../guide/controllers) · [CORS](../../guide/filters) · [스트리밍](../../guide/streaming)

## 수정 사항

- **컨트롤러 기본 인자** — 컨트롤러 메서드가 인터페이스나 상위 클래스에서 기본값을 상속해도 라우트를 등록할 수 있습니다. 요청에서 인자를 생략하면 상속한 기본값을 사용합니다.
- **스트리밍 응답** — `ResponseEntity<Flow<T>>`에서 JSON, NDJSON, SSE 중 하나를 `Content-Type`으로 지정하면 해당 형식으로 본문을 보냅니다. 요청의 `Accept`로 형식을 선택하면 지원하는 형식의 `q` 값을 따릅니다. 응답의 `Vary`에 `Accept`를 추가하되 기존 `Vary: *`는 그대로 둡니다. [스트리밍](../../guide/streaming)
- **종료 처리** — 컨테이너는 `AutoCloseable` Vaxel의 별도 `@PreDestroy` 메서드를 실행한 뒤 `close()`를 한 번 호출합니다.
- **설정 바인딩** — null을 허용하지 않는 숫자 필드, 리스트 요소, 맵 값에 빈 문자열을 지정하면 오류에 전체 경로가 표시됩니다. 예를 들어 `ports[0]`이나 `limits.read`로 문제 위치를 확인할 수 있습니다. 같은 빈 값을 `env.property<Int>("limits.read")`로 직접 조회하면 `null`을 반환합니다.
- **데이터베이스** — 앱 시작 검사나 준비 상태 검사가 연결 검증 도중에 취소돼도 빌린 연결을 풀에 반납할 때까지 기다립니다.
- **HTTP 클라이언트 헤더** — `@HttpClient`에서 `@RequestHeader` 이름을 생략하면 서버와 같은 규칙을 사용합니다. 파라미터 `xRevision`은 헤더 `x-revision`으로 전송됩니다. 외부 API가 `xRevision`을 요구하면 `@RequestHeader("xRevision")`으로 지정하세요.
- **WebClient** — `HEAD` 요청의 응답과 `304 Not Modified` 응답에서는 `Content-Length`가 버퍼 한도보다 커도 헤더만으로 오류가 발생하지 않습니다.
- **OpenAPI** — 생략하면 빈 컬렉션을 받는 쿼리 파라미터, 헤더, 폼 필드는 기본적으로 선택 항목입니다. 예를 들어 `@RequestParam tags: List<String>`은 선택 항목이지만 기본 검증 그룹의 `@Size(min = 1)`을 붙이면 필수가 됩니다. [OpenAPI 생성 규칙](../../guide/openapi)
- **KSP** — 컨트롤러 파라미터와 `@Value`에 쓴 Kotlin `typealias`의 타입 인자와 null 허용 여부를 보존합니다. 예를 들어 `typealias Tags = List<String>`을 사용한 컨트롤러도 컴파일됩니다.
- **목록 주입** — `List<Store<Order>>`에는 클래스 선언에서 `Store<Order>`를 구현하는 Vaxel만 주입합니다. `MemoryStore<T>`처럼 타입 파라미터가 남은 클래스가 후보에 있으면 컨테이너 초기화가 실패합니다. [KSP](../../guide/ksp)
- **SQL 연결** — `DatabaseClient.withConnection`이 풀에서 직접 빌린 연결을 반납할 때 오류가 나면 호출자에게 예외를 전달합니다. 작업까지 실패했다면 작업 예외의 `suppressed` 목록에 반납 오류가 들어갑니다.
- **Kafka 구독** — 실행 중인 구독에서 Kafka가 토픽 이름을 거부하면 해당 구독을 중단하고 등록된 `SubscriptionStoppedObserver`에 알립니다. [구독 중단 알림](../../guide/messaging#subscription-stopped)
- **정적 파일** — 파일이 존재하면 ETag를 생성할 수 없어도 `If-None-Match: *`에 `304`를 반환합니다. 여러 줄로 받은 `If-None-Match`의 태그를 모두 검사합니다.
- **HTTP 서버** — `HEAD` 핸들러는 본문을 만들지 않고도 해당 `GET` 응답의 크기를 `Content-Length`로 전달할 수 있습니다.

[전체 버전 목록](../changelog)
