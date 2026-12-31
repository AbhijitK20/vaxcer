---
description: KSP로 Vaxel 정의, 핸들러 호출 코드, 네이티브 이미지 메타데이터 생성하기
---

# KSP 코드 생성

`vaxcer-ksp`를 적용하면 컴파일할 때 다음 코드를 생성합니다. 라우트와 의존성의 오류도 컴파일할 때 찾습니다. KSP는 Kotlin Symbol Processing의 약자입니다.

| 생성물 | 용도 |
|---|---|
| Vaxel 정의 | 클래스패스를 스캔하지 않고 Vaxel을 등록합니다. 생성자를 직접 호출할 수 있으면 리플렉션 없이 생성합니다 |
| 핸들러 호출 코드 | 리플렉션 없이 핸들러 함수를 직접 호출합니다 |
| 네이티브 이미지 메타데이터 | [네이티브 이미지](./native-image) 빌드에 필요한 리플렉션 정보를 제공합니다 |
| SQL 저장소 구현체 | `@Select` 메서드의 인자를 바인딩하고 결과를 단건, 목록 또는 `Flow`로 반환합니다. [SQL 저장소](./data/sql-repositories) |

`build.gradle.kts`에 KSP 플러그인과 프로세서를 추가하세요. 앱 코드는 그대로 쓸 수 있습니다.

```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
    id("com.google.devtools.ksp") version "2.3.16"
}

kotlin { jvmToolchain(25) }

dependencies {
    implementation("org.vaxcer:vaxcer:1.5.0")
    ksp("org.vaxcer:vaxcer-ksp:1.5.0")
}
```

앱을 시작하면 생성된 코드를 얼마나 사용하는지 로그에 표시됩니다. 다음 예에서는 핸들러 8개가 모두 생성된 호출 코드를 사용합니다.

```text
Using 12 generated Vaxel definitions; skipping classpath scanning
Registered 8 handlers, 8 with generated invokers
```

## 컴파일 시점 검증 {#validation}

KSP는 다음 오류를 발견하면 소스 위치와 원인을 표시하고 빌드를 중단합니다.

- 컨트롤러의 `@PathVariable`이 클래스와 메서드의 경로를 합친 결과에 없습니다. 예를 들어 `/users/{id}`에서 인자 이름이 `userId`라면 `@PathVariable("id") userId: Long`으로 지정하세요. 사용하지 않는 경로 변수는 인자에서 생략해도 됩니다.
- 같은 모듈과 패키지에서 조건 없이 등록되는 컨트롤러 핸들러 두 개가 같은 HTTP 메서드, 경로, `@ApiVersion` 값을 사용합니다. 경로 변수의 이름만 바꿔도 같은 경로입니다. 오류는 두 선언을 모두 가리킵니다.
- 컨트롤러나 HTTP 클라이언트의 함수에 붙인 `@RequestMapping`에 HTTP 메서드가 없거나 `method` 값이 `HttpMethod`에 없습니다. 대소문자는 구분하지 않습니다. 예를 들어 `"get"`은 허용하지만 `"GEET"`는 오류입니다.
- [HTTP 클라이언트](./http-client)의 메서드에 매핑이 없거나 여러 개입니다. HTTP 메서드도 하나만 지정해야 합니다. 경로 변수는 모두 바인딩해야 하며 `@RequestBody`는 최대 하나만 사용할 수 있습니다.
- `@Vaxel` 팩토리 메서드가 `suspend` 함수이거나 `null`을 허용하는 타입을 반환합니다.
- [SQL 저장소](./data/sql-repositories)의 이름 파라미터에 대응하는 인자가 없거나 사용하지 않는 인자가 있습니다. 데이터베이스 문법에 따라 해석이 달라지는 이름은 저장소를 생성할 때 검사합니다.

다음 라우트의 충돌은 앱을 시작할 때 검사합니다.

- 서로 다른 패키지나 모듈에 있는 라우트
- 프로필이나 설정값에 따라 등록되는 컨트롤러의 라우트
- 코드로 추가한 라우트

## 앱 빌드에서 컴포넌트 모듈 검사하기 {#module-checks}

컴포넌트가 있는 모듈마다 KSP를 적용하세요. 앱은 스캔할 패키지에서 생성된 Vaxel 정의를 하나라도 찾으면 클래스패스를 스캔하지 않습니다. 모듈 하나에 KSP를 빠뜨리면 그 모듈의 컨트롤러와 서비스는 등록되지 않습니다.

빌드할 때 누락을 찾으려면 각 컴포넌트 모듈에 고유한 ID를 지정하세요. 다음은 `orders` 모듈의 설정입니다. `payments` 모듈에는 `payments`를 지정합니다.

```kotlin
// orders/build.gradle.kts
ksp { arg("vaxcer.module", "orders") }
```

앱 모듈에도 같은 플러그인과 프로세서를 적용하세요. 컴포넌트 모듈을 의존성에 추가하고 ID를 `vaxcer.requiredModules`에 나열합니다. DTO만 있는 모듈은 목록에서 빼세요.

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(project(":orders"))
    implementation(project(":payments"))
}

ksp {
    arg("vaxcer.requiredModules", "orders,payments")
}
```

목록에 있는 모듈의 생성 코드를 찾지 못하면 KSP가 모듈 ID를 표시하고 빌드를 중단합니다. 의존성, 프로세서, 모듈 ID를 확인한 뒤 그 모듈을 다시 빌드하세요.

### 필수 생성자 인자 검사하기

필수 Vaxel의 누락과 순환 의존성을 컴파일할 때 찾으려면 앱 모듈의 `vaxcer.closedPackages`에 검사할 패키지를 지정하세요. 하위 패키지도 함께 검사합니다.

```kotlin
ksp { arg("vaxcer.closedPackages", "shop.orders,shop.payments") }
```

앱이 전체를 스캔하고, 앱과 `vaxcer.requiredModules`의 모듈에서만 Vaxel을 등록하는 패키지를 지정해야 합니다. 코드나 다른 모듈에서 Vaxel을 등록하는 타입이 있으면 그 패키지를 제외하세요. 포함하면 실제로는 있는 Vaxel을 누락으로 보고할 수 있습니다.

오류에는 생성자 인자와 의존성 경로가 표시됩니다. KSP는 기본값이 없고 `null`을 허용하지 않는 생성자 인자를 검사합니다. 다음은 검사하지 않으므로 앱을 시작할 때 확인하세요.

- 제네릭 타입, `@Value`, `vararg` 인자
- 등록 조건이나 후보 선택에 따라 결과가 달라지는 의존성
- `@Vaxel` 팩토리 메서드의 인자

## 리플렉션을 사용하는 코드 {#규칙}

KSP가 생성자나 핸들러를 직접 호출하는 코드를 만들 수 없으면 해당 Vaxel이나 핸들러에만 리플렉션을 사용합니다. 등록 조건, `@Value`, 설정 바인딩, 주입 후보 선택 규칙은 두 방식에서 같습니다.

| 대상 | 리플렉션을 사용하는 경우 |
|---|---|
| Vaxel | 클래스나 생성자가 `private` 또는 `protected`이거나 생성자 파라미터에 기본값이나 `vararg`가 있음 |
| Vaxel | 생성자나 `@Vaxel` 팩토리가 `Store<Order>`처럼 [타입 인자가 있는 Vaxel](#generic-types)을 주입받음 |
| 핸들러 | 함수나 컨트롤러 클래스가 `private` 또는 `protected`이거나 타입 변수를 사용함 |
| 핸들러 | `vararg` 파라미터가 있거나 기본값이 있는 파라미터가 4개 이상임 |
| 핸들러 | 기본값이 있는 파라미터를 받고, 컨트롤러에 이름이 같은 함수가 더 있음. 상속한 함수와 라우트가 아닌 함수도 포함 |

주 생성자 없이 생성자가 여러 개인 클래스는 Vaxel로 등록할 수 없습니다. KSP를 적용해도 앱을 시작할 때 실패하므로 주 생성자를 선언하세요.

리플렉션을 사용한 이유는 KSP 태스크의 `info` 로그에서 확인하세요.

```bash
./gradlew kspKotlin --rerun --info
```

### 제네릭 타입 주입하기 {#generic-types}

이 규칙은 KSP를 적용하지 않은 앱에도 똑같이 적용됩니다.

`Store<Order>`를 주입받으면 컨테이너는 타입 인자를 구분하지 않고 `Store` 타입의 Vaxel을 찾습니다. 타입 인자가 다른 구현을 함께 등록했다면 `@Qualifier`로 Vaxel 이름을 지정하세요.

`List<Store<Order>>`에는 `Store<Order>`를 구현한 클래스의 Vaxel만 들어갑니다. `@Qualifier`로 고른 Vaxel도 타입 인자가 다르면 제외합니다. `@Vaxel` 팩토리가 `Store<Order>`를 반환하면 반환 타입 대신 생성한 객체의 클래스를 확인합니다. 그 클래스가 `MemoryStore<T>`처럼 타입 파라미터를 가지면 타입 인자를 확인할 수 없어 앱 시작에 실패합니다. 이때는 타입 인자를 고정한 클래스를 선언하거나 `@Qualifier`로 Vaxel을 지정하세요.

## 설정 키를 도구에서 읽기 {#configuration-metadata}

`vaxcer-ksp`는 `@ConfigurationProperties`가 선언된 모듈에 `META-INF/vaxcer/configuration-metadata.json`을 생성합니다. vaxcer 모듈도 같은 경로에 내장 설정 키를 제공합니다. 편집기 같은 도구에서 `classLoader.getResources("META-INF/vaxcer/configuration-metadata.json")`로 모든 모듈의 파일을 열고 `properties` 목록을 합치세요.

```kotlin
@ConfigurationProperties("payment")
data class PaymentProperties(
    val apiUrl: String,
    val retry: Retry = Retry(),
) {
    data class Retry(val maxAttempts: Int = 3)
}
```

이 클래스에서는 다음 항목이 생성됩니다. `payment.retry` 항목은 생략했습니다.

```json
{
  "version": 1,
  "properties": [
    {"name": "payment.api-url", "type": "kotlin.String", "required": true, "nullable": false, "hasDefault": false},
    {"name": "payment.retry.max-attempts", "type": "kotlin.Int", "required": false, "nullable": false, "hasDefault": true}
  ]
}
```

- `required`가 `true`이면 객체를 바인딩할 때 이 키가 필요합니다. 기본값이 있거나 `null`을 허용하면 `false`입니다. 컬렉션, 맵, 모든 생성자 인자를 생략할 수 있는 중첩 객체도 `false`입니다.
- `nullable`은 `null` 허용 여부, `hasDefault`는 기본값의 존재 여부입니다. 기본값과 설정 파일, 환경 변수의 실제 값은 기록하지 않습니다.
- `name`에서 `[]`는 목록 원소, `.*`는 맵의 임의 키입니다. 예를 들어 `servers[].host`는 `servers[0].host`와 같은 경로를 나타냅니다.
- `type`에는 타입 인자도 들어갑니다. 열거형이면 `enumValues`에 상수 이름이 추가됩니다.
- `description`에는 프로퍼티의 KDoc이나 클래스 KDoc의 `@property`, `@param` 설명이 들어갑니다. 설명이 없으면 필드를 생략합니다.
- 도구는 지원하는 `version`의 파일만 처리하고 모르는 필드는 무시하세요. 기존 필드의 의미나 구조가 달라지면 `version`이 올라갑니다.

## vaxcer.di.mode

`profile.toml`의 `vaxcer.di.mode`로 생성 코드를 사용할지 정합니다.

| 값 | 동작 |
|---|---|
| `auto` (기본값) | 생성된 정의가 있으면 사용하고, 없으면 클래스패스를 스캔합니다 |
| `generated` | 생성된 정의만 사용합니다. 없으면 앱 시작에 실패합니다 |
| `reflection` | 클래스패스를 스캔하고 리플렉션으로 Vaxel을 등록하고 핸들러를 호출합니다. 생성 코드가 문제의 원인인지 확인할 때 사용하세요 |

## 옵션

다음 옵션은 `build.gradle.kts`의 `ksp { arg("이름", "값") }`으로 지정합니다.

| 옵션 | 기본값 | 설명 |
|---|---|---|
| `vaxcer.module` | 패키지 이름과 해시로 만든 이름 | 생성 클래스의 이름에 쓸 모듈 ID. [모듈 검사](#module-checks)를 하려면 지정해야 합니다 |
| `vaxcer.requiredModules` | 없음 | 생성 코드가 있어야 하는 모듈 ID를 쉼표로 구분한 목록 |
| `vaxcer.closedPackages` | 없음 | 생성자 인자를 검사할 패키지를 쉼표로 구분한 목록 |
