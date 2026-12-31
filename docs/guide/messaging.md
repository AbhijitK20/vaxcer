---
description: Kafka 메시지 발행과 구독, 재시도, 오프셋 커밋, 구독 중단 처리
---

# Kafka 메시지 발행과 구독

Kafka로 메시지를 주고받으려면 앱에 `vaxcer-data-kafka`를 추가하세요. RabbitMQ를 사용한다면 [RabbitMQ 가이드](./rabbitmq)를 참고하세요.

```kotlin
implementation("org.vaxcer:vaxcer-data-kafka:1.5.0")
```

메시지 형식과 발행·구독 인터페이스는 `vaxcer-core`의 `org.vaxcer.messaging` 패키지에 있습니다. 이 인터페이스만 쓰는 라이브러리에는 `vaxcer-core`만 추가하세요.

## 브로커 연결

`config/profile.toml`에 `bootstrap-servers`를 지정하면 Kafka 모듈이 켜집니다.

```toml
[vaxcer.data.kafka]
bootstrap-servers = ["localhost:9092"]
```

`bootstrap-servers`는 주소 목록이나 쉼표로 구분한 문자열을 받습니다.

## 메시지 발행

`MessagePublisher`를 주입받아 `publish`를 호출하세요. `publish`는 브로커의 확인 응답을 받은 뒤 반환합니다.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessagePublisher

@Component
class OrderEvents(private val publisher: MessagePublisher) {
    suspend fun created(orderId: String, json: String) {
        publisher.publish("orders", Message(payload = json.encodeToByteArray(), key = orderId.encodeToByteArray()))
    }
}
```

메시지 본문과 키는 바이트 배열입니다. 헤더 목록은 순서를 유지하며 같은 이름을 여러 번 쓸 수 있습니다. 특정 키의 삭제를 알리는 레코드(tombstone)를 발행하려면 그 키를 지정하고 본문에 `null`을 전달하세요.

기본 파티셔너는 키가 같은 메시지를 같은 파티션으로 보냅니다. 파티션 수가 바뀌면 같은 키도 다른 파티션으로 갈 수 있습니다. 파티션을 직접 선택하거나 브로커가 부여한 오프셋을 받으려면 `KafkaPublisher.send(ProducerRecord)`를 사용하세요.

**호출이 실패하거나 취소돼도 브로커가 레코드를 이미 저장했을 수 있습니다.** 이때 다시 발행하면 메시지가 중복될 수 있습니다.

SQL 트랜잭션을 커밋한 뒤에만 이벤트를 발행해야 한다면 [Kafka 아웃박스](./kafka-outbox)에 이벤트를 함께 기록하세요. 앱이 재시작돼도 남은 이벤트를 발행할 수 있습니다.

## 구독

`MessageSubscription`을 Vaxel로 등록하세요. `destination`은 토픽 이름이고 `group`은 Kafka 소비자 그룹 이름입니다.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessageSubscription

@Component
class OrderListener(private val orders: Orders) : MessageSubscription {
    override val destination = "orders"
    override val group = "order-fulfillment"

    override suspend fun handle(message: Message) {
        val payload = message.payload ?: return
        orders.apply(payload.decodeToString())
    }
}
```

같은 토픽과 그룹을 구독하는 인스턴스들은 파티션을 나눠 처리합니다. 다른 구독이 토픽 전체를 따로 읽어야 한다면 그룹 이름을 다르게 지정하세요. 한 앱에는 토픽과 그룹이 같은 구독을 하나만 등록할 수 있습니다.

각 구독은 한 번에 레코드 하나를 처리합니다. 핸들러가 정상 반환하면 다음 오프셋을 커밋합니다. 그룹에 커밋된 오프셋이 없으면 파티션에 남아 있는 첫 레코드부터 읽습니다. 시작 위치를 바꾸려면 [구독의 읽기 위치](#구독의-읽기-위치)를 참고하세요.

기본 웹 모드에서는 HTTP 서버가 포트를 연 뒤 소비자가 시작됩니다. [워커 모드](./application-modes)에서는 컨테이너 초기화 직후 시작됩니다. 일회성 작업을 실행하는 `runVaxcerContext`는 소비자를 시작하지 않습니다.

### 실패와 재시도

**같은 레코드를 두 번 이상 처리할 수 있습니다.** 핸들러가 끝난 뒤 오프셋을 커밋하기 전에 앱이 종료되거나 파티션이 재할당되면 그 레코드를 다시 읽습니다. 결제처럼 중복 실행을 막아야 하는 작업에는 중복을 판별할 키를 사용하세요.

핸들러가 실패하면 소비자는 해당 파티션을 `vaxcer.data.kafka.retry-backoff`(기본 1초) 동안 멈춘 뒤 같은 레코드를 다시 읽습니다. 재시도 횟수에는 제한이 없습니다. 레코드를 처리하기 전에는 그 파티션의 다음 레코드로 넘어가지 않습니다. 다른 파티션은 계속 처리합니다. 처리할 수 없는 레코드를 건너뛰려면 핸들러에서 따로 저장하고 정상 반환하세요.

네트워크 장애, 토픽 메타데이터 조회 시간 초과, 커밋 중 재할당이 발생하면 소비자가 다시 연결합니다.

다음 경우에는 오류를 기록하고 해당 구독을 중단합니다. 다른 구독과 앱은 계속 실행됩니다. 원인을 해결한 뒤 앱을 다시 시작하세요.

- Kafka가 토픽 이름을 거부합니다(`InvalidTopicException`).
- 인증이나 인가에 실패합니다.
- 오프셋을 복구할 수 없거나 브로커 버전을 지원하지 않습니다.
- 같은 `group.instance.id`를 쓰는 다른 소비자가 그룹에 참여합니다.
- 핸들러에서 `OutOfMemoryError`나 `InternalError` 같은 JVM 장애가 발생합니다. 이때 처리 중이던 레코드는 커밋하지 않습니다.

### 구독 중단 알림 {#subscription-stopped}

Kafka 모듈은 [헬스 체크](./health)를 등록하지 않으므로 구독이 중단돼도 준비 상태는 바뀌지 않습니다. 중단을 알려면 `org.vaxcer.messaging.SubscriptionStoppedObserver`를 Vaxel로 등록하세요. 구독이 중단되면 vaxcer가 `stopped(group, destination, cause)`를 한 번 호출합니다. 정상 종료나 재연결 때는 호출하지 않습니다.

### 취소와 종료

재할당으로 처리 중인 파티션을 반납하면 핸들러를 취소하고 오프셋을 커밋하지 않습니다. 새 소유자가 그 레코드를 다시 처리합니다.

앱 종료 시에는 새 레코드를 처리하지 않고, 진행 중인 핸들러가 끝나기를 `vaxcer.data.kafka.shutdown-timeout`(기본 10초) 동안 기다립니다. 이 시간이 지나면 핸들러를 취소하고 정리가 끝날 때까지 기다립니다. 핸들러가 코루틴 취소에 응답하지 않으면 앱 종료도 끝나지 않습니다.

### 레코드 정보와 구독 지연

토픽, 파티션, 오프셋, 타임스탬프가 필요하면 `MessageSubscription` 대신 `KafkaSubscription`을 구현하세요. 핸들러가 Kafka의 `ConsumerRecord`를 받습니다. 조회 모델과 읽은 위치를 같은 SQL 트랜잭션에 저장하려면 [Kafka로 SQL 조회 모델 갱신하기](./kafka-projection)를 참고하세요.

처리 결과를 측정하려면 `MessageObserver`를 Vaxel로 등록하세요. `SubscriptionLagObserver`를 등록하면 약 10초마다 파티션별 지연을 받습니다. 지연은 읽을 수 있는 끝 오프셋에서 다음에 처리할 오프셋을 뺀 값입니다. 오프셋 사이에 빈 번호가 있을 수 있어 남은 레코드 수와 다를 수 있습니다. 파티션을 반납하면 관측자는 `null`을 받습니다. [`vaxcer-metrics`](./metrics)는 이 값을 Prometheus 지표로 제공합니다.

## Kafka 클라이언트 설정

Kafka 클라이언트 속성은 원래 키 이름으로 지정하세요. 공통 TLS·SASL 설정은 `client-properties`에, 발행자와 소비자에만 적용할 설정은 각각 `producer-properties`와 `consumer-properties`에 둡니다. 같은 키는 역할별 값이 우선합니다.

```toml
[vaxcer.data.kafka]
bootstrap-servers = ["localhost:9092"]
retry-backoff = "250ms"

[vaxcer.data.kafka.client-properties]
"security.protocol" = "SSL"

[vaxcer.data.kafka.producer-properties]
"compression.type" = "lz4"
"linger.ms" = 10

[vaxcer.data.kafka.consumer-properties]
"auto.offset.reset" = "latest"
```

### 발행 확인과 멱등성

발행기는 기본으로 `acks=all`과 멱등 발행을 사용합니다. 리더의 확인만 기다리려면 `producer-properties`에 `acks = 1`을 넣으세요. 이 경우 리더가 레코드를 복제하기 전에 중단되면 확인을 받은 메시지도 사라질 수 있습니다. Kafka는 기본 멱등 발행도 끕니다. `"enable.idempotence" = true`를 직접 지정하려면 `acks=all` 등 Kafka의 멱등 발행 조건을 충족해야 합니다. [Kafka 발행자 설정](https://kafka.apache.org/44/configuration/producer-configs/)

기본 발행기는 확인 응답을 기다리므로 `acks=0`과 `transactional.id`를 허용하지 않습니다. 트랜잭션을 직접 관리하려면 자체 발행기를 `MessagePublisher` Vaxel로 등록하세요.

### 구독의 읽기 위치

`auto.offset.reset`은 그룹에 유효한 커밋 위치가 없을 때 시작할 위치입니다. vaxcer의 기본값은 `earliest`입니다. `latest`로 바꾸면 파티션 끝에서 시작하므로 그 전에 발행된 레코드는 처리하지 않습니다.

일반 구독은 기본으로 커밋된 트랜잭션의 레코드만 읽습니다. `"isolation.level" = "read_uncommitted"`를 지정하면 중단된 트랜잭션의 레코드도 받을 수 있습니다.

구독이 직접 관리하는 `group.id`, `max.poll.records`, `enable.auto.commit`은 바꿀 수 없습니다. SQL 조회 모델을 갱신하는 구독은 항상 `read_committed`로 읽고 DB 체크포인트에서 재개합니다.

## 토픽 ID와 오프셋 조회 {#topic-state}

브로커의 토픽 ID와 모든 파티션의 오프셋 범위를 조회하려면 `KafkaTopicInspector`를 주입하세요. 구독이 없거나 다른 인스턴스가 일부 파티션을 맡고 있어도 호출할 수 있습니다. 소비자의 브로커 주소와 보안 설정을 사용하므로 해당 계정에 토픽의 `DESCRIBE` 권한을 부여하세요.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.data.kafka.KafkaTopicInspector
import org.vaxcer.data.kafka.KafkaTopicState

@Component
class OrderTopic(private val topics: KafkaTopicInspector) {
    suspend fun state(): KafkaTopicState = topics.inspect("orders")
}
```

| 값 | 의미 |
|---|---|
| `topicId` | 토픽 ID. 토픽을 같은 이름으로 다시 만들면 달라집니다. |
| `partitions` | 파티션 번호별 오프셋 범위 |
| `startOffset` | 남아 있는 첫 오프셋 |
| `endOffsetExclusive` | 끝 경계. 이 오프셋은 범위에 포함되지 않습니다. |

빈 파티션에서는 두 오프셋이 같으며, 둘 다 0보다 클 수 있습니다. 오프셋 중간에 빈 번호가 있을 수 있으므로 두 값의 차이로 정확한 레코드 수를 계산할 수는 없습니다. 파티션마다 조회 시점도 조금씩 다릅니다.

`inspect`의 기본 격리 수준은 구독 설정과 관계없이 `IsolationLevel.READ_COMMITTED`입니다. 이때 끝 경계는 마지막 안정 오프셋(last stable offset)이고, 열린 트랜잭션이 있으면 고수위 오프셋(high watermark)보다 낮을 수 있습니다. 고수위 오프셋을 조회하려면 `org.apache.kafka.common.IsolationLevel.READ_UNCOMMITTED`를 전달하세요. [Kafka 오프셋 설명](https://kafka.apache.org/44/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html)

조회하는 동안 토픽 ID나 파티션 구성이 달라지면 `IllegalStateException`이 발생합니다. 이때는 다시 조회하고 저장해 둔 토픽 ID와 비교하세요. 토픽이 없거나 권한이 부족하면 Kafka 클라이언트 오류가 호출자에게 전달됩니다.

## 파티션 할당과 외부 체크포인트 {#partition-lifecycle}

파티션 할당, 반납, 소유권 상실 때 코드를 실행하려면 `KafkaSubscription.rebalanceListener`에 Kafka의 `ConsumerRebalanceListener`를 지정하세요. 할당 콜백은 체크포인트를 읽기 전에 실행됩니다. 반납과 소유권 상실 때는 실행 중인 핸들러에 취소를 요청한 뒤 콜백을 호출합니다. 콜백은 poll 스레드에서 실행되므로 짧게 유지하세요.

읽은 위치를 Kafka 대신 직접 저장하려면 `KafkaCheckpointSubscription`을 구현하세요.

- `nextOffset(partition)`은 다음에 읽을 오프셋을 반환합니다. 저장된 위치가 없으면 `null`을 반환하세요. 이때는 남아 있는 첫 오프셋에서 시작합니다.
- `handle`은 데이터 변경과 다음 오프셋을 같은 저장소에 함께 저장한 뒤 반환해야 합니다.
- 토픽을 다시 만들었는지 확인하려면 `nextOffsets(partitions, topicId)`를 재정의하고 저장해 둔 토픽 ID와 비교하세요.

저장된 오프셋이 Kafka에 남아 있는 범위를 벗어나면 소비자는 데이터를 건너뛰지 않고 구독을 중단합니다. 체크포인트가 이전 토픽을 가리키는 등 이어서 읽을 수 없는 상태를 발견했다면 `InvalidKafkaCheckpointException`을 일으키세요. 소비자는 시작 위치를 커밋하기 전에 구독을 중단합니다. 체크포인트를 복구한 뒤 앱을 재시작하세요. 저장소의 일시적인 장애에는 원래 예외를 그대로 전달하세요. 소비자가 다시 연결합니다.

Kafka의 그룹 지연 모니터링도 사용하려면 해당 구독에서 `commitOffsetsToKafka = true`로 지정하세요. 할당받은 시작 위치를 모두 검증한 뒤 Kafka에 커밋하고, 이후에는 핸들러가 성공할 때마다 다음 오프셋을 커밋합니다. 재시작 때는 계속 외부 저장소에서 위치를 읽습니다.
