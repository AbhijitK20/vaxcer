---
description: PostgreSQL, MySQL, MariaDB, H2, SQL Server, Oracle 연결 설정과 SQL API 선택
---

# 관계형 데이터베이스 (RDB)

## 연결 설정과 쿼리 API {#데이터베이스-연결}

연결 설정을 보려면 표에서 데이터베이스 이름을 선택하세요. 의존성과 쿼리 예제는 같은 행의 API 링크에서 확인할 수 있습니다.

| <span id="외부-orm">데이터베이스</span> | vaxcer | <span id="exposed">Exposed</span> | <span id="komapper">Komapper</span> |
| --- | --- | --- | --- |
| [PostgreSQL](../postgresql/) | [SQL과 테이블 매핑](../postgresql/vaxcer) | [테이블 DSL](../postgresql/exposed) | [KSP 엔티티 매핑](../postgresql/komapper) |
| [MySQL / MariaDB](../mysql-mariadb/) | [SQL과 테이블 매핑](../mysql-mariadb/vaxcer) | [테이블 DSL](../mysql-mariadb/exposed) | [KSP 엔티티 매핑](../mysql-mariadb/komapper) |
| [H2](../h2) | [SQL과 테이블 매핑](../h2#vaxcer) | [테이블 DSL](../h2#exposed) | [KSP 엔티티 매핑](../h2#komapper) |
| [SQL Server](../sqlserver) | [SQL과 테이블 매핑](../sqlserver#vaxcer) | [테이블 DSL](../sqlserver#exposed) | [KSP 엔티티 매핑](../sqlserver#komapper) |
| [Oracle](../oracle) | [SQL과 테이블 매핑](../oracle#vaxcer) | [테이블 DSL](../oracle#exposed) | [KSP 엔티티 매핑](../oracle#komapper) |

- 서버가 시작되기 전에 스키마 변경을 적용하려면 [Flyway 마이그레이션](../flyway)을 설정하세요.
- Kotlin 인터페이스에 쿼리를 선언하고 구현을 생성하려면 [SQL 저장소](../sql-repositories)를 사용하세요.

## vaxcer-data API

- [CRUD](../../../reference/data-access#table-mapping) · [열 이름](../../../reference/data-access#columns) · [쓰기 결과](../../../reference/data-access#writes) · [필터와 정렬](../../../reference/data-access#filtering)
- [집계](../../../reference/data-access#aggregates) · [조인](../../../reference/data-access#joins) · [JSON 열](../../../reference/data-access#json)
- [SQL 조회](../../../reference/data-access#sql) · [파라미터 바인딩](../../../reference/data-access#bindings) · [결과 매핑](../../../reference/data-access#results) · [변경과 생성 키](../../../reference/data-access#modify-rows)
- [트랜잭션](../../../reference/data-access#transactions) · [빌린 연결](../../../reference/data-access#connections) · [ORM 트랜잭션](../../../reference/data-access#orm-transactions)
