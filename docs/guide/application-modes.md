---
description: HTTP 포트를 열지 않고 워커 또는 일회성 작업 실행하기
---

# 애플리케이션 실행 모드

Kafka 소비자처럼 계속 실행할 작업에는 워커 모드를 사용하세요. 한 번 실행하고 종료하는 작업에는 `runVaxcerContext`를 사용하세요.

| 진입점 | HTTP 서버 | 워커 시작 시점 |
| --- | --- | --- |
| `runVaxcer<App>()` | 시작 | 서버가 포트를 연 후 |
| `runVaxcer<App> { mode = ApplicationMode.WORKER }` | 시작하지 않음 | 컨테이너 초기화 후 |
| `runVaxcerContext<App> { … }` | 시작하지 않음 | 시작하지 않음 |

## 워커만 시작하기

기존 앱의 `main`을 다음과 같이 변경하세요. [백그라운드 작업](./background-jobs)과 메시지 소비자를 포함해 등록된 모든 `ApplicationWorker`를 시작합니다.

```kotlin
import org.vaxcer.ApplicationMode
import org.vaxcer.runVaxcer

class App

fun main() {
    runVaxcer<App> {
        mode = ApplicationMode.WORKER
    }.awaitTermination()
}
```

워커 모드에서 `app.serverOrNull`은 `null`입니다. `app.server`나 `app.port`에 접근하면 `IllegalStateException`이 발생합니다.

`stop()`을 호출하면 시작한 워커에 역순으로 `beginShutdown()`을 호출합니다. HTTP 서버가 있으면 서버를 중지합니다. 이어서 워커에 역순으로 `stop()`을 호출한 후 컨테이너를 닫습니다. 시작 도중 실패한 워커도 정리 대상입니다.

## 일회성 작업 실행하기

```kotlin
import org.vaxcer.runVaxcerContext

class App

suspend fun main() {
    runVaxcerContext<App>(configure = { profiles("batch") }) {
        println(environment.activeProfiles)
    }
}
```

블록 안에서 `get<CleanupService>()`처럼 서비스를 조회하세요. 모든 실행 방식에서 같은 프로필, 설정 우선순위와 Vaxel 등록 규칙을 사용합니다. 컨테이너 초기화 시 모든 Vaxel을 생성하므로 활성화한 Flyway 마이그레이션도 실행됩니다.

블록을 마치거나 예외 또는 취소로 빠져나가면 컨테이너를 닫습니다. 스트림 수집처럼 서비스가 필요한 작업은 블록 안에서 마치세요.

기본적으로 `runVaxcerContext`와 [독립 셸](./shell)의 `runShell`은 JVM 종료 훅을 등록합니다. JVM이 종료를 시작하면 실행 중인 작업을 취소하고 최대 5초 기다린 뒤 컨테이너를 닫습니다. 작업이 먼저 끝나면 훅을 제거합니다. 종료를 직접 관리하려면 `configure` 블록에서 `installShutdownHook = false`로 설정하세요.

서비스를 생성하기 전에 등록 정보를 읽으려면 `withPreparedVaxcerContext(App::class) { … }`를 사용하세요. 블록 안에서 `vaxelDefinitions`를 조회하고, 서비스가 필요할 때 `refresh()`를 호출하세요. 블록을 벗어나면 컨테이너가 닫힙니다.
