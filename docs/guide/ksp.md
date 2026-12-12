---
description: KSP로 Vaxel 정의, 핸들러 호출 코드, 네이티브 이미지 메타데이터 생성하기
---

# KSP 코드 생성

`vaxcer-ksp`를 적용하면 컴파일할 때 Vaxel 등록과 핸들러 호출에 쓸 코드를 생성합니다. 네이티브 이미지에 필요한 리플렉션 정보도 함께 생성합니다.

| 생성물 | 용도 |
|---|---|
| Vaxel 정의 | 생성된 정의로 Vaxel을 등록합니다. 생성자를 직접 호출할 수 있는 Vaxel은 리플렉션 없이 생성합니다 |
| 핸들러 호출 코드 | 요청을 처리할 때 `Method.invoke`를 거치지 않고 핸들러 함수를 직접 호출합니다 |
| 네이티브 이미지 메타데이터 | [네이티브 이미지](./native-image) 빌드에 필요한 리플렉션 정보 |
| SQL 저장소 구현체 | `@Select` 메서드의 인자를 바인딩하고 결과를 단건, 목록 또는 `Flow`로 반환합니다. [SQL 저장소](./data/sql-repositories) |

```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
    id("com.google.devtools.ksp") version "2.3.15"
}

kotlin { jvmToolchain(25) }

dependencies {
    implementation("io.github.vaxcer:vaxcer:1.5.0")
    ksp("io.github.vaxcer:vaxcer-ksp:1.5.0")
}
```

Gradle 설정을 추가한 뒤 앱을 시작하세요. 애플리케이션 코드는 그대로 쓸 수 있습니다. 아래 로그에서는 Vaxel 정의 12개를 불러왔고, 핸들러 8개 모두 생성된 호출 코드를 사용합니다.

```text
Using 12 generated Vaxel definitions; skipping classpath scanning
Registered 8 handlers, 8 with generated invokers
```

## 규칙

- KSP는 [SQL 저장소](./data/sql-repositories)의 이름 파라미터에 대응하는 인자가 없거나 사용하지 않는 인자가 있으면 컴파일 오류를 보고합니다. 데이터베이스 문법에 따라 해석이 달라지는 이름은 저장소를 생성할 때 검사합니다.
- 생성 코드를 사용할 때도 Vaxel의 등록 조건, `@Value`, 설정 바인딩, 주입 후보 선택에는 리플렉션 방식과 같은 규칙이 적용됩니다.
- 컴포넌트가 있는 모듈마다 KSP를 적용하세요. 스캔 대상 패키지에서 생성된 Vaxel 정의를 찾으면 클래스패스 스캔을 생략합니다.
- KSP가 생성자나 핸들러를 직접 호출하는 코드를 만들 수 없으면 해당 Vaxel이나 핸들러에 리플렉션을 사용합니다. Gradle의 `--info` 옵션으로 KSP 태스크를 실행하면 로그에서 이유를 확인할 수 있습니다.
  - Vaxel 생성자가 `private` 또는 `protected`이거나 파라미터에 기본값이나 `vararg`가 있으면 리플렉션으로 Vaxel을 생성합니다. 주 생성자 없이 생성자가 여러 개인 클래스도 마찬가지입니다.
  - 생성자나 `@Vaxel` 팩토리가 `Store<Order>`처럼 타입 인자를 지정한 Vaxel을 주입받으면 생성된 정의는 해당 컴포넌트를 리플렉션으로 등록합니다. 컨테이너는 `Store` 타입으로 후보를 찾습니다. 타입 인자가 다른 구현을 함께 등록했다면 `@Qualifier`로 원하는 Vaxel의 이름을 지정하세요. `List<Store<Order>>`에는 클래스 선언에서 `Store<Order>`를 구현하는 Vaxel만 주입합니다. 컨테이너는 타입 인자가 다른 후보를 이 목록을 위해 생성하지 않습니다. `Store<Order>`처럼 제네릭 타입을 반환하는 `@Vaxel` 팩토리는 생성한 객체의 클래스로 확인합니다. `@Qualifier`로 고른 Vaxel도 타입 인자를 확인합니다. `@Qualifier`가 없을 때 `MemoryStore<T>`처럼 타입 파라미터가 남은 클래스가 후보에 있으면 컨테이너 초기화가 실패합니다.
  - 핸들러가 `private` 또는 `protected`이거나 타입 변수 또는 `vararg`를 쓰면 리플렉션으로 호출합니다. 기본값이 있는 파라미터가 4개 이상일 때도 마찬가지입니다.
  - 기본값이 있는 핸들러와 이름이 같은 함수가 컨트롤러에 있으면 해당 핸들러를 리플렉션으로 호출합니다. 상속한 함수와 라우트로 등록하지 않은 함수도 포함됩니다.

## vaxcer.di.mode

| 값 | 동작 |
|---|---|
| `auto` (기본) | 생성 정의가 있으면 쓰고, 없으면 스캔 |
| `generated` | 생성 정의만. 없으면 시작 실패 |
| `reflection` | 클래스패스를 스캔하고 리플렉션으로 Vaxel을 등록합니다. 생성 코드 사용 여부에 따른 동작 차이를 확인할 때 쓸 수 있습니다 |

## 옵션

생성 클래스의 기본 이름에는 패키지 이름과 해시가 들어갑니다. 모듈 식별자를 직접 지정하려면 `vaxcer.module` 옵션을 사용하세요.

```kotlin
ksp { arg("vaxcer.module", "orders") }
```
