---
description: Kafka 메시지 발행·구독, SQL 조회 모델 갱신, 커밋한 아웃박스 이벤트 발행
---

# Kafka

Kafka로 할 작업에 맞는 가이드를 고르세요. 모든 작업에 `vaxcer-data-kafka`가 필요합니다. SQL 조회 모델 갱신과 아웃박스에는 `vaxcer-data`와 R2DBC 드라이버도 추가하세요.

| 작업 | 사용할 기능 | 중복 가능성 |
|---|---|---|
| [메시지 발행과 구독](../../messaging) | `MessagePublisher`, `MessageSubscription` | 재시도나 재할당 때 같은 레코드를 다시 처리할 수 있습니다. |
| [Kafka 이벤트로 SQL 조회 모델 갱신](../../kafka-projection) | `SqlKafkaProjection` | 변경 내용과 다음 오프셋을 같은 DB 트랜잭션에 저장하므로 레코드마다 한 번만 반영합니다. |
| [SQL 커밋 후 Kafka 이벤트 발행](../../kafka-outbox) | `KafkaOutbox` | 같은 이벤트를 다시 보낼 수 있습니다. 소비자가 이벤트 ID로 중복을 판별합니다. |
