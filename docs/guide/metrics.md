---
description: Prometheus로 HTTP 요청, 블로킹 작업, 연결 풀, 메시지 처리, JVM 메트릭 수집하기
---

# Prometheus 메트릭

HTTP 요청, 블로킹 작업, 연결 풀, 메시지 처리 메트릭을 Prometheus로 수집하려면 `vaxcer-metrics` 모듈을 추가하세요.

```kotlin
implementation("org.vaxcer:vaxcer-metrics:1.5.0")
```

메트릭은 기본으로 꺼져 있습니다. `profile.toml`에서 수집을 켜고 `runVaxcer`로 앱을 시작하세요.

```toml
[vaxcer.metrics]
enabled = true
path = "/metrics"
jvm = true
event-loop-lag-interval = "1s"
```

Prometheus 수집 대상에 앱의 주소와 `/metrics` 경로를 지정하세요. 경로를 바꿨다면 `path`에 지정한 값을 쓰세요. 보안 모듈을 사용하면 수집기에 해당 GET 경로를 읽을 권한을 부여하세요. 응답 형식은 수집기의 `Accept` 헤더를 따릅니다.

수집 응답에는 다음 메트릭이 포함됩니다. 히스토그램의 관측 횟수는 이름 뒤에 `_count`를 붙여 조회합니다.

| 메트릭 | 레이블 | 측정값 |
|---|---|---|
| `vaxcer_http_request_duration_seconds` | `method`, `route`, `status`, `outcome` | 요청이 디스패치된 시점부터 마지막 쓰기 완료 또는 연결 종료까지 걸린 시간 |
| `vaxcer_http_requests_active` | 없음 | 현재 처리 중인 요청 수. 마지막 쓰기나 연결 종료를 기다리는 요청도 포함 |
| `vaxcer_http_requests_rejected_total` | 없음 | 서버 전체 동시 요청 한도를 넘어 503으로 거절한 요청 수 |
| `vaxcer_http_response_write_timeouts_total` | 없음 | 쓰기 제한 시간을 넘겨 종료한 응답 스트림 수 |
| `vaxcer_event_loop_lag_seconds` | `loop` | I/O 이벤트 루프에 예약한 작업이 예정 시각보다 늦게 실행된 시간 |
| `vaxcer_blocking_running` | 없음 | 워커에서 실행 중인 작업 수 |
| `vaxcer_blocking_pending` | 없음 | 빈 워커를 기다리는 작업 수 |
| `vaxcer_blocking_queue_wait_seconds` | 없음 | 작업이 워커 대기열에 머문 시간 |
| `vaxcer_blocking_rejected_total` | `reason` | 거절한 작업 수. 대기열이 가득 차면 `full`, 대기 제한 시간을 넘기면 `timeout` |
| `vaxcer_db_pool_acquired` | 없음 | SQL 연결 풀에서 사용 중인 연결 수 |
| `vaxcer_db_pool_idle` | 없음 | SQL 연결 풀에서 바로 빌릴 수 있는 유휴 연결 수 |
| `vaxcer_db_pool_max` | 없음 | SQL 연결 풀의 최대 연결 수 |
| `vaxcer_db_pool_pending` | 없음 | SQL 연결을 기다리는 요청 수 |
| `vaxcer_db_pool_acquire_seconds` | [`outcome`](#데이터베이스-연결-풀) | SQL 연결을 얻는 데 걸린 시간 |
| `vaxcer_message_attempts_total` | `group`, `destination`, `outcome` | 메시지 처리 시도 횟수. `outcome`은 `success` 또는 `failure`이고, 재시도도 한 번의 시도로 셈 |
| `vaxcer_message_age_seconds` | `group`, `destination` | 메시지의 타임스탬프부터 처리에 성공한 시각까지 걸린 시간. 타임스탬프가 없는 메시지는 제외 |
| `vaxcer_message_offset_lag` | `group`, `destination`, `partition` | Kafka 파티션에서 마지막으로 처리한 위치와 끝 오프셋의 차이 |
| `vaxcer_grpc_call_duration_seconds` | `side`, `method`, `status` | [gRPC](./grpc) 호출 시간. `side`는 `server` 또는 `client` |
| `vaxcer_mongodb_pool_*` | [MongoDB](./data/mongodb) 참고 | MongoDB 연결 풀의 상태와 연결을 얻는 데 걸린 시간 |
| `jvm_*` | 메트릭마다 다름 | JVM의 메모리, 스레드, 가비지 컬렉션 정보 |

`vaxcer_http_request_duration_seconds`의 `route`에는 `/orders/{id}`처럼 등록한 경로 패턴이 들어갑니다. 경로를 찾지 못했거나 찾기 전에 끝난 요청은 `UNMATCHED`로 기록합니다. 응답을 끝까지 보내면 `outcome`이 `complete`, 중간에 끊기면 `incomplete`입니다. 상태 코드를 정하기 전에 끝난 요청의 `status`는 `UNKNOWN`입니다. 서버가 디스패치하기 전에 거절한 요청은 기록하지 않습니다.

메시지 메트릭은 Kafka와 RabbitMQ 구독에서 기록합니다. `destination`은 Kafka의 토픽 또는 RabbitMQ의 큐 이름입니다. `vaxcer_message_offset_lag`는 Kafka 구독에서만 주기적으로 측정합니다. 로그 압축 등으로 오프셋에 빈 구간이 생기면 대기 중인 메시지 수와 다를 수 있습니다.

이벤트 루프 지연은 기본으로 1초마다 측정합니다. `event-loop-lag-interval = "0s"`로 설정하면 이 측정만 끕니다. 루프 지연이 작아도 워커 대기 시간이 길면 [블로킹 작업](./execution-model)의 실행 시간과 대기열을 확인하세요.

앱의 메트릭을 추가하려면 `io.prometheus.metrics.model.registry.PrometheusRegistry`를 생성자로 주입받아 등록하세요. vaxcer의 메트릭과 같은 응답에 포함됩니다.

## 데이터베이스 연결 풀

`vaxcer-data`가 [R2DBC 연결 풀](./data/rdb/)을 만들면 Prometheus가 수집할 때마다 메트릭 모듈이 풀 상태를 읽습니다. `vaxcer_db_pool_acquired`가 계속 `vaxcer_db_pool_max`에 가깝고 `vaxcer_db_pool_pending`이 늘어나면 앱이 연결을 얼마나 오래 사용하는지 확인하세요.

`vaxcer_db_pool_acquire_seconds`는 풀에 연결을 요청한 시점부터 연결을 받거나 요청이 실패 또는 취소될 때까지 걸린 시간입니다. 대기, 연결 생성, 풀의 유효성 검사 시간을 포함합니다. 시작할 때의 연결 확인과 헬스 체크도 시도마다 결과를 하나씩 기록합니다.

| `outcome` | 의미 |
|---|---|
| `success` | 풀에서 연결을 받았습니다. |
| `timeout` | 연결을 얻는 동안 풀이나 드라이버가 시간 초과를 보고했습니다. |
| `cancelled` | 대기 중 호출자가 요청을 취소했습니다. 호출자 측 제한 시간이 지난 경우도 포함합니다. |
| `error` | 그 밖의 이유로 연결을 얻지 못했습니다. |

연결 획득 시간에는 쿼리 실행과 연결 반납 시간을 포함하지 않습니다. 현재 트랜잭션의 연결이나 인자로 받은 연결을 재사용하면 획득 시도 횟수가 늘지 않습니다.
