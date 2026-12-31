---
description: JSON과 CBOR 요청 읽기, CSV 등 응답 형식 선택하기, 파일과 ZIP 다운로드 제공하기
---

# 요청과 응답 형식

객체를 CSV, CBOR 등 [JSON](./json) 이외의 형식으로 응답하려면 핸들러나 컨트롤러 클래스에 `@Produces`를 붙이세요. 다른 형식의 요청 본문을 읽으려면 [`@Consumes`](#request-body)를 붙이세요.

다음 컨트롤러는 사용자 한 명의 정보를 JSON과 CBOR로, 사용자 목록을 JSON과 CSV로 제공합니다. 앱의 `build.gradle.kts`에 [직렬화 플러그인](./json)을 적용하고 CBOR 의존성을 추가하세요.

```kotlin
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-cbor:1.13.0")
}
```

```kotlin
import kotlinx.serialization.Serializable
import org.vaxcer.web.annotation.*
import org.vaxcer.web.http.MediaType

@Serializable
data class User(val id: Long, val name: String)

@Controller
@RequestMapping("/users")
class UserController(private val users: UserService) {
    @GetMapping("/{id}")
    @Produces(MediaType.APPLICATION_JSON, MediaType.APPLICATION_CBOR)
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

| 형식 | 미디어 타입 | 반환 타입 | 추가할 의존성 |
|---|---|---|---|
| JSON | `application/json`, `+json`으로 끝나는 타입 | 직렬화할 수 있는 값 | 없음 |
| CSV | `text/csv` | 직렬화할 수 있는 객체 또는 객체 컬렉션 | 없음 |
| CBOR | `application/cbor` | 직렬화할 수 있는 값 | `org.jetbrains.kotlinx:kotlinx-serialization-cbor:1.13.0` |
| 일반 텍스트 | `text/plain` | 숫자, 불리언, 열거형, UUID, 날짜와 시각 | 없음 |
| HTML, JavaScript, CSS, SVG 등 | 모든 타입 | `String` | 없음 |
| 이미지, PDF 등 | 모든 타입 | `ByteArray`, `Path`, `File` | 없음 |
| [HTML 템플릿](./templates) | `text/html` | `View` | 템플릿 엔진 |
| NDJSON, SSE | [스트리밍](./streaming#응답) 참고 | `Flow<T>` | 없음 |

`String`, `ByteArray`, 파일은 변환하지 않고 그대로 보냅니다. 문자열은 `Content-Type`의 `charset`으로 인코딩하고, `charset`이 없으면 UTF-8을 사용합니다. `@Produces(MediaType.TEXT_HTML)`로 문자열을 반환하면 응답 헤더는 `Content-Type: text/html; charset=UTF-8`입니다. SSE와 바이트에는 `charset`을 추가하지 않습니다.

반환 타입을 `@Produces`에 지정한 CSV나 CBOR로 변환할 수 없으면 앱이 시작되지 않습니다. JSON 직렬화기가 없는 타입은 시작할 때 검사하지 않고 요청을 처리할 때 500으로 응답합니다.

CSV나 CBOR로 목록을 보내려면 `List<User>`나 `ResponseEntity<List<User>>`처럼 타입 인자를 모두 선언하세요. `Any`나 `ResponseEntity<*>`로 선언하면 서버가 요청을 처리할 때 타입을 검사하는데, 목록의 원소 타입은 알 수 없습니다. 이때는 `@Produces`에 지정한 형식 중 JSON처럼 목록을 변환할 수 있는 형식으로 응답하고, 그런 형식이 없으면 500으로 응답합니다.

`KotlinxJsonCodec`을 쓰면 기본 CBOR 코덱도 [앱의 `Json` 인스턴스](./json#json-mapper)에 등록한 직렬화기를 사용합니다. `JsonObject`처럼 JSON 전용 직렬화기를 쓰는 타입은 CBOR로 변환할 수 없습니다.

기본 CBOR 코덱은 DTO의 `ByteArray` 프로퍼티를 바이트 문자열로 읽고 씁니다. Kotlin 클라이언트에서 `kotlinx.serialization`을 사용한다면 `Cbor { alwaysUseByteString = true }`로 설정하세요.

## CSV {#csv}

다음 `Contact`의 목록을 CSV로 반환하면 첫 줄에 열 이름을 씁니다.

```kotlin
import kotlinx.serialization.Serializable

@Serializable
data class Address(val city: String, val zip: String?)

@Serializable
data class Contact(val name: String, val address: Address?, val tags: List<String>)
```

```csv
name,address.city,address.zip,tags
Kim,Seoul,,a;b
Lee,,,
```

- 빈 목록을 반환해도 열 이름은 보냅니다.
- 중첩 객체는 `address.city`처럼 열을 나눕니다. 값의 목록은 한 칸에 세미콜론으로 이어 씁니다.
- `null`은 빈 셀이 됩니다. 열이 하나뿐인 행의 값이 비어 있으면 빈 줄과 구분하도록 `""`를 씁니다.
- 객체의 목록, `Map`, 자기 자신을 참조하는 타입은 열을 미리 정할 수 없습니다. 이런 프로퍼티가 있는 타입에 `text/csv`를 지정하면 앱이 시작되지 않습니다.

`KotlinxJsonCodec`을 쓰면 CSV의 열 이름과 값에도 앱의 `Json` 인스턴스에 설정한 이름 변환 규칙과 직렬화기를 적용합니다. `@Contextual` 필드의 직렬화기도 같은 `Json` 인스턴스에 등록하세요.

`encodeDefaults = false`는 CSV에 적용되지 않으므로 기본값도 출력합니다. `@EncodeDefault(EncodeDefault.Mode.NEVER)`를 붙인 필드처럼 직렬화기가 값을 생략하면 CSV로 변환하지 못합니다. 이 어노테이션을 제거하거나 CSV 전용 타입을 사용하세요.

### 스프레드시트 수식 실행 막기

사용자가 입력한 값이 `=`, `+`, `-`, `@`로 시작하면 스프레드시트 프로그램이 수식으로 실행할 수 있습니다. 사람이 스프레드시트로 여는 CSV라면 다음 Vaxel을 등록하세요. 이 문자나 탭, 캐리지 리턴으로 시작하는 문자열 앞에 작은따옴표(`'`)를 붙입니다. 숫자는 바꾸지 않습니다.

```kotlin
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.web.mvc.CsvBodyWriter
import org.vaxcer.web.mvc.MessageBodyWriter

@Configuration
class CsvConfig {
    @Vaxel
    fun csvWriter(): MessageBodyWriter = CsvBodyWriter(escapeFormulas = true)
}
```

다른 프로그램이 이 CSV를 읽으면 `+8210...` 같은 값이 `'+8210...`으로 바뀝니다. 그래서 `escapeFormulas`의 기본값은 `false`입니다.

### 문자셋

CSV 응답의 기본 문자셋은 UTF-8입니다. `@Produces("text/csv; charset=EUC-KR")`처럼 다른 문자셋을 지정하면 표현할 수 없는 문자가 오류 없이 바뀝니다. 예를 들어 EUC-KR에서는 `김똠`이 `김?`이 됩니다. 원문을 보존하려면 UTF-8을 사용하세요.

[네이티브 이미지](./native-image)에 없는 문자셋을 지정하면 서버가 500으로 응답합니다. 기본으로 포함되는 문자셋은 UTF-8, UTF-16, US-ASCII, ISO-8859-1과 빌드 환경의 기본 문자셋입니다. EUC-KR 등 다른 문자셋이 필요하면 `build.gradle.kts`에 다음 옵션을 추가하세요. JDK의 모든 문자셋을 포함하므로 실행 파일이 커집니다.

```kotlin
graalvmNative {
    binaries.named("main") {
        buildArgs.add("-H:+AddAllCharsets")
    }
}
```

## 형식을 정하는 순서 {#precedence}

1. `ResponseEntity`에 지정한 `Content-Type`
2. 메서드의 `@Produces`
3. 클래스의 `@Produces`
4. 반환 타입의 기본 형식

실행 중에 형식을 정하려면 `ResponseEntity`에 `Content-Type` 헤더를 지정하세요.

```kotlin
@GetMapping("/{id}/export")
suspend fun export(@PathVariable id: Long): ResponseEntity<User> =
    ResponseEntity.ok(users.get(id)).header("Content-Type", users.exportFormat(id))
```

객체를 헤더의 형식으로 변환할 수 없으면 500으로 응답하고 원인을 로그에 남깁니다. `HttpResponse`를 반환하면 `@Produces`를 적용하지 않습니다.

오류 응답에는 클래스의 `@Produces`를 적용하지 않습니다. 오류 형식을 바꾸려면 `@ExceptionHandler` 메서드에 `@Produces`를 붙이세요.

## Accept로 고르기 {#accept}

`@Produces`에 형식을 여러 개 지정하면 서버는 형식마다 `Accept`에서 가장 구체적으로 일치하는 항목의 `q` 값을 찾습니다. 그중 값이 가장 큰 형식으로 응답합니다. 예를 들어 위의 JSON·CSV 핸들러에 `Accept: application/json;q=0.1, */*;q=0.5`를 보내면 JSON은 0.1, CSV는 0.5이므로 CSV로 응답합니다.

값이 같으면 `Accept`에 먼저 나온 항목을 따릅니다. 같은 항목에 여러 형식이 맞으면 `@Produces`의 선언 순서를 따릅니다. `Accept`가 없거나 `q` 값이 0보다 큰 형식이 없으면 406 대신 `@Produces`의 첫 번째 형식으로 응답합니다. 서버는 응답의 `Vary`에 `Accept`를 추가합니다.

위 컨트롤러에 CSV를 요청하세요.

```sh
curl -H 'Accept: text/csv' http://localhost:8080/users
```

```csv
id,name
1,Kim
2,Lee
```

`@Produces`가 없거나 형식이 하나이면 `Accept`를 확인하지 않습니다.

## 파일 {#files}

`Path`나 `File`을 반환하면 파일 내용을 보냅니다. `Content-Type`을 지정하지 않으면 확장자로 정합니다. 브라우저가 파일을 저장하게 하려면 `attachment`로 이름을 지정하세요.

```kotlin
@GetMapping("/reports/{id}")
suspend fun download(@PathVariable id: Long): ResponseEntity<Path> {
    val report = reports.get(id)
    return ResponseEntity.ok(report.path).attachment("${report.title}.pdf")
}
```

- 파일을 200으로 보낼 때는 GET과 HEAD 모두 `If-None-Match`와 `If-Modified-Since`를 확인합니다. [바이트 범위](./static-files#범위-요청)를 지정하는 `Range`는 GET에만 적용됩니다.
- 경로에 일반 파일이 없으면 404로 응답합니다.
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

- 서버는 상태 코드를 보낸 뒤 ZIP 블록을 실행합니다. 블록에서 예외가 발생하면 HTTP/1.1에서는 연결을, HTTP/2와 HTTP/3에서는 해당 스트림을 닫습니다. 조회나 검증 오류를 상태 코드로 알리려면 그 작업을 `zip` 호출 전에 마치세요.
- 압축하면서 나눠 보내므로 큰 파일도 메모리에 한꺼번에 올리지 않습니다. 블록은 블로킹 워커 풀에서 실행합니다.
- 항목 이름은 `reports/invoice.pdf`처럼 상대 경로로 지정하세요. 경로 구분자는 `/`입니다. 빈 경로 요소와 `.`, `..` 요소는 허용하지 않습니다.

## 요청 본문 {#request-body}

`@Consumes`에 받을 형식을 지정하면 요청의 `Content-Type`에 맞춰 `@RequestBody`를 읽습니다. CBOR를 받으려면 [CBOR 의존성](#formats)을 추가하세요.

다음 메서드를 위의 `UserController`에 추가하면 `POST /users/preview`가 JSON이나 CBOR를 읽고 사용자 정보를 JSON으로 반환합니다.

```kotlin
@PostMapping("/preview")
@Consumes(MediaType.APPLICATION_JSON, MediaType.APPLICATION_CBOR)
fun preview(@RequestBody user: User): User = user
```

사용자 정보를 CBOR로 받아 그 바이트를 핸들러에 보내 확인하세요.

```sh
curl -s -H 'Accept: application/cbor' http://localhost:8080/users/1 -o user.cbor
curl -H 'Content-Type: application/cbor' --data-binary @user.cbor http://localhost:8080/users/preview
```

- 지정하지 않은 형식은 415로, 문법이 잘못된 본문은 400으로 응답합니다.
- 요청에 `Content-Type`이 없으면 첫 번째 형식으로 읽습니다.
- `@Consumes`가 없으면 객체는 JSON만 읽습니다. `String`과 `ByteArray`는 각각 텍스트와 바이트를 그대로 읽습니다.
- 메서드의 `@Consumes`는 클래스에 붙인 것을 대신합니다. `String`이나 `ByteArray` 본문에도 적용됩니다.
- CSV 본문은 객체로 변환하지 않습니다. `String`이나 `Flow<String>`으로 받아 직접 읽으세요.

## 형식 추가하기 {#custom}

XML, YAML 등 다른 형식으로 객체를 주고받으려면 응답에는 `MessageBodyWriter` Vaxel을, 요청에는 `MessageBodyReader` Vaxel을 등록하세요. 핸들러의 `@Produces`와 `@Consumes`에 그 미디어 타입을 지정하세요. 요청 본문이 잘못됐으면 리더에서 `BindingException`을 던져야 400으로 응답합니다.

다음 예제는 `Contact`를 vCard로 변환합니다. `VCardFormatter`는 앱에서 구현하는 타입입니다.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.web.mvc.MessageBodyWriter
import kotlin.reflect.KType

@Component
class VCardWriter(private val cards: VCardFormatter) : MessageBodyWriter {
    override val mediaTypes = listOf("text/vcard")
    override fun supports(type: KType) = type.classifier == Contact::class
    override fun write(value: Any, type: KType, contentType: String): ByteArray =
        cards.format(value as Contact).toByteArray()
}
```

여러 변환기가 같은 형식과 타입을 지원하면 [`@Order`](./di) 값이 작은 쪽을 사용합니다. JSON 변환을 바꾸려면 [`JsonCodec` Vaxel](./json#custom-codec)을 등록하세요. `MessageBodyWriter`나 `MessageBodyReader`에 JSON 타입을 지정하면 앱이 시작되지 않습니다.
