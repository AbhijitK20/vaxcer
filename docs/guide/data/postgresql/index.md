---
description: PostgreSQL 연결 풀을 설정하고 vaxcer, Exposed, Komapper로 데이터에 접근하기
---

# PostgreSQL

vaxcer, Exposed, Komapper 중 하나를 골라 PostgreSQL에 연결하세요. 이 가이드의 예제는 로컬 PostgreSQL의 `app` 데이터베이스에 연결합니다.

## 데이터 접근 방식 선택

| 방식 | 사용 목적 |
| --- | --- |
| [vaxcer](./vaxcer) | 직접 작성한 SQL을 실행하거나 Kotlin 데이터 클래스를 테이블에 매핑합니다. |
| [Exposed](./exposed) | Kotlin으로 테이블을 선언하고 Exposed DSL로 조회합니다. |
| [Komapper](./komapper) | KSP가 엔티티에서 생성한 메타모델로 쿼리를 작성합니다. |

## 연결 설정

선택한 가이드의 의존성을 `build.gradle.kts`에 추가하고 `src/main/resources/profile.toml`에 접속 정보를 지정하세요.

```toml
[vaxcer.data.datasource]
url = "r2dbc:postgresql://localhost:5432/app"
username = "app"
password = "${DB_PASSWORD}"

[vaxcer.data.datasource.pool]
max-size = 20
```

앱을 시작하기 전에 `DB_PASSWORD` 환경 변수에 `app` 계정의 비밀번호를 설정하세요.

URL을 지정하면 `Database`와 `DatabaseClient`를 주입받을 수 있습니다. 기본으로 앱은 시작할 때 데이터베이스 연결을 확인하고, 연결할 수 없으면 시작하지 않습니다. 이 확인을 건너뛰려면 `vaxcer.data.datasource.fail-fast`를 `false`로 설정하세요. [데이터베이스 없이 시작하기](../rdb/#local-startup) · [연결 풀 설정](/reference/configuration#data-datasource)

서버가 시작되기 전에 스키마 변경을 적용하려면 [Flyway 마이그레이션](../flyway)을 설정하세요.
