---
description: Kafka 메시지 발행·구독, SQL 조회 모델 갱신, 커밋한 아웃박스 이벤트 발행
---

# Kafka

Kafka로 할 작업에 맞는 가이드를 고르세요. 모든 작업에 `vaxcer-data-kafka`가 필요합니다. SQL 조회 모델 갱신과 아웃박스에는 `vaxcer-data`와 R2DBC 드라이버도 추가하세요.

| 작업 | 사용할 기능 | 중복 가능성 |
|---|---|---|
| [메시지 발행과 구독](../../messaging) | `MessagePublisher`, `MessageSubscription` | 재시도나 재할당 때 같은 레코드를 다시 처리할 수 있습니다. |
| [Kafka 이벤트로 SQL 조회 모델 갱신](../../kafka-projection) | `SqlKafkaProjection` | 레코드 하나의 SQL 변경은 한 번만 저장합니다. 변경 내용과 다음 오프셋을 같은 DB 트랜잭션에 저장하기 때문입니다. 같은 이벤트가 두 레코드로 발행되면 두 번 반영합니다. 토픽을 다시 만들었다면 [체크포인트를 확인하세요](../../kafka-projection). |
| [SQL 커밋 후 Kafka 이벤트 발행](../../kafka-outbox) | `KafkaOutbox` | 같은 이벤트를 다시 보낼 수 있습니다. 이벤트를 받는 코드에서 이벤트 ID로 중복을 걸러 내세요. |
