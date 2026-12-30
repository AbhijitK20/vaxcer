---
description: GitHub 템플릿이나 CLI로 프로젝트를 만들거나 기존 Gradle 앱에 vaxcer를 추가하는 방법
---

# 시작하기

JDK 25를 설치하고 프로젝트를 준비하세요. 빈 디렉터리에서 시작한다면 다음 중 하나로 Gradle이나 Maven 래퍼가 포함된 프로젝트를 만드세요.

- [GitHub 템플릿](./project-templates): `/hello` 예제가 있는 Gradle 또는 Maven 저장소를 만듭니다.
- [CLI](./project-cli): 패키지 이름과 필요한 기능을 지정해 Gradle 프로젝트를 만듭니다.

Gradle 래퍼가 있는 Kotlin/JVM 프로젝트가 있다면 아래 순서로 vaxcer를 추가하고 `/greet/kim`에 요청을 보내세요.

## 의존성

`build.gradle.kts`에 다음 설정을 추가하세요. 도구별 버전은 [지원 범위](#지원-범위)에서 확인하세요.

```kotlin
// build.gradle.kts
plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    application
}

repositories { mavenCentral() }

kotlin { jvmToolchain(25) }
application { mainClass.set("com.example.AppKt") }

dependencies {
    implementation("org.vaxcer:vaxcer:1.5.0")
}
```

배포된 버전은 [Maven Central](https://central.sonatype.com/artifact/org.vaxcer/vaxcer/versions)에서 확인하세요. 아직 배포되지 않은 `main`의 코드를 쓰려면 [로컬 체크아웃을 연결하세요](#build-from-source).

## 첫 애플리케이션

`src/main/kotlin/com/example/App.kt`에 다음 코드를 저장하세요.

```kotlin
package com.example

import kotlinx.serialization.Serializable
import org.vaxcer.core.Service
import org.vaxcer.runVaxcer
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.PathVariable

@Serializable
data class Greeting(val message: String)

@Service
class GreetingService {
    fun greet(name: String) = Greeting("hello, $name")
}

@Controller
class GreetingController(private val service: GreetingService) {
    @GetMapping("/greet/{name}")
    suspend fun greet(@PathVariable name: String): Greeting = service.greet(name)
}

class App

fun main() {
    runVaxcer<App>().awaitTermination()
}
```

`runVaxcer<App>()`은 `App`의 패키지와 하위 패키지에서 컨트롤러와 서비스를 찾습니다. `GreetingController`는 생성자로 `GreetingService`를 받습니다. 직렬화 플러그인은 `@Serializable`을 붙인 `Greeting`의 [JSON 직렬화기](./json)를 생성합니다.

프로젝트 루트에서 서버를 시작하세요.

```bash
./gradlew run
```

시작 로그에 `Netty listening on 0.0.0.0:8080`이 표시되면 다른 터미널에서 `/greet/kim`에 요청을 보내세요. 패키지 이름 변경을 알리는 `WARN` 로그는 앱을 시작할 때마다 나옵니다. 이 로그는 [시작 로그 설정](./startup#entries)에서 끌 수 있습니다.

```bash
curl localhost:8080/greet/kim
```

```json
{"message":"hello, kim"}
```

[데이터베이스](./data/rdb/), [Redis](./redis), [KSP 코드 생성](./ksp)을 사용하려면 각 모듈을 의존성에 추가하세요.

## 설정 파일

`src/main/resources/profile.toml`에 서버 포트를 지정하세요.

```toml
[vaxcer.server]
port = 8081
```

포트의 기본값은 `8080`입니다. 다른 키와 기본값은 [서버 설정 레퍼런스](/reference/configuration#server)에서 확인하세요.

파일과 코드 양쪽에 포트를 지정하면 코드의 값이 우선합니다. 다음 예제는 서버를 `9090`에서 시작합니다.

```kotlin
fun main() {
    runVaxcer<App> {
        port = 9090
    }.awaitTermination()
}
```

## 람다 라우트

`routes` 블록에서 함수로 경로를 등록하세요. 같은 앱에서 컨트롤러와 람다 라우트를 함께 쓸 수 있습니다.

```kotlin
import org.vaxcer.runVaxcer
import org.vaxcer.web.http.HttpResponse

fun main() {
    runVaxcer<App> {
        routes {
            get("/ping") { HttpResponse.ok("pong") }
            prefix("/api") {
                get("/items/{id}") { request -> HttpResponse.ok(request.pathVariable("id")) }
            }
        }
    }.awaitTermination()
}
```

의존성 주입(DI) 컨테이너 없이 람다 라우트만 등록하려면 `vaxcer { }`로 서버를 만드세요.

```kotlin
import org.vaxcer.vaxcer
import org.vaxcer.web.http.HttpResponse

fun main() {
    vaxcer {
        port = 8080
        routes { get("/hello") { HttpResponse.ok("hello") } }
    }.start().awaitTermination()
}
```

## 종료

`SIGTERM`을 받으면 서버는 새 연결을 받지 않습니다. 처리 중인 요청을 기본으로 최대 10초 기다린 뒤 컨테이너를 닫습니다. 대기 시간은 `vaxcer.server.shutdown-grace-period`로 바꾸세요.

코드에서 앱을 종료하려면 `runVaxcer`가 반환한 `VaxcerApplication`의 `stop()`을 호출하세요.

## BOM으로 모듈 버전 관리 {#bom}

여러 vaxcer 라이브러리를 쓴다면 `vaxcer-bom`을 한 번 가져오고 각 라이브러리의 버전을 생략하세요. BOM은 버전만 지정하므로 사용할 라이브러리는 직접 추가하세요.

```kotlin
// build.gradle.kts
dependencies {
    implementation(platform("org.vaxcer:vaxcer-bom:1.5.0"))
    implementation("org.vaxcer:vaxcer")
    implementation("org.vaxcer:vaxcer-data")
    testImplementation("org.vaxcer:vaxcer-test")
}
```

[KSP](./ksp)를 쓰면 `ksp` 구성에도 BOM을 추가하세요. BOM은 프로세서 버전만 관리합니다. KSP Gradle 플러그인의 버전은 `plugins`에서 지정하세요.

```kotlin
dependencies {
    ksp(platform("org.vaxcer:vaxcer-bom:1.5.0"))
    ksp("org.vaxcer:vaxcer-ksp")
}
```

Maven에서는 `dependencyManagement`에서 BOM을 가져오세요.

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.vaxcer</groupId>
      <artifactId>vaxcer-bom</artifactId>
      <version>1.5.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
<dependencies>
  <dependency>
    <groupId>org.vaxcer</groupId>
    <artifactId>vaxcer</artifactId>
  </dependency>
</dependencies>
```

## 개발 스냅샷 {#development-snapshot}

릴리스 전의 변경을 써 보려면 앱의 `build.gradle.kts`에 Maven Central과 스냅샷 저장소를 함께 등록하세요. 아래 설정은 스냅샷 저장소에서 `org.vaxcer` 그룹의 스냅샷만 조회합니다.

```kotlin
repositories {
    mavenCentral()
    maven("https://central.sonatype.com/repository/maven-snapshots/") {
        mavenContent {
            includeGroup("org.vaxcer")
            snapshotsOnly()
        }
    }
}

dependencies {
    implementation("org.vaxcer:vaxcer:<version>-SNAPSHOT")
}
```

`<version>-SNAPSHOT`을 `main`의 [`gradle.properties`](https://github.com/vaxcer/vaxcer/blob/main/gradle.properties)에 있는 `releaseVersion` 값으로 바꾸세요. 다른 vaxcer 모듈에도 같은 버전을 지정하세요. `main`의 변경이 모두 스냅샷으로 배포되지는 않습니다. 필요한 변경이 없으면 [소스에서 빌드하세요](#build-from-source).

## 소스에서 빌드 {#build-from-source}

배포되지 않은 변경을 쓰거나 vaxcer를 직접 수정하려면 앱과 같은 상위 디렉터리에 [vaxcer 저장소](https://github.com/vaxcer/vaxcer)를 복제하세요. 그다음 앱의 `settings.gradle.kts`에 다음 줄을 추가하세요.

```kotlin
includeBuild("../vaxcer")
```

Gradle은 의존성에 적은 버전과 관계없이 vaxcer 모듈을 로컬 소스에서 빌드합니다.

## 로깅 구현체 교체 {#replace-the-logging-provider}

`vaxcer`는 기본으로 Logback을 사용해 콘솔에 `INFO` 이상의 로그를 출력합니다. 로그 수준이나 출력 형식을 바꾸려면 앱에 `src/main/resources/logback.xml`을 추가하세요.

다른 SLF4J 2.x 구현체를 쓰려면 앱의 `build.gradle.kts`에서 Logback을 제외하고 원하는 구현체를 추가하세요. 다음 설정은 앱 실행과 테스트에 `slf4j-simple`을 사용합니다.

```kotlin
configurations.configureEach {
    exclude(group = "ch.qos.logback", module = "logback-classic")
}

dependencies {
    runtimeOnly("org.slf4j:slf4j-simple:2.0.20")
}
```

런타임 클래스패스에는 SLF4J 구현체를 하나만 두세요. `./gradlew dependencies --configuration runtimeClasspath`로 확인할 수 있습니다. 구현체가 여러 개일 때의 동작은 [SLF4J 문서](https://www.slf4j.org/codes.html#multiple_bindings)를 참고하세요.

## 지원 범위

vaxcer를 소스에서 빌드하려면 JDK 25가 필요합니다. 앱은 Java 25 이상에서 실행됩니다.

| 항목 | 범위 | 확인한 버전 |
|---|---|---|
| Java 런타임 | 25 이상 | 25 (CI), 27 (샘플 앱) |
| Kotlin (사용하는 프로젝트의 컴파일러) | 2.4 이상 | 2.4.21, 2.5.0. 2.3 이하는 vaxcer의 Kotlin 메타데이터를 읽지 못해 컴파일에 실패합니다 |
| KSP (`vaxcer-ksp`를 쓸 때) | 2.3.x | 2.3.16 |
| GraalVM (네이티브 이미지) | GraalVM for JDK 25 | Oracle GraalVM 25.0.4, GraalVM Community 25 (CI) |
| 운영체제 | JDK를 실행할 수 있는 운영체제 | Linux, macOS |

다음 표는 vaxcer가 사용하는 의존성 버전입니다. 앱에서 다른 버전을 지정하면 호환성을 확인하세요.

| 라이브러리 | 버전 |
|---|---|
| kotlinx-coroutines | 1.11.0 |
| Netty | 4.2.22.Final |
| kotlinx-serialization-json | 1.13.0 |
| SLF4J | 2.x API. `vaxcer`의 기본 런타임 구현은 Logback입니다. [구현체 교체](#replace-the-logging-provider) |

Linux용 epoll과 macOS용 kqueue 네이티브 라이브러리는 각각 x86_64와 aarch64용으로 제공됩니다. 그 밖의 환경에서는 NIO를 사용합니다.
