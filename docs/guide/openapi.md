---
description: 라우트에서 OpenAPI 3.1 또는 3.2 문서를 생성하거나 기존 JSON 계약을 제공하고 Swagger UI로 확인하기
---

# OpenAPI 문서

등록된 라우트의 OpenAPI 문서를 제공하려면 `profile.toml`에서 `vaxcer.openapi.enabled`를 켜세요. 의존성은 추가하지 않아도 됩니다. 문서는 앱을 시작할 때 한 번 생성합니다.

`spec-version`에는 `"3.1.0"`(기본값), `"3.2.0"`, `"3.2.1"` 중 하나를 지정하세요. 3.2.0과 3.2.1에서 사용할 수 있는 기능은 같습니다. `version`에는 앱의 API 버전을 지정하세요.

```toml
[vaxcer.openapi]
enabled = true
spec-version = "3.2.1"
title = "Orders API"
version = "1.4.0"
servers = ["https://api.example.com"]
exclude-paths = ["/health", "/health/live", "/health/ready", "/metrics"]
ui = true
```

`GET /openapi.json`으로 문서를 받으면 `openapi`는 `"3.2.1"`, `info.version`은 `"1.4.0"`입니다. Swagger UI는 브라우저에서 `/swagger-ui`를 열어 확인하세요.

`exclude-paths`에는 등록한 경로 패턴을 그대로 적으세요. `/health`와 `/health/live`는 각각 지정해야 합니다. 일치하는 경로의 모든 HTTP 메서드가 문서에서 빠지지만, 라우트는 계속 요청을 처리합니다. 문서 경로와 UI 경로는 자동으로 제외됩니다.

3.1.0 문서에는 `QUERY` 라우트 같은 3.2 전용 항목이 들어가지 않습니다. vaxcer는 앱을 시작할 때 제외한 위치를 모아 `WARN` 로그를 한 번 남깁니다. 이 항목을 문서에 넣으려면 `spec-version`을 `"3.2.0"` 또는 `"3.2.1"`로 설정하세요.

## 기존 JSON 계약 제공

`src/main/resources/contracts/orders.json`에 JSON 문서를 넣고 `profile.toml`에서 클래스패스 위치를 지정하세요.

```toml
[vaxcer.openapi]
enabled = true
source = "classpath:/contracts/orders.json"
path = "/v3/api-docs"
ui = true
```

`GET /v3/api-docs`는 파일 내용을 그대로 `Content-Type: application/json`으로 반환합니다. Swagger UI도 이 URL을 읽습니다. `title`, `version`, `spec-version`, `exclude-paths` 같은 설정과 [문서 편집 코드](./openapi-customization)는 이 파일에 적용되지 않습니다. 공개할 경로와 API 제목, 버전, 서버, 보안 스킴은 JSON 파일에서 수정하세요.

상대 참조는 클라이언트가 해석합니다. 예를 들어 3.2 문서의 `paths`에서 `"$ref": "orders-path.json"`을 쓰고 문서에 `$self`가 없으면 참조 경로는 `/v3/orders-path.json`입니다. `$self`가 있으면 그 URI를 기준으로 경로를 해석합니다. 참조할 파일을 클라이언트가 읽을 위치에 배포하세요. [OpenAPI의 기준 URI 규칙](https://spec.openapis.org/oas/v3.2.1.html#establishing-the-base-uri)

파일이 없거나 내용이 JSON 객체 하나가 아니면 앱이 시작되지 않습니다. 네이티브 이미지에서는 앱의 [메타데이터](./native-image)에 이 리소스를 등록하세요.

## 문서에 들어가는 내용

| 출처 | 문서 내용 |
|---|---|
| `@PathVariable`, `@RequestParam`, `@RequestHeader`, `@CookieValue`, 어노테이션 없는 단순 타입 | 경로 변수는 항상 필수입니다. 단일 값을 받는 다른 파라미터는 기본값이 없고 `null`을 허용하지 않을 때 필수입니다. |
| `@RequestBody` | 객체는 JSON, 문자열은 텍스트, 바이트 배열은 바이너리로 표시합니다. 객체를 담은 `Flow<T>`는 NDJSON으로 표시합니다. [`@Consumes`](./formats#request-body)가 있으면 지정한 각 형식에 요청 본문 스키마를 표시합니다. |
| `@FormField` | 파일이 있으면 `multipart/form-data`, 없으면 `application/x-www-form-urlencoded` 스키마 |
| 반환 타입 | `ResponseEntity<T>`, `Flow<T>` 등에서 `T`로 응답 스키마를 추론합니다. 상태 코드는 `@ResponseStatus`를 따릅니다. HEAD와 1xx, 204, 205, 304 응답에는 본문을 추론하지 않습니다. |
| 데이터 클래스 | `components.schemas`에 `@SerialName`, `@Transient`, `null` 허용 여부, 열거형, 제네릭 타입 인자를 반영합니다. |

### 필수 항목과 검증 제약

쿼리·헤더에서 `List`나 `Set`을 받는 파라미터와 컬렉션 폼 필드는 선택 항목입니다. `@RequestParam tags: List<String>`에 `@NotEmpty`나 `@Size(min = 1)`을 붙이면 필수로 표시합니다. `List<String>?`는 생략하면 `null`을 받으므로 `@Size(min = 1)`을 붙여도 선택 항목입니다.

`@Serializable`을 붙인 DTO에서는 기본값이 없는 필드가 필수입니다. `null`을 허용하는 필드도 마찬가지입니다. 생략해도 되는 필드라면 `= null`을 추가하세요. `@Required`를 붙인 프로퍼티는 기본값이 있어도 필수입니다.

DTO 프로퍼티와 핸들러 파라미터에 붙인 Jakarta Validation 제약 중에서는 숫자 범위와 부호, 문자열·배열·맵의 `@Size`, 단순한 `@Pattern`을 문서에 넣습니다. 플래그가 있거나 Java와 JSON Schema에서 의미가 다른 `@Pattern`과 기본 그룹이 아닌 제약은 [Kotlin으로 추가](./openapi-customization#document-customizers)하세요.

### JSON 타입

[JSON 트리](./json#json-nodes)의 `JsonObject`는 임의의 키를 가진 객체로, `JsonArray`는 배열로 표시합니다. `JsonPrimitive`는 문자열, 숫자, 불리언, `null`을 허용하고 `JsonElement`는 모든 JSON 값을 허용합니다. JSON 객체 안의 `ByteArray` 프로퍼티는 정수 배열입니다.

`@Serializable`을 붙인 sealed 타입은 타입 식별자 프로퍼티와 하위 타입 이름을 확인할 수 있으면 `oneOf`와 `discriminator`로 표시합니다.

### 스트림과 미디어 타입

기본 [스트리밍 형식](./streaming#응답)이 가장 먼저 나옵니다. `Flow<String>`과 `Flow<ByteArray>`에는 기본 형식 외에 JSON 배열, SSE, NDJSON도 표시합니다. 다른 객체 스트림의 기본 형식은 JSON 배열입니다. `Flow<ServerSentEvent<T>>`에는 SSE만 표시합니다. 3.2에서는 `itemSchema`로 NDJSON의 각 항목과 SSE의 각 이벤트 형식을 나타냅니다.

[`@Produces`](./formats)가 있으면 지정한 미디어 타입만 표시합니다. 핸들러에서 `ResponseEntity`의 `Content-Type`으로 형식을 고정했다면 [`@ApiResponse`의 `content`](./openapi-customization#annotations)에 실제 응답 형식을 명시하세요.

### 태그와 operationId

컨트롤러 이름을 태그로, `컨트롤러.함수`를 `operationId`로 씁니다. ID가 겹치면 두 번째 작업부터 `컨트롤러.함수_1`처럼 번호를 붙입니다. 람다 라우트에서는 경로 변수만 자동으로 문서에 넣습니다. 3.2 문서에서 `QUERY` 라우트는 `query`에, `CONNECT` 라우트는 `additionalOperations.CONNECT`에 들어갑니다.

## 생성한 문서 편집

- <span id="설명과-예시-추가"></span>[컨트롤러에 설명과 응답 예시 추가하기](./openapi-customization#annotations)
- <span id="요청과-응답에서-스키마-재사용"></span>[요청과 응답에서 같은 스키마 참조하기](./openapi-customization#schema-references)
- <span id="kotlin으로-생성-문서-편집"></span>[Kotlin으로 문서 필드 편집하기](./openapi-customization#document-customizers)

## 보안 스킴

[보안 모듈](./security)을 켜면(`vaxcer.security.enabled = true`) 생성한 문서에 JWT bearer 스킴이 들어갑니다.

- `components.securitySchemes.bearerAuth`에 `type: http`, `scheme: bearer` 스킴을 선언하고, 문서 전체에 이 스킴을 요구합니다.
- `vaxcer.security.routes`나 `@AccessPolicy`에서 `PUBLIC` 정책인 라우트는 `security: []`로 표시해 인증 없이 호출할 수 있음을 나타냅니다.
- 그 밖의 라우트에는 401, 403 응답을 표시합니다.

앞단 게이트웨이가 인증한다면 보안 모듈 없이 `bearer-auth`를 켜서 스킴을 넣으세요. 이때는 `PUBLIC` 정책을 읽지 않으므로 모든 작업이 스킴을 요구합니다.

```toml
[vaxcer.openapi]
bearer-auth = true    # false leaves the scheme out even with the security module enabled
```

## 제한 사항

- 네이티브 이미지에서 문서를 생성하려면 [KSP](./ksp)를 적용하세요. KSP 없이 빌드하면 컨트롤러와 파라미터, 반환 타입의 리플렉션 메타데이터를 직접 등록해야 합니다.
- 문서 편집 코드에서 3.2의 `$self`를 기준으로 외부 참조를 추가하면 3.1 문서에서는 참조 위치가 달라집니다. 절대 URI를 쓰거나 버전별로 URI를 지정하세요. 외부 미디어 타입 참조는 3.1 문서에서 스키마 없이 미디어 타입 이름만 남습니다.
- 파라미터가 있는 컨트롤러 함수에는 기본 응답과 함께 400 응답을 표시합니다. 오류 응답의 본문 스키마는 `@ApiResponse`로 지정합니다.
- Swagger UI는 jsDelivr CDN에서 스크립트를 받습니다. CDN에 접근할 수 없으면 `vaxcer.openapi.path`에 설정한 경로에서 JSON 문서를 직접 확인하세요.
- 보안 모듈을 켜면 문서 경로와 UI 경로에도 [접근 정책](./security)을 지정하세요. 운영 환경에서는 문서를 공개할지 먼저 정하세요.
- 한 메서드와 경로에 [API 버전](./controllers#api-versioning)별 핸들러가 여러 개 있으면 하나만 문서에 넣습니다. `vaxcer.server.api-version.default-version`의 핸들러, `@ApiVersion`이 없는 핸들러, 가장 높은 버전의 핸들러 순서로 고릅니다. 버전은 점으로 나눈 숫자를 비교합니다. 버전이 있는 핸들러의 작업에는 버전을 보낼 헤더나 쿼리 파라미터도 표시합니다.
