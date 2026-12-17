---
description: Kafka 메시지 발행·구독, SQL 조회 모델 갱신, 커밋한 아웃박스 이벤트 발행
---

# Kafka

메시지를 주고받으려면 `vaxcer-data-kafka`를 추가하세요. SQL 프로젝션과 아웃박스를 사용하려면 `vaxcer-data`와 R2DBC 드라이버도 추가하세요.

- [일반 구독](../../messaging)에서는 핸들러가 레코드 처리에 성공하면 다음 오프셋을 Kafka에 커밋합니다.
- [Kafka 이벤트로 SQL 조회 모델을 갱신](../../kafka-projection)할 때는 `SqlKafkaProjection`을 쓰세요. 조회 모델의 변경 내용과 다음 오프셋이 같은 DB 트랜잭션에 저장됩니다. 앱을 다시 시작하면 저장한 오프셋부터 읽습니다.
- [SQL 커밋 후 Kafka 이벤트를 발행](../../kafka-outbox)하려면 `KafkaOutbox`로 이벤트를 업무 데이터와 함께 저장하세요. 워커가 커밋된 이벤트를 읽어 Kafka로 보냅니다.
