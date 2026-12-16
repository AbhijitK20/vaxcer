---
description: 업무 데이터와 Kafka 이벤트를 SQL 트랜잭션 하나에 저장하고 커밋 후 발행하는 방법
---

# SQL 트랜잭션에 기록한 이벤트를 Kafka로 발행하기

주문을 저장하고 Kafka로 주문 생성 이벤트를 보내려면 `KafkaOutbox`로 주문과 이벤트를 같은 SQL 트랜잭션에 저장하세요. 커밋 직후 앱이 종료돼도 발행 워커가 다시 시작하면 남은 이벤트를 읽습니다. 주문을 롤백하면 이벤트도 함께 롤백됩니다.

## 데이터베이스와 Kafka 설정

`vaxcer-data-kafka`, `vaxcer-data`와 데이터베이스의 R2DBC 드라이버를 추가하세요. [데이터베이스 연결](./data/rdb/)과 [Kafka 발행기](./messaging)를 설정하세요. 기본값인 `acks=all`을 유지하면 동기화된 복제본의 확인 응답을 받은 뒤에 이벤트 행을 삭제합니다.

```kotlin
implementation("io.github.vaxcer:vaxcer-data-kafka:1.5.0")
implementation("io.github.vaxcer:vaxcer-data:1.5.0")
```

앱의 마이그레이션에 다음 SQL을 추가하세요. PostgreSQL용 아웃박스 테이블과 예제에서 쓸 `orders` 테이블을 만듭니다.

```sql
CREATE TABLE vaxcer_kafka_outbox (
    sequence_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id VARCHAR(36) NOT NULL UNIQUE,
    topic VARCHAR(249) NOT NULL,
    message_key BYTEA,
    payload BYTEA
);

CREATE TABLE orders (id BIGINT PRIMARY KEY);
```

MySQL 8.0 이상과 MariaDB 10.6 이상에서는 InnoDB 테이블을 사용하세요. `sequence_id`의 선언을 `BIGINT AUTO_INCREMENT PRIMARY KEY`로 바꾸고, 두 `BYTEA` 열에는 `LONGBLOB`을 쓰세요. `KafkaOutbox`는 SQL Server와 Oracle을 지원하지 않습니다.

앱 계정에는 아웃박스 테이블의 `INSERT`, `SELECT`, `DELETE` 권한이 필요합니다. 발행 워커는 `SELECT … FOR UPDATE SKIP LOCKED`로 행을 잠급니다. PostgreSQL에서는 이 쿼리를 실행하려면 아웃박스 테이블의 열 하나 이상에 `UPDATE` 권한도 있어야 합니다. [PostgreSQL 권한 문서](https://www.postgresql.org/docs/current/ddl-priv.html)

## 업무 데이터와 이벤트를 함께 저장하기

주문을 저장하는 트랜잭션 안에서 같은 데이터베이스에 `enqueue`를 호출하세요. 활성 트랜잭션이 없으면 `enqueue`는 실패합니다. 이벤트를 저장하면 UUID를 반환합니다. 이미 발급한 UUID가 있으면 `eventId`로 전달하세요. 메시지 키와 본문은 바이트 배열입니다. 특정 키의 삭제를 알리는 레코드(tombstone)를 보내려면 그 키를 지정하고 본문에 `null`을 전달하세요.

```kotlin
import io.vaxcer.core.Service
import io.vaxcer.data.DatabaseClient
import io.vaxcer.data.kafka.outbox.KafkaOutbox
import java.util.UUID

@Service
class Orders(private val db: DatabaseClient, private val outbox: KafkaOutbox) {
    suspend fun create(id: Long): UUID = db.transactional {
        db.sql("INSERT INTO orders (id) VALUES (:id)").bind("id", id).execute()
        outbox.enqueue("orders.created", payload = id.toString().encodeToByteArray(), key = id.toString().encodeToByteArray())
    }
}
```

## 대기 중인 이벤트 발행하기

아웃박스와 [고정 지연 워커](./background-jobs#fixed-delay-jobs)를 등록하세요. `publishPending`은 한 번에 최대 `limit`개를 발행하고 삭제한 행 수를 반환합니다. 업무 트랜잭션 밖에서 호출하세요.

```kotlin
import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.data.DatabaseClient
import io.vaxcer.data.kafka.outbox.KafkaOutbox
import io.vaxcer.fixedDelayWorker
import io.vaxcer.messaging.MessagePublisher
import kotlin.time.Duration.Companion.seconds

@Configuration
class OutboxConfiguration {
    @Vaxel
    fun ordersOutbox(db: DatabaseClient): KafkaOutbox = KafkaOutbox(db)

    @Vaxel
    fun ordersRelay(outbox: KafkaOutbox, publisher: MessagePublisher): ApplicationWorker =
        fixedDelayWorker("orders-outbox", interval = 1.seconds) {
            outbox.publishPending(publisher, limit = 100)
        }
}
```

워커는 이벤트 하나를 발행하는 동안 SQL 연결 하나를 사용합니다. Kafka의 확인 응답을 받고 이벤트 행 삭제를 커밋할 때까지 그 행을 잠급니다. 여러 워커가 동시에 발행하면 서로 잠근 행을 건너뛰므로 키가 같아도 이벤트 도착 순서가 저장 순서와 다를 수 있습니다.

## 발행 실패와 중복 처리

발행에 실패하면 워커는 이번 작업을 중단합니다. 행은 테이블에 남고, 워커는 다음 실행 때 다시 발행을 시도합니다. 워커가 하나라면 같은 행에서 계속 실패하는 동안 뒤의 이벤트도 기다립니다. 워커 로그에서 원인을 확인하고 문제가 생긴 레코드나 브로커를 점검하세요. SQL 연결 풀 크기를 정할 때는 발행 중인 워커마다 연결 하나가 필요하다는 점을 고려하세요. Kafka 응답을 기다리는 시간은 발행자의 전송 제한 시간으로 조정할 수 있습니다.

Kafka가 메시지를 받은 뒤 행 삭제를 커밋하기 전에 앱이 종료되면, 다음 실행 때 같은 이벤트를 다시 보낼 수 있습니다. 재발행해도 `vaxcer-event-id` 헤더에는 같은 UUID가 UTF-8로 들어갑니다. 소비자에서 중복 처리를 막으려면 이 ID를 고유 제약 조건이 있는 열에 기록하세요. 새 ID를 기록한 경우에만 같은 트랜잭션에서 업무 데이터를 변경하세요.
