---
description: RabbitMQ에서 AMQP 0-9-1 메시지를 발행하고 구독하는 방법
---

# RabbitMQ 메시지 발행과 구독

RabbitMQ로 메시지를 주고받으려면 `vaxcer-data-rabbitmq`를 추가하세요. [Kafka 모듈](./messaging)과 같은 `MessagePublisher`, `MessageSubscription`, `Message` 인터페이스를 사용합니다.

```kotlin
implementation("org.vaxcer:vaxcer-data-rabbitmq:1.5.0")
```

## 브로커에 연결하고 리소스 선언하기

`config/profile.toml`에 `vaxcer.messaging.rabbitmq.uri`를 지정하면 RabbitMQ 모듈이 켜집니다. 이 예제에서 `orders` 익스체인지는 `order-work` 큐로 메시지를 보내고, `orders-dead` 익스체인지는 처리에 실패한 메시지를 `order-failed` 큐로 보냅니다.

```toml
[vaxcer.messaging.rabbitmq]
uri = "amqp://localhost:5672"
declare = true

[[vaxcer.messaging.rabbitmq.exchanges]]
name = "orders"

[[vaxcer.messaging.rabbitmq.exchanges]]
name = "orders-dead"

[[vaxcer.messaging.rabbitmq.queues]]
name = "order-work"
dead-letter-exchange = "orders-dead"
dead-letter-routing-key = "failed"

[[vaxcer.messaging.rabbitmq.queues]]
name = "order-failed"

[[vaxcer.messaging.rabbitmq.bindings]]
exchange = "orders"
queue = "order-work"
routing-key = "created"

[[vaxcer.messaging.rabbitmq.bindings]]
exchange = "orders-dead"
queue = "order-failed"
routing-key = "failed"
```

`declare = true`이면 앱이 시작하거나 다시 연결할 때 익스체인지, 큐, 바인딩 순서로 선언합니다. 이름이 같은 익스체인지나 큐가 브로커에 다른 속성으로 이미 있으면 선언이 실패합니다. 브로커에서 리소스를 관리한다면 `declare = false`로 두고 앱을 시작하기 전에 큐와 라우팅을 구성하세요. 데드 레터 익스체인지는 [RabbitMQ 정책](https://www.rabbitmq.com/docs/dlx)으로도 지정할 수 있습니다.

연결, 선언, 구독 중 하나라도 실패하면 앱이 시작되지 않습니다.

사용자 이름, 비밀번호, 가상 호스트는 `amqp://user:password@host:5672/vhost`처럼 URI에 넣으세요. 비밀번호를 설정 파일에 남기지 않으려면 환경 변수 `VAXCER_MESSAGING_RABBITMQ_URI`로 URI를 지정하세요. TLS로 연결하려면 `amqps://`를 사용하세요. 클라이언트는 JVM의 신뢰 저장소로 인증서를 검증하고 호스트 이름도 확인합니다.

## 메시지 주고받기

다음 예제는 `orders` 익스체인지로 주문 ID를 발행하고 `order-work` 큐에서 받아 처리합니다.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessagePublisher
import org.vaxcer.messaging.MessageSubscription

@Component
class OrderEvents(private val publisher: MessagePublisher) {
    suspend fun created(orderId: String) {
        publisher.publish("orders/created", Message(orderId.encodeToByteArray()))
    }
}

@Component
class OrderListener(private val orders: Orders) : MessageSubscription {
    override val destination = "order-work"
    override val group = "fulfillment"

    override suspend fun handle(message: Message) {
        orders.fulfill(requireNotNull(message.payload).decodeToString())
    }
}
```

### 발행

`publish(destination, message)`에서 첫 번째 `/` 앞은 익스체인지 이름이고 뒤는 라우팅 키입니다. `/`가 없으면 `destination`과 이름이 같은 큐로 보냅니다. 익스체인지와 라우팅 키를 따로 전달하려면 `RabbitMqPublisher.publish(exchange, routingKey, message)`를 사용하세요.

메시지는 영속 메시지로 발행합니다. `publish`는 [브로커의 발행 확인](https://www.rabbitmq.com/docs/confirms)을 받은 뒤 반환합니다. 앱은 메시지를 한 건씩 발행하고 확인을 기다리므로 동시에 호출하면 앞선 발행이 끝날 때까지 기다립니다.

브로커가 거절하거나, `confirm-timeout` 안에 확인이 오지 않거나, 메시지를 받을 큐가 없으면 호출이 실패합니다. **제한 시간이 지나거나, 연결이 끊기거나, 호출이 취소돼도 브로커가 메시지를 이미 받았을 수 있습니다.** 이때 다시 발행하면 메시지가 중복될 수 있습니다.

### 구독

`MessageSubscription`의 `destination`은 큐 이름이고 `group`은 메트릭 레이블입니다. 여러 인스턴스가 같은 큐를 구독하면 메시지를 나눠 처리합니다. 다른 구독자가 각 메시지의 사본을 받아야 한다면 별도 큐를 익스체인지에 바인딩하세요. 한 앱에는 큐마다 구독을 하나만 등록할 수 있습니다.

### 헤더

메시지 헤더는 AMQP 헤더로 보냅니다. 이름이 같은 헤더의 값은 AMQP 배열로 묶습니다. 이름이 다른 헤더의 순서는 바뀔 수 있습니다. `x-vaxcer-key`와 `x-vaxcer-null-payload`는 메시지 키와 `null` 본문을 표시하는 헤더이므로 앱에서 사용하지 마세요.

### Kafka와 함께 사용하기

한 앱에서 Kafka 모듈도 켰다면 RabbitMQ 구독은 `BrokerMessageSubscription`으로 구현하고 `broker`를 `"rabbitmq"`로 지정하세요. 브로커를 지정하지 않은 구독은 Kafka가 처리합니다. 발행할 때는 `RabbitMqPublisher`나 `KafkaPublisher`를 주입해 브로커를 선택하세요.

## 실패를 처리하고 브로커 상태 확인하기

각 구독은 한 번에 메시지 하나를 처리하고, 핸들러가 성공하면 브로커에 수신을 확인합니다. 핸들러가 실패하면 `retry-backoff`만큼 기다렸다가 최대 `max-retries`번 더 시도합니다. 기본값에서는 핸들러를 최대 네 번 실행합니다. 재시도하는 동안 그 구독의 다음 메시지는 기다립니다.

모든 시도가 실패하면 메시지를 거절합니다. RabbitMQ는 거절한 메시지를 큐의 데드 레터 익스체인지로 보냅니다. **데드 레터 익스체인지가 없으면 RabbitMQ가 메시지를 버립니다.**

**같은 메시지를 두 번 이상 처리할 수 있습니다.** 수신을 확인하기 전에 연결이 끊기거나 앱이 종료되면 RabbitMQ가 메시지를 큐로 되돌려 다시 전달합니다. 이때 재시도 횟수도 새로 셉니다. 같은 메시지를 여러 번 처리해도 결과가 같도록 핸들러를 작성하세요.

### 재연결과 구독 중단

연결이 끊기면 소비자가 1초 간격으로 다시 연결합니다. 실행 중에 큐가 삭제된 경우에도 큐가 다시 생길 때까지 연결을 시도합니다.

브로커가 권한(403)이나 사전 조건(406) 오류를 반환하거나 핸들러에서 `OutOfMemoryError`나 `InternalError` 같은 JVM 장애가 발생하면 해당 구독을 중단합니다. 중단을 알려면 [`SubscriptionStoppedObserver`](./messaging#subscription-stopped)를 Vaxel로 등록하세요. 원인을 해결한 뒤 앱을 다시 시작하세요.

### 앱 종료

앱 종료가 시작되면 실행 중인 핸들러를 바로 취소하고 정리가 끝나기를 `connection-timeout`까지 기다립니다. 수신을 확인하지 않은 메시지는 큐로 돌아가 다시 처리됩니다.

### 상태 확인과 메트릭

`rabbitmq` [헬스 체크](./health)는 준비 상태에 포함됩니다. 구독이 하나라도 끊기거나 중단되면 `DOWN`입니다. 구독이 없는 앱에서는 브로커 연결을 확인하고 끊겼으면 다시 연결합니다.

[`vaxcer-metrics`](./metrics)를 추가하면 핸들러를 실행할 때마다 `vaxcer_message_attempts_total`을 기록합니다. 메시지에 타임스탬프가 있으면 처리에 성공했을 때 `vaxcer_message_age_seconds`도 기록합니다. 레이블은 구독 그룹과 큐 이름입니다.

## 추적 컨텍스트 전달하기

메시지 헤더로 추적 컨텍스트를 전달하려면 [`vaxcer-tracing`](./tracing)을 추가하세요. RabbitMQ에서만 전달하려면 `build.gradle.kts`에 OpenTelemetry Kotlin 확장 라이브러리만 추가하세요.

```kotlin
runtimeOnly("io.opentelemetry:opentelemetry-extension-kotlin:1.68.0")
```

발행기는 현재 컨텍스트를 헤더에 넣고, 구독 핸들러는 재시도할 때도 받은 컨텍스트를 유지합니다. 앱이나 전역 OpenTelemetry에 설정한 전파기를 사용하며 기본값은 W3C Trace Context입니다.

## 설정 {#configuration}

모든 키는 `vaxcer.messaging.rabbitmq` 아래에 둡니다.

| 키 | 기본값 | 동작 |
| --- | --- | --- |
| `uri` | 없음 | 지정하면 모듈이 켜집니다. 호스트를 포함한 `amqp://` 또는 `amqps://` URI입니다 |
| `declare` | `false` | 연결을 열 때 설정한 리소스를 선언합니다 |
| `exchanges` | 빈 목록 | 각 항목의 `name`은 필수입니다. `type`은 `direct`(기본값), `topic`, `fanout` 중 하나입니다. `durable`의 기본값은 `true`입니다 |
| `queues` | 빈 목록 | 각 항목의 `name`은 필수입니다. `durable`의 기본값은 `true`입니다. `dead-letter-exchange`로 데드 레터 익스체인지를 설정합니다. `dead-letter-routing-key`를 지정하면 기존 라우팅 키 대신 사용합니다 |
| `bindings` | 빈 목록 | 각 항목의 `exchange`와 `queue`는 필수입니다. `routing-key`의 기본값은 빈 문자열입니다 |
| `prefetch` | `16` | 구독당 확인을 기다리는 최대 메시지 수입니다. `1`부터 `65535`까지 설정할 수 있습니다 |
| `max-retries` | `3` | 메시지를 전달받을 때마다 첫 실패 뒤에 더 시도할 횟수입니다. `0`이면 첫 실패 후 메시지를 거절합니다 |
| `retry-backoff` | `1s` | 처리 재시도 전 대기 시간입니다. `0` 이상의 유한한 시간입니다 |
| `connection-timeout` | `5s` | TCP 연결, AMQP 핸드셰이크, 채널 RPC 각각의 제한 시간입니다. `1ms`부터 `2147483647ms`까지 설정할 수 있습니다 |
| `confirm-timeout` | `5s` | 발행 후 브로커 확인을 기다리는 시간입니다. `1ms` 이상의 유한한 시간입니다 |
