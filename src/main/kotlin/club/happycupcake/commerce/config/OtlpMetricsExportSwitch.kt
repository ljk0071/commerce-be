package club.happycupcake.commerce.config

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.MapPropertySource

/**
 * OTLP 메트릭 내보내기를 주소가 있을 때만 켠다. Boot 4.2는 `management.otlp.metrics.export.enabled`가 기본 true여서,
 * 주소가 없으면 Micrometer 기본 주소(localhost:4318)로 1분마다 보내려 한다. 트레이스와 로그는 Boot가 주소가 있을 때만 exporter를 만든다.
 * 우선순위가 가장 낮은 값으로 넣으므로, 설정 파일이나 환경 변수(OTEL_METRICS_EXPORTER 등)로 정한 값이 이긴다.
 * META-INF/spring.factories로 등록한다.
 */
class OtlpMetricsExportSwitch : EnvironmentPostProcessor {

    override fun postProcessEnvironment(environment: ConfigurableEnvironment, application: SpringApplication) {
        val enabled = ENDPOINTS.any { !environment.getProperty(it).isNullOrBlank() }
        environment.propertySources.addLast(MapPropertySource(NAME, mapOf(ENABLED to enabled.toString())))
    }

    companion object {
        const val ENABLED = "management.otlp.metrics.export.enabled"
        private const val NAME = "otlpMetricsExportSwitch"

        // 환경 변수는 Boot가 속성으로 옮기기 전에 이 클래스가 먼저 불릴 수 있어 그대로도 본다.
        private val ENDPOINTS = listOf(
            "management.otlp.metrics.export.url",
            "management.opentelemetry.otlp.endpoint",
            "OTEL_EXPORTER_OTLP_METRICS_ENDPOINT",
            "OTEL_EXPORTER_OTLP_ENDPOINT",
        )
    }
}
