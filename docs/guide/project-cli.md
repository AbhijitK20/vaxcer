---
description: vaxcer 명령으로 Gradle 프로젝트를 만들고 첫 요청을 보내는 방법
---

# CLI로 Gradle 프로젝트 만들기

`vaxcer new`는 새 디렉터리에 Gradle 래퍼, 빌드 파일, 앱 진입점, 예제 컨트롤러, 설정 파일, `README.md`를 만듭니다. 프로젝트를 만든 뒤에는 CLI 없이 Gradle 래퍼로 앱을 빌드하고 실행합니다.

Maven을 쓰려면 [GitHub 템플릿](./project-templates)으로 프로젝트를 만드세요.

## CLI 설치하기 {#cli-준비}

JDK 25를 설치한 뒤 운영체제에 맞는 명령을 실행하세요. 설치 스크립트를 내려받을 수 없거나 직접 수정한 CLI를 쓰려면 [소스에서 빌드하세요](#build-from-source).

::: code-group

```bash [macOS · Linux]
curl -fsSL https://vaxcer.org/install.sh -o vaxcer-install.sh && sh vaxcer-install.sh
```

```powershell [Windows PowerShell]
Invoke-RestMethod -Uri https://vaxcer.org/install.ps1 -ErrorAction Stop | Invoke-Expression
```

:::

macOS와 Linux에서는 `~/.local/bin/vaxcer`에 명령을 설치합니다. `PATH`에 추가하라는 메시지가 나오면 `~/.local/bin`을 추가하세요. Windows에서는 `%LOCALAPPDATA%\vaxcer\cli\bin`에 설치하고 사용자 `PATH`에 추가합니다. 새 터미널을 열어 사용하세요.

`vaxcer version`은 CLI 버전을, `vaxcer help`는 명령 목록을 출력합니다. 최신 버전으로 업데이트하려면 설치 명령을 다시 실행하세요.

### 소스에서 빌드하기 {#build-from-source}

vaxcer 저장소 루트에서 CLI를 빌드한 뒤 실행 파일이 있는 디렉터리를 현재 터미널의 `PATH`에 추가하세요.

::: code-group

```bash [macOS · Linux]
./gradlew :vaxcer-cli:installDist
export PATH="$PWD/vaxcer-cli/build/install/vaxcer/bin:$PATH"
```

```powershell [Windows PowerShell]
.\gradlew.bat :vaxcer-cli:installDist
$cliBin = (Resolve-Path '.\vaxcer-cli\build\install\vaxcer\bin').Path
$env:Path = "$cliBin;$env:Path"
```

:::

생성한 앱은 `vaxcer version`에 표시된 버전의 vaxcer를 사용합니다. CLI가 스냅샷 버전이면 앱에 [스냅샷 저장소](./getting-started#development-snapshot)도 추가합니다. 그 버전이 저장소에 배포되지 않았다면 앱을 실행하기 전에 [로컬 소스를 연결하세요](./getting-started#build-from-source).

## 첫 요청 보내기

프로젝트를 보관할 디렉터리에서 다음 명령을 실행하세요.

```bash
vaxcer new my-service
cd my-service
./gradlew run
```

Windows PowerShell에서는 마지막 줄 대신 `.\gradlew.bat run`을 실행하세요. 처음 빌드할 때 Gradle과 의존성을 내려받습니다.

다른 터미널에서 `curl http://localhost:8080/hello`를 실행하거나 브라우저에서 같은 주소를 여세요.

```json
{"message":"Hello, Vaxcer!"}
```

JSON 요청과 응답에 쓸 데이터 클래스를 추가할 때는 `@Serializable`을 붙이세요. 생성한 프로젝트에는 [직렬화 플러그인](./json)이 적용되어 있습니다.

## 이름과 패키지 지정하기

프로젝트 이름은 영문자로 시작하고 영문자, 숫자, 하이픈, 밑줄만 사용하세요. `CON`, `nul` 같은 Windows 예약 이름은 모든 운영체제에서 거부합니다. 같은 이름의 파일이나 디렉터리가 이미 있으면 `vaxcer new`는 그 경로를 표시하고 중단합니다.

기본 패키지는 `com.example`입니다. 바꾸려면 `--package`에 점으로 구분한 패키지 이름을 지정하세요. 패키지 이름은 `java`나 `kotlin`으로 시작할 수 없습니다.

## 기능 선택하기

`vaxcer features`로 기능 목록을 확인하세요. 여러 기능은 쉼표로 구분합니다.

```bash
vaxcer new orders --package com.example.orders --features postgres,redis,security,openapi,ksp
```

CLI는 선택한 기능의 의존성과 설정 예제를 추가합니다. 연결 정보는 `src/main/resources/profile.toml`에서 지정하세요.

| 기능 | 실행 전 확인할 내용 |
| --- | --- |
| `postgres` | [PostgreSQL](./data/postgresql/)에 `app` 데이터베이스와 사용자를 만들고 환경 변수 `DB_PASSWORD`를 설정한 뒤 데이터소스 설정의 주석을 해제하세요. |
| `redis` | [Redis](./redis)를 시작하고 Redis 설정의 주석을 해제하세요. |
| `security` | [JWT 인증](./security)은 꺼져 있습니다. 발급자, 대상, 공개 키 주소, 라우트 규칙을 지정한 뒤 `enabled`를 `true`로 바꾸세요. |
| `openapi` | 앱이 시작되면 `/openapi.json`에서 [OpenAPI 문서](./openapi)를, `/swagger-ui`에서 Swagger UI를 확인하세요. |
| `ksp` | 따로 설정할 내용이 없습니다. [KSP](./ksp)가 컴파일할 때 Vaxel 등록 코드와 핸들러 호출 코드를 생성합니다. |
