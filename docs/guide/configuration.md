---
description: 설정 파일 위치, 프로필, 우선순위, @ConfigurationProperties, @Value
---

# 설정

파일, 환경 변수, 시스템 프로퍼티, 코드로 앱을 설정하고 그 값을 앱에서 읽을 수 있습니다. vaxcer가 읽는 설정은 `vaxcer` 아래에 두세요. 앱에서 정의한 설정은 `app`이나 `payment`처럼 원하는 경로에 두면 됩니다.

## 소스와 우선순위

같은 키를 여러 곳에 지정하면 아래 목록에서 가장 위에 있는 값을 사용합니다.

1. 코드: `runVaxcer<App> { port = 9090 }`, `properties("key" to value)`
2. 시스템 프로퍼티: `-Dvaxcer.server.port=9090`
3. 환경 변수: `VAXCER_SERVER_PORT=9090`
4. 프로필 파일: `profile-{profile}.{toml,yaml,yml,json,xml}`. 여러 프로필을 켜면 나중에 지정한 프로필의 값이 우선합니다.
5. 기본 파일: `profile.{toml,yaml,yml,json,xml}`

기본 파일과 각 프로필 파일은 클래스패스, 실행 디렉터리(`./`), `./config/` 순서로 읽습니다. 예를 들어 `./profile.toml`과 `./config/profile.toml`에서 같은 키를 지정하면 `./config/`의 값이 우선합니다.

같은 위치에 여러 형식의 파일이 있으면 `toml`, `yaml`(`.yaml`, `.yml`), `json`, `xml` 순서로 우선합니다. 예를 들어 `profile.toml`과 `profile.json`에 같은 키가 있으면 `profile.toml`의 값을 사용합니다.

이전 이름인 `application.toml`과 `application-{profile}.toml`도 읽습니다. 이때 시작하면서 `WARN` 로그를 남깁니다. 같은 위치에 있으면 `profile` 파일의 값이 `application` 파일의 값보다 우선합니다. 위치가 다르면 위치 순서를 따르므로 `./config/application.toml`이 클래스패스의 `profile.toml`보다 우선합니다.

목록은 우선순위가 가장 높은 곳의 값만 사용하고 다른 곳의 원소와 합치지 않습니다. 맵(`Map<String, String>`)은 항목별로 합칩니다. 프로필 파일에서 지정한 항목만 바뀌고 나머지는 기본 파일의 값을 사용합니다. 키에 점이 들어가면 `"compression.type" = "lz4"`처럼 따옴표로 감싸세요.

## 프로필

프로필을 켜려면 기본 파일에 `vaxcer.profiles.active = ["prod", "eu"]`를 지정하세요. 쉼표로 구분한 문자열이나 환경 변수 `VAXCER_PROFILES_ACTIVE=prod,eu`도 사용할 수 있습니다. 프로필 파일 안에 쓴 `vaxcer.profiles.active`는 다른 프로필을 켜지 않습니다.

코드에서 `profiles("prod")`로 지정한 프로필은 `vaxcer.profiles.active`로 켠 프로필과 함께 적용됩니다. 프로필끼리는 나중에 적용한 값이 우선합니다. vaxcer는 코드에서 지정한 프로필을 먼저 적용하므로, 같은 키가 있으면 `vaxcer.profiles.active`로 켠 프로필 파일의 값을 사용합니다.

## 키 이름

설정 파일에서 `max-content-length`, `maxContentLength`, `MAX_CONTENT_LENGTH`는 같은 키입니다.

### 알 수 없는 키 경고

앱을 시작할 때 vaxcer는 [설정 메타데이터](./ksp#configuration-metadata)에 선언된 그룹의 키를 검사합니다. 예를 들어 `profile.toml`에서 `vaxcer.health.enabled`를 `vaxcer.health.enabld`로 잘못 입력하면 다음 경고가 표시됩니다.

```text
Unknown property 'vaxcer.health.enabld' in classpath:profile.toml. Did you mean 'vaxcer.health.enabled'?
```

같은 그룹에 가장 비슷한 키가 하나 있으면 그 키를 제안합니다. 경고에 설정값은 표시하지 않습니다. 오타를 자동으로 고치지는 않으므로 위 예에서는 헬스 체크가 기본값대로 켜집니다.

메타데이터가 없는 앱 설정 그룹, 맵 키, 목록 인덱스는 검사하지 않습니다. `[vaxcer.env]`에서는 환경 변수 이름을 검사하지 않고 설정 키만 검사합니다. 목록 이름의 오타는 파일마다 한 번만 경고합니다.

설정 키가 없어서 기본 Vaxel을 등록하지 않은 모듈은 [DevTools의 `modules` 명령](./devtools)으로 확인하세요.

### 환경 변수 이름

경로의 점(`.`)을 밑줄(`_`)로 바꾸고 하이픈을 뺀 뒤 대문자로 쓰세요. 밑줄 하나가 경로 한 단계를 구분합니다.

| 환경 변수 | 읽어 오는 설정 키 |
|---|---|
| `VAXCER_SERVER_MAXCONTENTLENGTH` | `vaxcer.server.max-content-length` |
| `VAXCER_SERVER_MAX_CONTENT_LENGTH` | `vaxcer.server.max.content.length` |
| `APP_SERVERS_0_HOST` | `app.servers[0].host` |

경로에서 숫자만 있는 부분은 목록 인덱스로 읽습니다.

### 환경 변수 이름 지정 {#env-bindings}

`DB_PASSWORD`처럼 이름이 정해진 환경 변수를 읽으려면 `profile.toml`이나 프로필 파일의 `[vaxcer.env]`에 설정 키와 환경 변수 이름을 지정하세요. 다음 예제는 `DB_PASSWORD`에서 데이터베이스 비밀번호를 읽습니다.

```toml
[vaxcer.env]
"vaxcer.data.datasource.password" = { name = "DB_PASSWORD", literal = true, ignore-blank = true }
```

TOML에서는 설정 키 전체를 따옴표로 묶으세요. YAML과 JSON에서는 `vaxcer.env` 아래의 키로, XML에서는 `<vaxcer><env>` 아래의 `<entry key="..." name="..."/>`로 지정합니다.

`literal = true`이면 `${...}`를 치환하지 않습니다. 비밀번호가 `x${EXAMPLE}y`이면 다른 설정에서 이 키를 참조해도 `x${EXAMPLE}y`를 그대로 받습니다. 생략하면 다른 설정값처럼 [치환](#치환)합니다.

`DB_PASSWORD`가 없으면 파일의 값이나 생성자의 기본값을 사용합니다. 값이 없는 필수 설정을 읽으면 오류가 발생합니다. `ignore-blank = true`이면 빈 문자열과 공백뿐인 값도 환경 변수가 없는 것으로 처리합니다.

환경 변수 이름을 지정한 키에는 `VAXCER_DATA_DATASOURCE_PASSWORD`처럼 키에서 만든 이름을 적용하지 않습니다. 코드나 시스템 프로퍼티에서 지정한 값은 환경 변수보다 우선합니다. 여러 파일에서 같은 키의 환경 변수를 지정하면 우선순위가 가장 높은 파일의 `name`, `literal`, `ignore-blank`만 사용합니다.

### TOML 목록과 인덱스

TOML에서 문자열 목록은 `hosts = ["a", "b"]`로 지정하세요. 객체 목록은 원소마다 `[[servers]]` 테이블을 추가하세요. YAML과 JSON에서는 기본 배열 문법을 사용합니다. 코드에서 첫 번째 원소의 호스트를 읽을 때는 `servers[0].host`를 사용합니다.

XML에서는 `<profile>` 같은 루트 원소 아래에 같은 태그를 반복하세요. 원소가 하나뿐인 객체 목록에는 `list="true"`를 붙이세요. 점(`.`)이 들어간 맵 키는 `<entry key="compression.type">lz4</entry>`로 씁니다.

설정 경로의 대괄호는 인덱스나 맵 키를 나타냅니다. 파일에 `"items[0]"`처럼 대괄호가 들어간 이름을 키로 쓰면 시작할 때 오류가 발생합니다. 오류 메시지에 파일과 위치가 표시됩니다.

## 치환

값 안에서 `${key}`나 `${key:기본값}`으로 다른 키나 환경 변수를 참조합니다.

```toml
[vaxcer.data.datasource]
password = "${DB_PASSWORD}"

[app]
base-url = "https://${APP_HOST:localhost}:8080"
```

코드로 비밀번호나 토큰을 전달하려면 `runVaxcer` 안에서 `literalProperties("vaxcer.data.datasource.password" to password)`를 호출하세요. 예를 들어 비밀번호가 `a${key}b`이면 다른 설정에서 이 키를 참조해도 `a${key}b`를 그대로 받습니다. 앞서 `properties`나 `literalProperties`로 지정한 값을 바꾸려면 두 호출에서 키를 똑같이 쓰세요.

## @ConfigurationProperties

접두사가 같은 설정값을 데이터 클래스 하나로 묶어 주입받을 수 있습니다. vaxcer는 `payment` 아래의 값을 주 생성자에 전달하고 만든 객체를 Vaxel로 등록합니다.

```kotlin
import org.vaxcer.core.ConfigurationProperties
import java.math.BigDecimal
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@ConfigurationProperties("payment")
data class PaymentProperties(
    val apiUrl: String,                         // payment.api-url, required
    val timeout: Duration = 3.seconds,          // Optional
    val retry: Retry = Retry(),                 // payment.retry.*
    val currencies: List<String> = listOf("KRW"),
    val fees: Map<String, BigDecimal> = emptyMap(),
) {
    data class Retry(val maxAttempts: Int = 3, val backoff: Duration = 200.milliseconds)
}
```

```toml
[payment]
api-url = "https://pay.example.com"
timeout = "5s"
currencies = ["KRW", "USD"]

[payment.retry]
max-attempts = 5
```

- 필수 설정값이 없거나 값을 변환할 수 없으면 앱을 시작할 때 오류가 발생합니다. 오류 메시지에는 전체 키 경로(`payment.retry.max-attempts`)가 표시됩니다.
- 값을 생략하면 생성자에 선언한 기본값을 사용합니다. 기본값이 없고 파라미터가 널 허용 타입이면 `null`을 전달합니다.
- 설정값에는 요청 파라미터와 같은 [문자열 변환 규칙](./controllers#문자열-변환)을 적용합니다. 중첩 데이터 클래스와 `List`, `Set`, `Map`도 쓸 수 있습니다.

## @Value

설정값 하나를 생성자 파라미터로 주입받을 수 있습니다. 문자열의 일부만 설정값으로 치환할 수도 있습니다.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.core.Value

@Component
class Greeter(
    @Value("\${app.greeting:hello}") private val greeting: String,
    @Value("\${app.hosts:a,b}") private val hosts: List<String>,     // Comma-separated values
    @Value("v\${app.version}") private val label: String,
)
```

## 코드에서 읽기

코드에서 값을 읽으려면 `application.environment`나 주입받은 `Environment`에서 키를 조회하세요.

```kotlin
val port: String? = environment["vaxcer.server.port"]
```

## 서버 설정은 코드가 우선

운영에서 환경 변수로 포트를 바꾸려면 `runVaxcer { port = 0 }`처럼 코드에 지정한 포트를 빼세요. 코드에 값이 있으면 설정 파일이나 환경 변수를 바꿔도 그 값을 사용합니다.

모든 설정 키와 기본값은 [설정 레퍼런스](/reference/configuration)를 참고하세요.
