---
description: HTTP 포트를 열지 않고 워커 또는 일회성 작업 실행하기
---

# 애플리케이션 실행 모드

HTTP 포트를 열지 않고 Kafka 소비자처럼 계속 실행할 작업에는 워커 모드를 사용하세요. 한 번 실행하고 종료하는 작업에는 `runVaxcerContext`를 사용하세요.

| 진입점 | HTTP 서버 | 워커 시작 시점 |
| --- | --- | --- |
| `runVaxcer<App>()` | 시작 | 서버가 포트를 연 후 |
| `runVaxcer<App> { mode = ApplicationMode.WORKER }` | 시작하지 않음 | 컨테이너 초기화 후 |
| `runVaxcerContext<App> { … }` | 시작하지 않음 | 시작하지 않음 |

## 워커만 시작하기

`main`에서 `mode`를 `ApplicationMode.WORKER`로 지정하세요. vaxcer는 [백그라운드 작업](./background-jobs)과 메시지 소비자를 포함해 등록된 모든 `ApplicationWorker`를 시작합니다.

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

워커 모드에서는 `runVaxcer`가 반환한 `VaxcerApplication`의 `serverOrNull`이 `null`입니다. `server`나 `port`에 접근하면 `IllegalStateException`이 발생합니다. [헬스 체크](./health) 경로도 열리지 않습니다.

앱을 종료하면 vaxcer는 다음 순서로 정리합니다. 워커는 시작한 순서의 반대로 처리합니다.

1. 각 워커의 `beginShutdown()`을 호출합니다.
2. HTTP 서버가 있으면 중지합니다.
3. 각 워커의 `stop()`을 호출합니다.
4. 컨테이너를 닫습니다.

워커가 `start()`에서 실패하면 앱 시작도 실패합니다. 이때 실패한 워커에도 `beginShutdown()`과 `stop()`을 호출합니다.

## 일회성 작업 실행하기

`runVaxcerContext`의 블록에 작업을 작성하세요. 다음 예제는 `batch` 프로필을 켜고 활성 프로필을 출력합니다.

```kotlin
import org.vaxcer.runVaxcerContext

class App

suspend fun main() {
    runVaxcerContext<App>(configure = { profiles("batch") }) {
        println(environment.activeProfiles)
    }
}
```

서비스는 블록 안에서 `get<CleanupService>()`처럼 조회하세요. 프로필, 설정 우선순위, Vaxel 등록 규칙은 `runVaxcer`와 같습니다. 블록을 실행하기 전에 모든 Vaxel을 생성하므로 켜 둔 Flyway 마이그레이션도 실행됩니다.

블록이 끝나거나 예외 또는 취소로 중단되면 컨테이너를 닫습니다. 스트림 수집처럼 서비스가 필요한 작업은 블록 안에서 마치세요.

### 종료 신호 처리하기

작업 중에 JVM이 종료되면 vaxcer는 작업을 취소하고 최대 5초 기다린 뒤 컨테이너를 닫습니다. [독립 셸](./shell)의 `runShell`도 같은 방식으로 종료합니다. 종료를 직접 관리하려면 `configure` 블록에서 `installShutdownHook = false`로 설정하세요.

### 서비스 생성 미루기

서비스를 생성하기 전에 등록 정보를 읽으려면 `withPreparedVaxcerContext(App::class) { … }`를 사용하세요. 블록 안에서 `vaxelDefinitions`를 조회하고, 서비스가 필요할 때 `refresh()`를 호출하세요. 블록이 끝나면 컨테이너를 닫습니다.
