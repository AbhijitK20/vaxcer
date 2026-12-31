---
description: 업무 데이터와 Kafka 이벤트를 SQL 트랜잭션 하나에 저장하고 커밋 후 발행하는 방법
---

# SQL 트랜잭션에 기록한 이벤트를 Kafka로 발행하기

SQL 트랜잭션을 커밋한 뒤에만 Kafka 이벤트를 발행하려면 `KafkaOutbox`로 업무 데이터와 이벤트를 같은 트랜잭션에 저장하세요. 트랜잭션을 롤백하면 이벤트도 함께 롤백됩니다. 커밋 직후 앱이 종료돼도 발행 워커가 다시 시작하면 남은 이벤트를 발행합니다.

**같은 이벤트를 두 번 이상 발행할 수 있습니다.** 소비자에서 [중복을 판별](#발행-실패와-중복-처리)하세요.

## 데이터베이스와 Kafka 설정

`vaxcer-data-kafka`, `vaxcer-data`와 데이터베이스의 R2DBC 드라이버를 추가하세요. [데이터베이스 연결](./data/rdb/)과 [Kafka 발행기](./messaging)를 설정하세요. 발행자의 `acks`는 기본값인 `all`로 두세요. `acks=1`로 바꾸면 리더가 복제 전에 중단될 때 이벤트 행은 삭제되고 메시지도 사라질 수 있습니다.

```kotlin
implementation("org.vaxcer:vaxcer-data-kafka:1.5.0")
implementation("org.vaxcer:vaxcer-data:1.5.0")
```

[DB 마이그레이션](./data/flyway)에 다음 SQL을 추가하세요. PostgreSQL용 아웃박스 테이블과 예제에서 쓸 `orders` 테이블을 만듭니다.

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

앱 계정에는 아웃박스 테이블의 `INSERT`, `SELECT`, `DELETE` 권한이 필요합니다. 발행 워커가 `SELECT … FOR UPDATE SKIP LOCKED`로 행을 잠그므로, PostgreSQL에서는 이 테이블의 열 하나 이상에 `UPDATE` 권한도 있어야 합니다. [PostgreSQL 권한 문서](https://www.postgresql.org/docs/current/ddl-priv.html)

## 업무 데이터와 이벤트를 함께 저장하기

주문을 저장하는 트랜잭션 안에서 `enqueue`를 호출하세요. 활성 트랜잭션이 없으면 `IllegalStateException`이 발생합니다.

```kotlin
import org.vaxcer.core.Service
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.kafka.outbox.KafkaOutbox
import java.util.UUID

@Service
class Orders(private val db: DatabaseClient, private val outbox: KafkaOutbox) {
    suspend fun create(id: Long): UUID = db.transactional {
        db.sql("INSERT INTO orders (id) VALUES (:id)").bind("id", id).execute()
        outbox.enqueue("orders.created", payload = id.toString().encodeToByteArray(), key = id.toString().encodeToByteArray())
    }
}
```

`enqueue`는 이벤트의 UUID를 반환합니다. 이미 발급한 UUID가 있으면 `eventId`로 전달하세요. 특정 키의 삭제를 알리는 레코드(tombstone)를 보내려면 그 키를 지정하고 본문에 `null`을 전달하세요.

## 대기 중인 이벤트 발행하기

아웃박스와 [고정 지연 워커](./background-jobs#fixed-delay-jobs)를 등록하세요. 워커는 1초 간격으로 남은 이벤트를 발행합니다. `publishPending`은 한 번에 최대 `limit`개를 발행하고 삭제한 행 수를 반환합니다. 트랜잭션 밖에서 호출하세요.

```kotlin
import org.vaxcer.core.ApplicationWorker
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.kafka.outbox.KafkaOutbox
import org.vaxcer.fixedDelayWorker
import org.vaxcer.messaging.MessagePublisher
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

워커는 이벤트를 하나씩 발행합니다. Kafka의 확인 응답을 받고 이벤트 행 삭제를 커밋할 때까지 그 행을 잠그고 SQL 연결 하나를 사용합니다. 연결 풀 크기를 정할 때 발행 중인 워커마다 연결 하나를 더하세요.

### 이벤트 순서

앱 인스턴스마다 워커가 하나씩 실행됩니다. 여러 워커가 동시에 발행하면 서로 잠근 행을 건너뛰므로 키가 같아도 이벤트 도착 순서가 저장 순서와 다를 수 있습니다. 한 번에 한 워커만 발행하게 하려면 `fixedDelayWorker`에 [`lock`](./background-jobs#job-lock)을 지정하세요.

워커가 하나여도 아직 커밋하지 않은 이벤트는 건너뜁니다. 그래서 동시에 실행한 트랜잭션의 이벤트는 저장 순서와 다르게 발행될 수 있습니다.

## 발행 실패와 중복 처리

발행에 실패하면 워커는 오류를 로그에 남기고 이번 실행을 중단합니다. 행은 테이블에 남고, 워커는 다음 실행 때 다시 발행합니다. 재시도 횟수에는 제한이 없습니다. 한 이벤트가 계속 실패하면 뒤의 이벤트도 발행되지 않으므로 워커 로그에서 원인을 확인하세요.

Kafka 응답을 기다리는 시간은 [`producer-properties`](./messaging#kafka-클라이언트-설정)의 `"delivery.timeout.ms"`로 조정하세요. Kafka의 기본값은 2분입니다.

Kafka가 메시지를 받은 뒤 행 삭제를 커밋하기 전에 앱이 종료되면 다음 실행 때 같은 이벤트를 다시 보냅니다. 다시 보낸 메시지의 `vaxcer-event-id` 헤더에도 같은 UUID가 UTF-8 문자열로 들어 있습니다. 소비자는 이 ID를 고유 제약 조건이 있는 열에 기록하고, 새 ID를 기록했을 때만 같은 트랜잭션에서 업무 데이터를 변경하세요.
