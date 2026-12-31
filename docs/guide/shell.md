---
description: 로컬 셸이나 스크립트에서 vaxcer 앱의 명령 실행하기
---

# 셸 명령

앱의 서비스를 터미널 명령으로 실행하려면 `vaxcer-shell`을 추가하세요. 명령은 앱의 설정, 프로필, 생성자 주입을 그대로 사용합니다. 독립 실행 명령은 HTTP 포트를 열거나 백그라운드 워커를 시작하지 않습니다.

아래 예제는 `application` 플러그인과 [직렬화 플러그인](./json)을 적용한 프로젝트를 기준으로 합니다.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-shell:1.5.0")
}
```

## 명령 선언하기

앱 클래스와 같은 패키지나 그 하위 패키지에 `@ShellComponent` 클래스를 만들고, 명령으로 사용할 공개 함수에 `@Command`를 붙이세요. `user`와 `user list`처럼 앞부분이 같은 명령을 함께 등록하면 입력과 가장 길게 일치하는 명령을 실행합니다.

```kotlin
package com.example

import org.vaxcer.core.Service
import org.vaxcer.shell.Argument
import org.vaxcer.shell.Command
import org.vaxcer.shell.Option
import org.vaxcer.shell.ShellComponent
import org.vaxcer.shell.runShell
import kotlin.system.exitProcess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.serialization.Serializable

class App

@Serializable
data class User(val id: Long, val name: String)

@Service
class Users {
    private val users = listOf(User(1, "Kim"), User(2, "Lee"))

    suspend fun find(id: Long): User = users.first { it.id == id }
    fun list(limit: Int): Flow<User> = users.take(limit).asFlow()
}

@ShellComponent
class UserCommands(private val users: Users) {
    @Command("user find", description = "Find a user by ID")
    suspend fun find(@Argument id: Long): User = users.find(id)

    @Command("user list")
    fun list(@Option limit: Int = 20): Flow<User> = users.list(limit)
}

fun main(args: Array<String>) {
    exitProcess(runShell<App>(args))
}
```

## 명령 한 번 실행하기

예제를 `App.kt`에 저장했다면 메인 클래스를 `com.example.AppKt`로 지정하세요. `installDist`로 실행 스크립트를 만든 뒤 명령을 실행합니다. `demo`는 Gradle 프로젝트 이름으로 바꾸세요. Windows에서는 `gradlew.bat`와 `build\install\demo\bin\demo.bat`를 사용하세요.

```console
$ ./gradlew installDist
$ build/install/demo/bin/demo user find 1 --format json
{"id":1,"name":"Kim"}
$ build/install/demo/bin/demo user list --limit 2
{"id":1,"name":"Kim"}
{"id":2,"name":"Lee"}
```

명령을 실행하면 모든 Vaxel을 생성하므로 켜 둔 데이터베이스 마이그레이션도 실행됩니다. `--help`나 `user list --help`는 서비스를 생성하지 않고 도움말만 출력합니다.

### 인자와 옵션 받기

- `@Argument`는 위치 순서대로 값을 받습니다. `--`로 시작하는 값을 전달하려면 앞에 구분자 `--`를 추가하세요.
- `@Option`은 `--limit 2`와 `--limit=2`를 모두 받습니다. 이름을 직접 정하려면 `@Option("page-size")`를 사용하세요. 불리언 옵션 뒤에 값을 지정하지 않으면 `true`를 사용합니다.
- 문자열은 [요청 파라미터와 같은 규칙](./controllers)으로 변환합니다. 인자를 생략하면 Kotlin 기본값을 사용합니다. 기본값이 없고 `null`을 허용하면 `null`을 전달합니다.

### 스크립트에서 결과 읽기

명령의 반환값만 표준 출력에 씁니다. 명령을 실행하는 동안 `println`처럼 `System.out`에 쓰는 출력은 표준 오류로 보냅니다. 로그 구현체를 직접 설정했다면 로그도 표준 오류에 쓰도록 지정하세요.

| 종료 코드 | 의미 |
|---|---|
| 0 | 성공 |
| 1 | 앱 시작이나 명령 실행 실패 |
| 2 | 잘못된 입력 |

## 출력 형식 선택하기

`--format text`, `--format table`, `--format json`, `--format ndjson` 중 하나를 지정하세요. 생략하면 단일 값은 텍스트로, `Iterable`은 탭으로 구분한 표로, `Flow`는 NDJSON으로 출력합니다. `Unit`을 반환하면 아무것도 출력하지 않습니다.

`Flow`의 각 요소는 받는 즉시 출력합니다. `json`은 모든 요소를 배열 하나에 쓰므로 도중에 오류가 발생하면 배열이 완성되지 않습니다. 결과를 한 줄씩 처리하려면 `ndjson`을 사용하세요.

## 로컬 세션 시작하기

실행 스크립트에 `shell`을 지정하거나 인자를 모두 생략하세요. 세션을 끝내려면 `exit`를 입력하세요.

```console
$ build/install/demo/bin/demo shell
vaxcer> help user
Commands:
  user find <id>    Find a user by ID
  user list [--limit <value>]
  help [command]    Show help
  exit              Leave the interactive shell
Output: --format text|table|json|ndjson
vaxcer> user find 1
User(id=1, name=Kim)
vaxcer> exit
```

Tab 키로 자동 완성하고 방향 키로 현재 세션의 명령 기록을 조회합니다. Ctrl+C를 누르면 실행 중인 명령을 취소합니다. 코루틴 취소에 응답하지 않는 블로킹 코드는 끝날 때까지 계속 실행됩니다. `TERM=dumb`처럼 기능이 제한된 콘솔에서는 이 키가 동작하지 않을 수 있습니다.

JDK 25에서 터미널 라이브러리 JLine의 네이티브 접근 경고가 표시될 수 있습니다. 네이티브 접근을 허용하려면 JVM 옵션에 `--enable-native-access=ALL-UNNAMED`를 추가하세요. 이 옵션은 클래스패스에 있는 모든 라이브러리에 적용됩니다.

## 실행 중인 앱의 서비스 공유하기

`runVaxcer`로 시작하는 앱에서는 `profile-dev.toml` 같은 로컬 프로필에 다음 설정을 추가하세요.

```toml
[vaxcer.shell]
enabled = true
```

앱을 터미널에서 직접 실행하면 셸이 함께 시작하고 앱의 Vaxel을 공유합니다. JVM에 연결된 터미널이 없으면 셸은 시작하지 않습니다. `./gradlew run`으로 실행한 앱에는 터미널이 연결되지 않으므로 `installDist`로 만든 실행 스크립트를 사용하세요. 셸을 끝내도 서버는 계속 실행됩니다.

`vaxcer.shell.enabled`를 지정하지 않으면 `vaxcer.devtools.enabled`의 값을 따릅니다. 두 설정 모두 기본값은 `false`입니다.

**콘솔에 접근할 수 있는 사용자는 모든 명령을 실행할 수 있습니다.** 권한이 있는 사용자만 접근하게 하세요.

앱을 중지하면 실행 중인 명령을 취소합니다. 셸 세션이 5초 안에 끝나지 않으면 경고 로그를 남기고 앱 종료를 계속합니다.
