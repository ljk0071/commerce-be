# 관측: OTLP로 Grafana Cloud에 보내기

앱이 메트릭, 트레이스, 로그를 OTLP(http/protobuf)로 Grafana Cloud OTLP 게이트웨이에 직접 보낸다. 중간 수집기(Alloy 등)는 없다.
기본은 꺼져 있다. 아래 환경 변수가 없으면 앱은 OTLP로 아무것도 보내지 않고, 연결도 시도하지 않는다.

## 보내는 것

| 신호 | 내용 |
|------|------|
| 메트릭 | HTTP 서버(`http.server.requests`), 나가는 HTTP(`http.client.requests`, 토스), JVM(`jvm.*`), Hikari(`hikaricp.*`), Redis(Lettuce), JDBC |
| 트레이스 | 들어오는 HTTP 요청, 토스 API 호출(RestClient), JDBC 쿼리, Redis 명령 |
| 로그 | Logback 로그 전부. 로그 레코드에 trace id와 span id가 붙는다. 콘솔 줄에도 `[trace id-span id]`가 찍힌다 |

리소스 속성은 `service.name=commerce-be`(`spring.application.name`)와 `deployment.environment.name`(`DEPLOYMENT_ENVIRONMENT`, 기본 `local`)이다.

## 환경 변수

| 이름 | 필수 | 값 |
|------|------|----|
| `OTEL_EXPORTER_OTLP_ENDPOINT` | 켤 때 | Grafana Cloud OTLP 주소. 예: `https://otlp-gateway-prod-<region>.grafana.net/otlp`. 앱이 `/v1/metrics`, `/v1/traces`, `/v1/logs`를 붙인다 |
| `OTEL_EXPORTER_OTLP_HEADERS` | Grafana Cloud면 | Grafana Cloud가 만들어 주는 값을 그대로 쓴다. 형식은 `Authorization=Basic <base64(instance id:token)>`이고, 공백을 `%20`으로 써도 된다 |
| `DEPLOYMENT_ENVIRONMENT` | 아니오 | `prod`, `staging` 등. 기본 `local` |
| `OTEL_TRACES_SAMPLER_ARG` | 아니오 | 트레이스 샘플링 비율(0.0~1.0). 기본 `0.1`, local 프로필은 `1.0`. `MANAGEMENT_TRACING_SAMPLING_PROBABILITY`도 된다 |

- `OTEL_EXPORTER_OTLP_ENDPOINT`가 있으면 세 신호를 모두 켠다. 없으면 모두 끈다. 신호별 주소(`OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` 등)를 따로 줄 수도 있다.
- Spring Boot 4.2가 OpenTelemetry 표준 환경 변수를 `management.*` 속성으로 옮긴다(`management.opentelemetry.map-environment-variables`). 그래서 Grafana Cloud가 만들어 주는 변수를 그대로 쓰면 된다. `OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf`는 기본값과 같다.
- 토큰과 헤더 값은 환경 변수(또는 배포 환경의 비밀 저장소)로만 넣는다. 저장소, 채팅, 이슈에 붙이지 않는다.

예(값은 자리표시자):

```sh
export OTEL_EXPORTER_OTLP_ENDPOINT='https://otlp-gateway-prod-<region>.grafana.net/otlp'
export OTEL_EXPORTER_OTLP_HEADERS='Authorization=Basic%20<base64(instance id:token)>'
export DEPLOYMENT_ENVIRONMENT=prod
```

## Grafana Cloud에서 값 찾기

1. Grafana Cloud Portal에 로그인해 organization의 Overview에서 stack의 **Launch**(또는 stack 상세)로 들어간다.
2. **OpenTelemetry** 타일의 **Configure**를 누른다. 여기에 OTLP endpoint와 **Instance ID**가 있다. region마다 주소가 다를 수 있으니 이 타일의 값을 쓴다.
3. 같은 화면에서 토큰을 만든다. 화면이 범위를 정해 준다. access policy를 직접 만든다면 `metrics:write`, `logs:write`, `traces:write`를 준다.
4. 화면이 만들어 주는 `OTEL_EXPORTER_OTLP_ENDPOINT`와 `OTEL_EXPORTER_OTLP_HEADERS`를 그대로 배포 환경 변수에 넣는다.

참고: <https://grafana.com/docs/grafana-cloud/send-data/otlp/send-data-otlp/>

## 로컬에서 확인하기(grafana/otel-lgtm)

`compose.yml`의 `lgtm` 서비스(Grafana, Loki, Tempo, Prometheus 한 컨테이너)는 `observability` 프로필에만 있어 기본 `docker compose up`에서는 뜨지 않는다. 메모리를 많이 쓰니 확인할 때만 띄운다.

```sh
# Boot docker compose 지원은 서비스가 하나라도 떠 있으면 나머지를 띄우지 않는다. 그래서 한꺼번에 띄운다.
docker compose --profile observability up -d
OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4318 ./gradlew bootRun
```

- kandev worktree에서는 `COMPOSE_PROJECT_NAME=commerce-be-<task>`를 두 명령 모두에 붙여 main checkout의 컨테이너와 섞이지 않게 한다.
- 앱은 `OTEL_EXPORTER_OTLP_ENDPOINT`로만 lgtm에 연결한다. `lgtm` 서비스에는 `org.springframework.boot.ignore` 라벨이 있어 Boot docker compose 지원이 자동으로 연결하지 않는다.
- Grafana: <http://localhost:3030> (익명 로그인). 요청을 몇 번 보낸 뒤
  - **Explore > Tempo**에서 `service.name = commerce-be`의 trace를 연다. HTTP 요청 아래에 JDBC, Redis, 토스 호출 span이 보인다.
  - **Explore > Loki**에서 `{service_name="commerce-be"}`를 보고, 로그 줄의 trace id 링크로 Tempo의 trace로 간다. trace 화면의 **Logs for this span**으로 반대로도 간다.
  - **Explore > Prometheus**에서 `http_server_requests_seconds_count`, `jvm_memory_used_bytes`, `hikaricp_connections` 등을 본다.
- 끝나면 `docker compose --profile observability down`(볼륨을 남긴다)으로 내린다.

## 개인정보

- 요청 본문과 쿼리 파라미터 값은 기록하지 않는다. 들어오는 요청 span의 URL은 쿼리를 뺀 경로다. 나가는 요청 span에서는 전체 URL(`http.url`)을 뺀다(`ObservabilityConfig`). 토스 경로의 paymentKey와 쿼리 값이 들어 있어서다.
- JDBC span에는 `?` 자리표시자가 있는 SQL만 남고 바인딩 값은 남지 않는다(`jdbc.datasource-proxy.include-parameter-values` 기본값 false).
- Redis span에는 명령 이름만 남고 키와 값은 남지 않는다(Lettuce 기본값). 세션 키에 세션 id가 들어 있다.
- 로그 레코드에는 MDC, key-value, 메시지 인자를 속성으로 넣지 않는다(OpenTelemetry Logback appender 기본값). local 프로필의 SQL 바인딩 trace 로그(`org.hibernate.orm.jdbc.bind`)는 콘솔에만 남기고 OTLP로 보내지 않는다(`logback-spring.xml`).
- 예외가 난 span에는 예외 메시지가 남는다. 토스가 4xx로 답하면 토스 응답 본문(오류 코드와 메시지)이 메시지에 들어간다. 우리가 보낸 요청 본문은 들어가지 않는다. 타임아웃과 연결 오류의 메시지에는 Spring이 전체 URL을 넣으므로, 토스 클라이언트는 URL이 없는 메시지로 바꾼다(`TossClientConfiguration`).
- 로그 메시지 자체에 개인정보를 쓰지 않는다. 지금 로그는 주문, 결제 id와 우리가 토스에 넘긴 주문 id(`tossOrderId`)까지만 쓴다. 토스 paymentKey는 쓰지 않는다.
- `/actuator`는 health만 노출하고, 보안 규칙은 그대로다(인증이 필요하다).

## 구현 메모

- 의존성: `spring-boot-starter-opentelemetry`, `spring-boot-starter-actuator`(Boot BOM). Boot BOM에 없는 것 두 개는 Boot 4.2 레퍼런스가 안내하는 별도 프로젝트다.
  - `io.opentelemetry.instrumentation:opentelemetry-logback-appender-1.0`: Boot는 OTLP 로그 exporter만 만들고 Logback appender는 주지 않는다. BOM의 OpenTelemetry 1.68.0에 맞는 2.34.0-alpha.
  - `net.ttddyy.observation:datasource-micrometer-spring-boot`: Boot에는 JDBC 관측이 없다.
- 메트릭 exporter는 Boot 4.2에서 기본으로 켜져 있어 주소가 없으면 `localhost:4318`로 보내려 한다. `OtlpMetricsExportSwitch`가 주소가 있을 때만 켠다. 트레이스와 로그 exporter는 Boot가 주소가 있을 때만 만든다.
- 테스트: `OtlpExportTest`(가짜 OTLP 수신기로 세 신호, 인증 헤더, 리소스 속성, 로그의 trace id, 개인정보가 빠지는지), `CommerceBeApplicationTests`(기본은 exporter가 없다), `OtlpMetricsExportSwitchTest`.
