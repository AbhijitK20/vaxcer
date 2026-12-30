---
description: Kafka 이벤트로 SQL 조회 모델을 갱신하고 파티션별 처리 위치에서 재개하는 방법
---

# Kafka로 SQL 조회 모델 갱신하기 {#kafka-sql-projection}

Kafka 이벤트로 조회용 SQL 테이블을 갱신하려면 `SqlKafkaProjection`을 사용하세요. 테이블 변경과 다음에 읽을 오프셋을 같은 DB 트랜잭션에 저장합니다. 그래서 매출을 더한 직후 앱이 종료돼도 재시작할 때 같은 레코드의 금액을 다시 더하지 않습니다.

## 의존성과 테이블

`vaxcer-data-kafka`, `vaxcer-data`와 사용할 DB의 R2DBC 드라이버를 추가하세요. `vaxcer.data.kafka.bootstrap-servers`에 Kafka 브로커 주소를, `vaxcer.data.datasource.url`에 조회 모델을 저장할 DB 주소를 지정하세요. [Kafka 가이드](./messaging) · [데이터베이스 가이드](./data/rdb/)

앱을 시작하기 전에 [DB 마이그레이션](./data/flyway)으로 다음 체크포인트 테이블을 만드세요. 이 DDL은 PostgreSQL용입니다.

```sql
CREATE TABLE vaxcer_projection_checkpoint (
    projection_name    VARCHAR(128) NOT NULL,
    projection_version INTEGER      NOT NULL,
    topic              VARCHAR(249) NOT NULL,
    partition_id       INTEGER      NOT NULL,
    owner_id           VARCHAR(36)  NOT NULL,
    topic_id           VARCHAR(22),
    next_offset        BIGINT,
    PRIMARY KEY (projection_name, projection_version, topic, partition_id)
);
```

MySQL과 MariaDB에서는 닫는 괄호 뒤에 `ENGINE=InnoDB DEFAULT CHARACTER SET ascii COLLATE ascii_bin`을 지정하세요. Kafka는 토픽 이름의 대소문자를 구분하므로 대소문자를 구분하는 콜레이션이 필요합니다. 조회 테이블도 InnoDB처럼 트랜잭션을 지원해야 합니다. `SqlKafkaProjection`은 H2, SQL Server, Oracle을 지원하지 않습니다.

## 매출 집계 예제

`sales` 토픽의 이벤트로 상점별 매출 합계를 만드는 예제입니다. 메시지 키는 상점 ID이고, 값은 정수 금액을 10진수 문자열로 인코딩한 바이트입니다. 먼저 PostgreSQL에 조회 테이블을 만드세요.

```sql
CREATE TABLE store_sales_v1 (
    store_id VARCHAR(128) PRIMARY KEY,
    amount BIGINT NOT NULL
);
```

`SqlKafkaProjection`을 Vaxel로 등록하세요. 처리 함수는 레코드마다 금액을 상점 합계에 더합니다.

```kotlin
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.kafka.projection.SqlKafkaProjection

@Configuration
class SalesConfiguration {
    @Vaxel
    fun storeSales(database: DatabaseClient) =
        SqlKafkaProjection(name = "store-sales", topic = "sales", database = database) { db, record ->
            val store = requireNotNull(record.key()).decodeToString()
            val amount = requireNotNull(record.value()).decodeToString().toLong()
            db.sql("""
                INSERT INTO store_sales_v1 (store_id, amount) VALUES (:store, :amount)
                ON CONFLICT (store_id) DO UPDATE SET amount = store_sales_v1.amount + EXCLUDED.amount
            """).bind("store", store).bind("amount", amount).execute()
        }
}
```

처리 함수가 받은 `DatabaseClient`는 현재 트랜잭션에 참여합니다. 모든 쓰기를 같은 코루틴에서 이 클라이언트로 끝내세요. 예외가 발생하면 조회 테이블 변경과 오프셋을 함께 롤백하고 [같은 레코드를 제한 없이 재시도](./messaging#실패와-재시도)합니다. 형식이 잘못된 레코드가 파티션을 막지 않게 하려면 처리 함수에서 걸러내세요.

## 파티션을 다시 할당받을 때

같은 조회 모델을 갱신하는 인스턴스는 모두 같은 프로젝션 이름과 버전을 사용해야 합니다. 체크포인트가 없으면 Kafka에 남아 있는 첫 레코드부터 읽고, 있으면 DB에 저장한 다음 오프셋에서 시작합니다. 새 소비자가 파티션을 맡은 뒤 이전 소비자가 쓰기를 시도하면 DB의 소유자 검사가 거절합니다.

저장한 오프셋의 레코드가 Kafka에서 이미 삭제됐으면 구독을 중단합니다. 이때는 [새 버전으로 재구축](#재구축과-보장-범위)하세요.

Kafka 그룹 이름은 기본으로 `vaxcer.projection.<이름>.v<버전>`입니다. 예제에서는 `vaxcer.projection.store-sales.v1`입니다. 이름을 직접 지정하려면 모든 인스턴스의 생성자에 같은 값(예: `group = "sales-reporting"`)을 전달하세요. 그룹을 바꿀 때는 이전 그룹의 인스턴스를 먼저 중지하세요. 체크포인트에는 그룹 이름이 없으므로 두 그룹을 함께 실행하면 서로 파티션 소유권을 빼앗아 계속 다시 연결합니다.

기본 설정에서는 오프셋을 DB에만 저장합니다. Kafka의 그룹 지연 모니터링을 사용하려면 생성자에 `commitOffsetsToKafka = true`를 지정하세요. DB 트랜잭션이 성공할 때마다 다음 오프셋을 Kafka에도 커밋합니다. Kafka 커밋이 실패해도 DB 트랜잭션은 유지되고, 다시 연결한 뒤 DB의 위치에서 재개합니다.

파티션 할당과 반납 때 실행할 콜백은 `rebalanceListener`로 지정하세요. [파티션 콜백](./messaging#partition-lifecycle)

## 같은 이름으로 재생성한 토픽 감지

토픽을 지우고 같은 이름으로 다시 만들면 이전 체크포인트의 오프셋은 다른 레코드를 가리킵니다. 이 상태로 이어서 읽지 않으려면 `SqlKafkaProjection` 생성자에 `verifyTopicId = true`를 지정하세요. 기본값은 `false`입니다.

검사를 켜면 파티션을 할당받을 때 브로커의 토픽 ID를 체크포인트의 `topic_id`와 비교합니다. ID가 다르거나 기존 행의 `topic_id`가 비어 있으면 체크포인트를 바꾸지 않고 구독을 중단합니다. [`SubscriptionStoppedObserver`](./messaging#subscription-stopped)가 받는 `ProjectionTopicIdMismatchException`에서 파티션, 저장된 ID, 브로커 ID를 확인할 수 있습니다.

소비자 계정에 해당 토픽의 `DESCRIBE` 권한을 부여하세요. 토픽 ID를 반환하는 브로커가 필요합니다. [Kafka ACL 문서](https://kafka.apache.org/44/security/authorization-and-acls/)

### 기존 프로젝션에서 검사 켜기

검사가 꺼져 있을 때 만든 체크포인트에는 토픽 ID가 없습니다. 다음 순서로 마이그레이션하세요.

1. 이 프로젝션을 쓰는 모든 인스턴스를 중지하세요. 체크포인트 테이블에 `topic_id` 열이 없으면 `ALTER TABLE vaxcer_projection_checkpoint ADD COLUMN topic_id VARCHAR(22)`를 실행하세요.
2. 저장된 오프셋이 어느 토픽 ID에서 나왔는지 확인하세요. 토픽 이름과 오프셋 범위만으로는 알 수 없습니다. ID를 확인할 수 없거나 토픽을 다시 만들었다면 [새 버전으로 재구축](#재구축과-보장-범위)하거나 토픽 ID가 일치하는 백업을 복원하세요.
3. 확인한 ID를 해당 프로젝션 버전과 파티션의 행에 기록하세요. 대소문자를 구분하는 Kafka의 22자 형식을 사용하세요.
4. 모든 인스턴스를 `verifyTopicId = true`로 시작하세요.

### 체크포인트와 브로커 오프셋 비교

프로젝션이 얼마나 뒤처졌는지 직접 확인하려면 [`KafkaTopicInspector.inspect(topic)`](./messaging#topic-state)을 호출하세요. 체크포인트의 `topic_id`가 조회 결과의 `topicId.toString()`과 같은지 먼저 확인한 뒤, 같은 파티션의 `next_offset`과 `endOffsetExclusive`를 비교하세요. 기본 격리 수준은 프로젝션과 같은 `READ_COMMITTED`입니다.

## 재구축과 보장 범위

처리 방식을 바꾸거나 체크포인트를 쓸 수 없게 되면 새 버전의 조회 모델을 처음부터 만드세요.

1. `store_sales_v2`처럼 비어 있는 조회 테이블을 만드세요.
2. `version = 2`인 프로젝션이 새 테이블에 쓰도록 하세요. 버전만 올리고 기존 합계 테이블을 사용하면 같은 매출을 다시 더합니다.
3. 새 버전이 기존 모델의 처리 위치를 따라잡으면 조회 대상을 새 테이블로 바꾸세요.

재구축은 Kafka에 남아 있는 이벤트만 읽습니다. 보존 기간, 토픽 압축, 토픽 재생성으로 이력이 사라졌다면 스냅샷이나 백업이 필요합니다.

레코드를 한 번만 반영하는 보장은 처리 함수가 같은 DB에 쓴 변경에만 적용됩니다.

- 같은 업무 이벤트를 Kafka에 두 번 발행하면 오프셋이 다르므로 두 번 반영합니다. 업무 이벤트 ID로 중복을 판별하세요.
- 외부 HTTP 요청, 이메일, 다른 DB의 쓰기는 두 번 실행될 수 있습니다. 별도 중복 처리나 아웃박스를 사용하세요.
- 처리 순서는 파티션 안에서만 보장됩니다. 같은 키의 순서가 중요하면 발행할 때 그 키를 지정하세요.
- 앱이 실행되는 동안 체크포인트 행을 직접 편집하지 마세요.
