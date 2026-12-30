---
description: 로컬 셸에서 라우트, 설정 출처, Vaxel 의존성, 상태 검사 결과 확인하기
---

# 애플리케이션 진단

실행 중인 앱에서 요청을 처리할 핸들러와 적용된 설정의 출처를 확인하려면 `vaxcer-shell`을 추가하세요. 이미 [셸 명령](./shell)을 사용한다면 의존성은 그대로 두고 아래 설정만 추가하세요.

```kotlin
dependencies {
    runtimeOnly("org.vaxcer:vaxcer-shell:1.5.0")
}
```

진단 기능은 기본으로 꺼져 있습니다. 개발용 설정 파일인 `src/main/resources/profile-dev.toml`에 다음 설정을 추가하세요.

```toml
[vaxcer.devtools]
enabled = true
```

`installDist`로 실행 스크립트를 만들고 `dev` 프로필로 앱을 실행하세요. `demo`는 Gradle 프로젝트 이름으로 바꾸세요. `./gradlew run`에는 터미널이 연결되지 않아 셸이 시작하지 않습니다.

```bash
./gradlew installDist
VAXCER_PROFILES_ACTIVE=dev build/install/demo/bin/demo
```

Windows PowerShell에서는 다음 명령을 실행하세요.

```powershell
.\gradlew.bat installDist
$env:VAXCER_PROFILES_ACTIVE = "dev"
.\build\install\demo\bin\demo.bat
```

앱이 시작되면 같은 터미널에 [로컬 셸](./shell)의 프롬프트가 나타납니다. 아래 명령은 이 셸에서 입력하세요. `vaxcer.shell.enabled = false`를 지정하면 셸이 시작하지 않습니다.

## 요청 경로 확인하기

`routes`는 등록된 라우트를 모두 출력하고, `routes match`는 메서드와 경로에 해당하는 핸들러를 찾습니다.

```console
vaxcer> routes
vaxcer> routes match GET /users/report
```

앱에 `/users/report`와 `/users/{id}`가 함께 있으면 이 명령은 `/users/report`를 찾습니다. `routes match`는 필터, 인가 정책, 핸들러를 실행하지 않습니다. 일치하는 경로가 없거나 메서드가 허용되지 않으면 그 이유를 표시합니다. [워커 모드](./application-modes)와 독립 실행 셸에는 HTTP 라우트가 없어 두 명령을 쓸 수 없습니다.

## 시작 설정과 의존성 확인하기

| 명령어 | 결과 |
| --- | --- |
| `profiles` | 활성 프로필 |
| `modules` | 시작할 때 불러온 모듈과 각 모듈이 보고한 누락 설정 키 |
| `config explain vaxcer.server.port` | 설정의 출처를 우선순위순으로 표시합니다. 코드에서 지정한 값도 포함합니다. 비밀값이 노출되지 않도록 설정값은 출력하지 않습니다. |
| `vaxels` | 등록한 Vaxel의 이름과 선언 타입 |
| `vaxels tree userService` | 컨테이너가 `userService`를 생성할 때 실제로 주입한 의존성 |
| `ksp report` | 스캔한 Vaxel마다 [KSP](./ksp) 생성 코드와 리플렉션 중 무엇을 사용하는지 표시하고, HTTP 핸들러 수를 생성 코드(`generated`)와 리플렉션(`reflection`)으로 나눠 셉니다. |

`modules`에 `data (defaults skipped, missing 'vaxcer.data.datasource.url')`이 표시되면 데이터 모듈은 불러왔지만 기본 데이터베이스 연결과 상태 검사는 등록되지 않았습니다. 데이터베이스를 사용하려면 [데이터소스 URL](./data/rdb/)을 설정하고 앱을 다시 시작하세요.

## 모듈별 상태 검사하기

`health`는 등록된 [`HealthIndicator`](./health)를 실행합니다. `doctor`는 여기에 컨테이너 초기화, 라우트 등록, 직접 추가한 검사의 결과까지 표시합니다. 각 검사의 제한 시간은 `vaxcer.health.timeout`이며 기본값은 5초입니다.

`doctor`에 검사를 추가하려면 위 의존성의 `runtimeOnly`를 `implementation`으로 바꾸고 `DiagnosticCheck`를 Vaxel로 등록하세요. 다음 검사는 `exports` 디렉터리에 쓸 수 없으면 경고를 표시합니다.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.devtools.DiagnosticCheck
import org.vaxcer.devtools.DiagnosticStatus
import java.nio.file.Files
import java.nio.file.Path

@Component
class ExportDirectory : DiagnosticCheck {
    override val name = "export-directory"

    override suspend fun check(): DiagnosticStatus =
        if (Files.isWritable(Path.of("exports"))) DiagnosticStatus.PASS
        else DiagnosticStatus.WARN
}
```
