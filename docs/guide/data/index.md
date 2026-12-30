---
description: 관계형 데이터베이스, MongoDB, Redis, Kafka, RabbitMQ에 필요한 vaxcer 모듈 선택
---

# 데이터 모듈 {#데이터베이스}

앱에서 할 일에 맞는 모듈을 표에서 고르세요. 의존성과 설정은 각 가이드에서 확인하세요.

<!-- Show the new destination when a reader follows an old section link. -->
<div class="data-bookmarks">
  <a id="데이터베이스-연결" href="./rdb/#데이터베이스-연결" aria-label="데이터베이스 연결 설정"></a>
  <a id="외부-orm" href="./rdb/#외부-orm" aria-label="ORM 어댑터 선택"></a>
  <a id="exposed" href="./rdb/#exposed" aria-label="Exposed"></a>
  <a id="komapper" href="./rdb/#komapper" aria-label="Komapper"></a>
  <a id="flyway" href="flyway" aria-label="Flyway 마이그레이션"></a>
  <a id="vaxcer-data-api" href="../../reference/data-access" aria-label="vaxcer-data API"></a>
  <a id="데이터-클래스로-crud" href="../../reference/data-access#table-mapping" aria-label="CRUD"></a>
  <a id="테이블과-열-매핑" href="../../reference/data-access#columns" aria-label="열 이름"></a>
  <a id="쓰기와-반환값" href="../../reference/data-access#writes" aria-label="쓰기 결과"></a>
  <a id="조회와-정렬" href="../../reference/data-access#filtering" aria-label="필터와 정렬"></a>
  <a id="복합-조건과-집계" href="../../reference/data-access#aggregates" aria-label="집계"></a>
  <a id="두-테이블-조인" href="../../reference/data-access#joins" aria-label="조인"></a>
  <a id="json-열" href="../../reference/data-access#json" aria-label="JSON 열"></a>
  <a id="sql로-조회" href="../../reference/data-access#sql" aria-label="SQL 조회"></a>
  <a id="파라미터-바인딩" href="../../reference/data-access#bindings" aria-label="파라미터 바인딩"></a>
  <a id="결과-매핑" href="../../reference/data-access#results" aria-label="결과 매핑"></a>
  <a id="변경" href="../../reference/data-access#modify-rows" aria-label="변경과 생성 키"></a>
  <a id="트랜잭션" href="../../reference/data-access#transactions" aria-label="트랜잭션"></a>
  <a id="r2dbc-연결-직접-사용" href="../../reference/data-access#connections" aria-label="빌린 연결"></a>
  <a id="orm과-vaxcer의-트랜잭션-공유" href="../../reference/data-access#orm-transactions" aria-label="ORM 트랜잭션"></a>
</div>

| 앱에서 할 일 | 필요한 모듈 |
| --- | --- |
| [관계형 데이터베이스에 접근](./rdb/) | [`vaxcer-data`](../../reference/data-access) |
| [MongoDB 문서 읽기와 쓰기](./mongodb) | `vaxcer-data-mongodb` |
| <span id="redis와-kafka"></span>[Redis 키 읽기와 쓰기](../redis) | `vaxcer-data-redis` |
| [Kafka 메시지 발행과 구독](./kafka/) | `vaxcer-data-kafka` |
| [RabbitMQ 메시지 발행과 구독](../rabbitmq) | `vaxcer-data-rabbitmq` |
| [Kafka 이벤트로 SQL 조회 모델 갱신](../kafka-projection) | `vaxcer-data-kafka`, `vaxcer-data` |
| [SQL 변경을 커밋한 뒤 Kafka 이벤트 발행](../kafka-outbox) | `vaxcer-data-kafka`, `vaxcer-data` |
