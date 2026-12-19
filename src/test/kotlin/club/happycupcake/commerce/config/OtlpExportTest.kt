package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.payments.toss.TossPaymentsApi
import club.happycupcake.commerce.support.FakeOtlpReceiver
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.FakeTossServer
import io.micrometer.observation.Observation
import io.micrometer.observation.ObservationRegistry
import io.micrometer.tracing.Tracer
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.trace.SdkTracerProvider
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import java.util.function.Supplier
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.assertj.MockMvcTester

/**
 * 주소가 있으면 메트릭, 트레이스, 로그를 OTLP로 보낸다. 주소와 헤더는 OTEL_EXPORTER_OTLP_ENDPOINT와 OTEL_EXPORTER_OTLP_HEADERS를
 * Boot가 옮긴 것과 같은 속성으로 준다. 메트릭을 켜는 [OtlpMetricsExportSwitch]는 그보다 먼저 돌아서 따로 시험한다(OtlpMetricsExportSwitchTest).
 * 받는 쪽은 [FakeOtlpReceiver]다. 1초마다 보내는 메트릭이 다른 테스트에 남지 않도록 컨텍스트를 닫는다.
 */
@SpringBootTest(
    properties = [
        "management.otlp.metrics.export.enabled=true",
        "management.otlp.metrics.export.step=1s",
        "management.tracing.sampling.probability=1.0",
    ],
)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, FakeTossConfiguration::class)
@DirtiesContext
@ExtendWith(OutputCaptureExtension::class)
class OtlpExportTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val toss: TossPaymentsApi,
    @Autowired private val tossPayments: TossPayments,
    @Autowired private val tossServer: FakeTossServer,
    @Autowired private val redis: StringRedisTemplate,
    @Autowired private val observations: ObservationRegistry,
    @Autowired private val tracer: Tracer,
    @Autowired private val tracerProvider: SdkTracerProvider,
    @Autowired private val loggerProvider: SdkLoggerProvider,
) {

    @Test
    fun `메트릭, 트레이스, 로그를 인증 헤더와 함께 보내고 개인정보와 쿼리 값은 보내지 않는다`(output: CapturedOutput) {
        assertThat(mvc.get().uri("/api/v1/products?q=$QUERY_MARKER")).hasStatusOk()
        mvc.post().uri("/api/v1/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
            .content("""{"email":"$EMAIL_MARKER","password":"password123"}""").exchange()
        runCatching { toss.get(PAYMENT_KEY_MARKER) }
        // 타임아웃과 5xx. Spring의 예외 메시지에는 전체 URL이 들어가고, 예외 메시지는 span과 로그에 남는다.
        tossServer.onLookUp(PAYMENT_KEY_MARKER) { Thread.sleep(FakeTossServer.SLOW_MILLIS) }
        tossPayments.lookUp(PAYMENT_KEY_MARKER, "order-1", 1_000)
        tossServer.outage(PAYMENT_KEY_MARKER)
        tossPayments.lookUp(PAYMENT_KEY_MARKER, "order-1", 1_000)
        redis.hasKey("otlp-export-check")
        val traceId: String = Observation.createNotStarted("otlp.export.check", observations).observe(
            Supplier {
                log.info("otlp export check")
                tracer.currentSpan()!!.context().traceId()
            },
        )

        tracerProvider.forceFlush().join(10, TimeUnit.SECONDS)
        loggerProvider.forceFlush().join(10, TimeUnit.SECONDS)
        await().atMost(Duration.ofSeconds(20)).untilAsserted {
            assertThat(receiver.text("/v1/metrics"))
                .contains("http.server.requests", "http.client.requests", "jvm.memory.used", "hikaricp.connections", "lettuce")
        }

        val traces = receiver.text("/v1/traces")
        val logs = receiver.text("/v1/logs")
        // HTTP 서버, 토스 호출(경로 템플릿), JDBC 쿼리, Redis 명령
        assertThat(traces).contains("/api/{version}/products", "/v1/payments/{paymentKey}", "jdbc.query[0]", "EXISTS")
        // 리소스 속성
        for (signal in listOf(traces, logs, receiver.text("/v1/metrics"))) {
            assertThat(signal).contains("commerce-be", "deployment.environment.name", "local")
        }
        assertThat(receiver.received.map { it.path }).contains("/v1/metrics", "/v1/traces", "/v1/logs")
        assertThat(receiver.received).allSatisfy { assertThat(it.authorization).isEqualTo(AUTHORIZATION) }

        // 로그 레코드에 trace id가 붙고, 콘솔 줄에도 trace id가 찍힌다.
        val traceIdBytes = String(HexFormat.of().parseHex(traceId), Charsets.ISO_8859_1)
        assertThat(logs).contains("otlp export check", traceIdBytes)
        assertThat(output.lines().single { it.endsWith("otlp export check") }).contains(traceId)

        // 쿼리 값, 요청 본문(로그인 이메일, 로컬 프로필의 SQL 바인딩 로그), 토스 paymentKey는 어디로도 나가지 않는다.
        val all = receiver.received.joinToString("") { it.text }
        assertThat(all).doesNotContain(QUERY_MARKER, EMAIL_MARKER, PAYMENT_KEY_MARKER)
        assertThat(traces).contains("HttpTimeoutException") // 예외 메시지는 span과 로그에 남는다: 위 검사가 헛돌지 않았다는 뜻이다.
        assertThat(output).contains("토스 결제 조회 응답 없음").doesNotContain(PAYMENT_KEY_MARKER)
        assertThat(output).contains(EMAIL_MARKER) // 바인딩 로그는 콘솔에는 남는다: 위 검사가 헛돌지 않았다는 뜻이다.
    }

    companion object {
        private val log = LoggerFactory.getLogger(OtlpExportTest::class.java)
        private const val QUERY_MARKER = "pii-query-marker"
        private const val EMAIL_MARKER = "pii-body-marker@example.com"
        private const val PAYMENT_KEY_MARKER = "pii-payment-key-marker"
        private const val AUTHORIZATION = "Basic <token>"

        private val receiver = FakeOtlpReceiver()

        @JvmStatic
        @DynamicPropertySource
        fun otlp(registry: DynamicPropertyRegistry) {
            registry.add("management.otlp.metrics.export.url") { "${receiver.baseUrl}/v1/metrics" }
            registry.add("management.opentelemetry.tracing.export.otlp.endpoint") { "${receiver.baseUrl}/v1/traces" }
            registry.add("management.opentelemetry.logging.export.otlp.endpoint") { "${receiver.baseUrl}/v1/logs" }
            registry.add("management.otlp.metrics.export.headers.Authorization") { AUTHORIZATION }
            registry.add("management.opentelemetry.tracing.export.otlp.headers.Authorization") { AUTHORIZATION }
            registry.add("management.opentelemetry.logging.export.otlp.headers.Authorization") { AUTHORIZATION }
        }

        @JvmStatic
        @AfterAll
        fun stopReceiver() = receiver.close()
    }
}
