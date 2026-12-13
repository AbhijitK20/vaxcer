---
description: 고정 지연 또는 cron 식으로 반복 작업을 등록하는 방법
---

# 백그라운드 작업

작업을 마칠 때마다 일정 시간 기다리려면 `fixedDelayWorker`를 사용하세요. 매일 새벽 3시처럼 실행 시각이 정해져 있으면 `cronWorker`를 사용하세요.

`@Configuration` 클래스에서 `@Vaxel`을 붙인 함수로 워커를 등록하세요. 아래 두 예시는 앱에서 제공하는 `Cache.removeExpired()`를 호출합니다.

## 작업이 끝난 뒤 일정 시간 기다리기 {#fixed-delay-jobs}

다음 워커는 시작하고 5초 뒤에 처음으로 캐시를 정리합니다. 이후에는 정리가 끝난 시점부터 1분을 기다렸다가 다시 실행합니다.

```kotlin
import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.fixedDelayWorker
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Configuration
class CacheJobs {
    @Vaxel
    fun cleanup(cache: Cache): ApplicationWorker =
        fixedDelayWorker("cache-cleanup", interval = 1.minutes, initialDelay = 5.seconds) {
            cache.removeExpired()
        }
}
```

`initialDelay`를 생략하면 워커가 시작할 때 바로 실행합니다. 두 값은 모두 유한해야 합니다. `interval`은 0보다 커야 하고 `initialDelay`는 0 이상이어야 합니다.

## 지정한 시각에 실행하기 {#cron-jobs}

다음 워커는 매일 한국 시간 새벽 3시에 만료된 캐시를 정리합니다. `zone`을 생략하면 UTC를 사용합니다.

```kotlin
import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.cronWorker
import java.time.ZoneId

@Configuration
class NightlyJobs {
    @Vaxel
    fun nightlyCleanup(cache: Cache): ApplicationWorker =
        cronWorker("nightly-cleanup", expression = "0 3 * * *", zone = ZoneId.of("Asia/Seoul")) {
            cache.removeExpired()
        }
}
```

워커는 시작한 시각보다 뒤에 있는 첫 일치 시각에 작업을 실행합니다. 예제의 워커를 한국 시간 03:00:10에 시작하면 첫 실행은 다음 날 03:00입니다. 앱이 꺼져 있거나 이전 작업이 끝나지 않아 놓친 회차는 건너뜁니다.

일광 절약 시간 전환으로 사라진 현지 시각은 건너뜁니다. 같은 현지 시각이 두 번 오면 두 번 모두 실행할 수 있습니다. 지정한 시간대에서 앞으로 일치하는 시각이 없으면 워커가 경고를 기록하고 종료합니다.

## cron 식 {#cron-expressions}

다섯 필드를 다음 순서로 쓰고 공백으로 구분하세요.

| 분 | 시 | 일 | 월 | 요일 |
| --- | --- | --- | --- | --- |
| 0–59 | 0–23 | 1–31 | 1–12 | 0–7 (0과 7은 일요일) |

`*`는 모든 값을 뜻합니다. `1,3,5`처럼 값을 나열하거나 `1-5`처럼 양 끝을 포함하는 범위를 지정할 수 있습니다. `*` 또는 범위 뒤에 슬래시와 양의 정수를 붙이면 일정 간격으로 값을 고릅니다. 예를 들어 시 필드의 `9-17/2`는 9, 11, 13, 15, 17시를 뜻합니다.

| cron 식 | 실행 시각 |
| --- | --- |
| `*/15 9-17 * * 1-5` | 월요일부터 금요일까지 09:00부터 17:45까지 15분마다 |
| `0 3 1 * 1` | 매월 1일과 매주 월요일 새벽 3시 |

일과 요일 중 어느 한 필드가 `*`로 시작하면 두 조건을 모두 충족해야 합니다. 그 밖에는 둘 중 하나만 맞아도 실행합니다.

문법이 잘못됐거나 가능한 날짜가 없는 식을 등록하면 `IllegalArgumentException`이 발생합니다. 예를 들어 `0 3 31 4 *`는 4월 31일을 지정하므로 등록할 수 없습니다.

## 워커 시작과 종료 {#worker-lifecycle}

기본 모드에서는 서버가 포트를 연 뒤에 워커를 시작합니다. [워커 모드](./application-modes)에서는 컨테이너를 초기화하면 워커를 시작합니다. 앱 인스턴스가 여러 개면 인스턴스마다 작업을 실행합니다. 같은 워커의 실행은 겹치지 않습니다. 작업 중에 예외가 발생하면 워커가 이름과 예외를 로그에 남기고 다음 일정에 다시 실행합니다. 다른 워커는 계속 실행합니다.

앱을 종료하면 대기 중이거나 실행 중인 작업을 취소하고 정리가 끝날 때까지 기다립니다. 작업 안에서는 취소에 응답하는 일시 중단 함수를 사용하세요. 취소에 응답하지 않는 블로킹 호출은 종료를 지연시킬 수 있습니다.
