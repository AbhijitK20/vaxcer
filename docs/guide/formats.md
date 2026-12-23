---
description: "XML·YAML 요청 읽기, CSV 등 응답 형식 선택하기, 파일·ZIP 다운로드 제공하기"
---

# 요청과 응답 형식

서버는 기본적으로 객체를 JSON으로 주고받습니다. 다른 형식으로 응답하려면 핸들러나 컨트롤러 클래스에 `@Produces`를, 다른 형식의 요청 본문을 읽으려면 [`@Consumes`](#request-body)를 붙이세요. 아래 컨트롤러를 실행하려면 앱의 `build.gradle.kts`에 XML과 CSV 모듈을 추가하세요.

```kotlin
dependencies {
    implementation("tools.jackson.dataformat:jackson-dataformat-xml")
    implementation("tools.jackson.dataformat:jackson-dataformat-csv")
}
```

```kotlin
import org.vaxcer.web.annotation.*
import org.vaxcer.web.http.MediaType

data class User(val id: Long, val name: String)

@Controller
@RequestMapping("/users")
class UserController(private val users: UserService) {
    @GetMapping("/{id}")
    @Produces(MediaType.APPLICATION_XML)
    suspend fun get(@PathVariable id: Long): User = users.get(id)

    @GetMapping
    @Produces(MediaType.APPLICATION_JSON, MediaType.TEXT_CSV)
    suspend fun list(): List<User> = users.list()

    @GetMapping("/help")
    @Produces(MediaType.TEXT_HTML)
    fun help(): String = "<h1>Users</h1>"
}
```

## 지원하는 형식 {#formats}

XML, YAML, CSV, CBOR, Smile을 사용하려면 앱에 Jackson 모듈을 추가하세요. 버전은 vaxcer가 가져오는 Jackson BOM을 따르므로 생략합니다.

| 형식 | 미디어 타입 | 반환 타입 | 추가할 의존성 |
|---|---|---|---|
| JSON | `application/json`, `+json`으로 끝나는 타입 | 객체 | 없음 |
| XML | `application/xml`, `text/xml`, `+xml`로 끝나는 타입 | 객체 | `tools.jackson.dataformat:jackson-dataformat-xml` |
| YAML | `application/yaml`, `application/x-yaml`, `text/yaml` | 객체 | `tools.jackson.dataformat:jackson-dataformat-yaml` |
| CSV | `text/csv` | 객체 또는 객체 컬렉션 | `tools.jackson.dataformat:jackson-dataformat-csv` |
| CBOR | `application/cbor` | 객체 | `tools.jackson.dataformat:jackson-dataformat-cbor` |
| Smile | `application/x-jackson-smile` | 객체 | `tools.jackson.dataformat:jackson-dataformat-smile` |
| 일반 텍스트 | `text/plain` | 숫자, 불리언, 열거형, UUID, 날짜와 시각 | 없음 |
| HTML, JavaScript, CSS, SVG 등 | 모든 타입 | `String` | 없음 |
| 이미지, PDF 등 | 모든 타입 | `ByteArray`, `Path`, `File` | 없음 |
| [HTML 템플릿](./templates) | `text/html` | `View` | 템플릿 엔진 |
| NDJSON, SSE | [스트리밍](./streaming#응답) 참고 | `Flow<T>` | 없음 |

`String`, `ByteArray`, 파일은 이미 완성된 본문으로 보고 변환하지 않습니다. 문자열은 UTF-8로 보냅니다. 예를 들어 `@Produces(MediaType.TEXT_HTML)`로 문자열을 반환하면 응답 헤더는 `Content-Type: text/html; charset=UTF-8`입니다. SSE, 바이트, 파일을 보낼 때는 charset을 추가하지 않습니다.

`@Produces`에 지정한 형식으로 반환 타입을 변환할 수 없으면 앱이 시작되지 않습니다. `Any`나 `ResponseEntity<*>`처럼 본문 타입을 미리 알 수 없으면 요청을 처리할 때 검사합니다.

## CSV {#csv}

기본 CSV 변환기는 UTF-8로 응답을 인코딩합니다. 다른 문자셋을 사용하려면 `@Produces("text/csv; charset=EUC-KR")`처럼 `charset`을 지정하세요. 지정한 문자셋으로 표현할 수 없는 문자는 오류 없이 `?` 같은 대체 문자로 바뀝니다. 예를 들어 EUC-KR에서는 `김똠`이 `김?`이 됩니다. 원본 값을 그대로 보존해야 하면 UTF-8을 사용하세요.

[네이티브 이미지](./native-image)는 기본적으로 UTF-8, UTF-16, US-ASCII, ISO-8859-1과 빌드 환경의 기본 문자셋만 포함합니다. EUC-KR처럼 이미지에 없는 문자셋을 지정하면 500으로 응답합니다. 이런 문자셋을 사용하려면 `build.gradle.kts`에 다음 빌드 옵션을 추가하세요. JDK의 모든 문자셋을 포함하므로 실행 파일이 커질 수 있습니다.

```kotlin
graalvmNative {
    binaries.named("main") {
        buildArgs.add("-H:+AddAllCharsets")
    }
}
```

첫 줄은 열 이름입니다. 열은 반환 타입의 프로퍼티에서 정하므로 빈 목록도 열 이름을 보냅니다. 중첩 객체는 `address.city`처럼 열을 나누고, 값의 목록은 한 칸에 세미콜론으로 이어 씁니다.

```kotlin
data class Address(val city: String, val zip: String?)
data class Contact(val name: String, val address: Address?, val tags: List<String>)
```

```csv
name,address.city,address.zip,tags
Kim,Seoul,,a;b
Lee,,,
```

객체의 목록, `Map`, 자기 자신을 참조하는 타입은 열을 미리 정할 수 없습니다. 이런 프로퍼티가 있는 타입에 `text/csv`를 지정하면 앱이 시작되지 않습니다.

사용자가 입력한 값이 `=`, `+`, `-`, `@`로 시작하면 스프레드시트 프로그램이 수식으로 실행할 수 있습니다. 사람이 스프레드시트로 여는 CSV라면 다음 Vaxel을 등록하세요. 이런 문자열 앞에 작은따옴표(`'`)를 붙입니다. 숫자는 바꾸지 않습니다.

```kotlin
@Configuration
class CsvConfig {
    @Vaxel
    fun csvWriter(): MessageBodyWriter = CsvBodyWriter(escapeFormulas = true)
}
```

서버가 이 변환기로 객체를 CSV로 쓸 때 적용합니다. 다른 프로그램이 CSV를 읽으면 `+8210...` 같은 값이 `'+8210...`으로 바뀌므로 기본값은 `false`입니다.

## 형식을 정하는 순서 {#precedence}

1. `ResponseEntity`에 지정한 `Content-Type`
2. 메서드의 `@Produces`
3. 클래스의 `@Produces`
4. 반환 타입의 기본 형식

실행 중에 형식을 정하려면 헤더를 지정하세요.

```kotlin
@GetMapping("/{id}/export")
suspend fun export(@PathVariable id: Long): ResponseEntity<User> =
    ResponseEntity.ok(users.get(id)).header("Content-Type", users.exportFormat(id))
```

객체를 헤더의 형식으로 변환할 수 없으면 500으로 응답하고 원인을 로그에 남깁니다. `HttpResponse`를 반환하면 `@Produces`를 적용하지 않습니다.

오류 응답에는 클래스의 `@Produces`를 적용하지 않습니다. 오류 형식을 바꾸려면 `@ExceptionHandler` 메서드에 `@Produces`를 붙이세요.

## Accept로 고르기 {#accept}

`@Produces`에 형식을 여러 개 지정하면 서버는 형식마다 `Accept`에서 가장 구체적으로 일치하는 항목의 `q` 값을 찾습니다. 그중 값이 가장 큰 형식으로 응답합니다. 예를 들어 위의 JSON·CSV 핸들러에 `Accept: application/json;q=0.1, */*;q=0.5`를 보내면 JSON은 0.1, CSV는 0.5이므로 CSV로 응답합니다.

값이 같으면 `Accept`에 먼저 나온 항목을 따릅니다. 같은 항목에 여러 형식이 맞으면 `@Produces`의 선언 순서를 따릅니다. `Accept`가 없거나 `q` 값이 0보다 큰 형식이 없으면 `@Produces`의 첫 번째 형식으로 응답합니다. 응답의 `Vary`에는 `Accept`를 추가합니다. 이미 `*`이면 그대로 둡니다.

```sh
curl -H 'Accept: text/csv' http://localhost:8080/users
```

```csv
id,name
1,Kim
2,Lee
```

`@Produces`가 없거나 형식이 하나이면 객체의 형식을 정할 때 `Accept`를 확인하지 않습니다.

## 파일 {#files}

`Path`나 `File`을 반환하면 파일 내용을 보냅니다. `Content-Type`은 확장자로 정합니다. 브라우저가 파일을 저장하게 하려면 `attachment`로 이름을 지정하세요.

```kotlin
@GetMapping("/reports/{id}")
suspend fun download(@PathVariable id: Long): ResponseEntity<Path> {
    val report = reports.get(id)
    return ResponseEntity.ok(report.path).attachment("${report.title}.pdf")
}
```

- 파일을 200으로 보낼 때는 GET과 HEAD 모두 `If-None-Match`와 `If-Modified-Since`를 확인합니다. [바이트 범위](./static-files#범위-요청)를 지정하는 `Range`는 GET에만 적용됩니다.
- 일반 파일이 없으면 404로 응답합니다.
- 요청 값을 경로에 그대로 붙이지 마세요. `../` 같은 값으로 다른 파일을 읽을 수 있습니다. 예제처럼 저장소에서 경로를 조회하세요.

`attachment`는 다른 본문에도 쓸 수 있습니다. 예를 들어 CSV로 보내는 목록에 지정하면 브라우저가 파일로 저장합니다.

## ZIP {#zip}

여러 파일을 한 번에 보내려면 `ResponseEntity.zip`을 사용하세요. 이름과 내용을 `entry`로 추가합니다. 내용은 문자열, `ByteArray`, `Path`, `Flow<ByteArray>` 중 하나입니다.

```kotlin
@GetMapping("/orders/{id}/documents")
@Produces(MediaType.APPLICATION_ZIP)
suspend fun documents(@PathVariable id: Long): ResponseEntity<Flow<ByteArray>> {
    val order = orders.get(id)
    return ResponseEntity.zip("order-$id.zip") {
        entry("invoice.pdf", order.invoicePath)
        entry("memo.txt", order.memo)
    }
}
```

`zip`이 `Content-Type`과 다운로드 이름을 지정합니다. 예제의 `@Produces`는 OpenAPI 문서에 `application/zip`을 표시하는 데 쓰입니다.

- 압축하면서 나눠 보내므로 큰 파일도 메모리에 한꺼번에 올리지 않습니다. 블록은 블로킹 워커 풀에서 실행합니다.
- 서버는 상태 코드를 보낸 뒤 ZIP 블록을 실행합니다. 블록에서 예외가 발생하면 HTTP/1.1에서는 연결을, HTTP/2와 HTTP/3에서는 해당 스트림을 닫습니다. 조회나 검증 오류를 HTTP 상태 코드로 알리려면 `zip`을 호출하기 전에 해당 작업을 마치세요.
- 항목 이름은 `reports/invoice.pdf`처럼 상대 경로로 지정하세요. 경로 구분자는 `/`입니다. 빈 경로 요소와 `.`, `..` 요소는 허용하지 않습니다.

## 요청 본문 {#request-body}

`@Consumes`에 받을 형식을 지정하면 요청의 `Content-Type`에 맞춰 `@RequestBody`를 읽습니다. XML, YAML, CBOR, Smile을 [같은 의존성](#formats)으로 읽을 수 있습니다.

위의 `UserController`에 다음 메서드를 추가하세요. `POST /users`는 JSON이나 XML을 읽고 생성한 사용자를 JSON으로 반환합니다.

```kotlin
@PostMapping
@Consumes(MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML)
suspend fun create(@RequestBody user: User): User = users.create(user)
```

```sh
curl -H 'Content-Type: application/xml' -d '<User><id>1</id><name>Kim</name></User>' http://localhost:8080/users
```

- 지정하지 않은 형식은 415로, 문법이 잘못된 본문은 400으로 응답합니다.
- 요청에 `Content-Type`이 없으면 첫 번째 형식으로 읽습니다.
- `@Consumes`가 없으면 객체는 JSON만 읽습니다. `String`과 `ByteArray`는 각각 텍스트와 바이트를 그대로 읽습니다.
- 메서드의 `@Consumes`는 클래스에 붙인 것을 대신합니다. `String`이나 `ByteArray` 본문에도 적용됩니다.
- XML의 외부 엔티티와 DTD 엔티티는 확장하지 않습니다.
- CSV 본문은 객체로 변환하지 않습니다. `String`이나 `Flow<String>`으로 받아 직접 읽으세요.

## 형식 추가와 매퍼 교체 {#custom}

Jackson 매퍼가 있는 형식은 `JacksonBodyCodec` Vaxel로 추가합니다. 요청과 응답에 모두 적용됩니다. 내장 형식의 미디어 타입을 지정하면 내장 매퍼 대신 사용합니다. 아래 설정은 `null` 필드를 XML에서 제외합니다.

```kotlin
@Configuration
class XmlConfig {
    @Vaxel
    fun xmlCodec(): JacksonBodyCodec = JacksonBodyCodec(
        XmlMapper.builder()
            .addModule(KotlinModule.Builder().build())
            .changeDefaultPropertyInclusion { it.withValueInclusion(JsonInclude.Include.NON_NULL) }
            .build(),
        MediaType.APPLICATION_XML, MediaType.TEXT_XML,
    )
}
```

[`JsonMapper` 설정](./json#json-mapper)은 JSON에만 적용됩니다.

다른 변환 방식이 필요하면 응답에는 `MessageBodyWriter`를, 요청에는 `MessageBodyReader`를 구현하세요. 다음 예제는 `Contact`를 vCard로 변환합니다.

```kotlin
@Component
class VCardWriter(private val cards: VCardFormatter) : MessageBodyWriter {
    override val mediaTypes = listOf("text/vcard")
    override fun supports(type: KType) = type.classifier == Contact::class
    override fun write(value: Any, type: KType, contentType: String): ByteArray =
        cards.format(value as Contact).toByteArray()
}
```

여러 변환기가 같은 형식과 타입을 지원하면 [`@Order`](./di) 값이 작은 쪽을 사용합니다. JSON 변환을 바꾸려면 `JsonCodec` Vaxel을 등록하세요. `MessageBodyWriter`나 `MessageBodyReader`에 JSON 타입을 지정하면 앱이 시작되지 않습니다.
