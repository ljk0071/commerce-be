package club.happycupcake.commerce.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.SpringApplication
import org.springframework.mock.env.MockEnvironment

class OtlpMetricsExportSwitchTest {

    private fun enabled(vararg properties: Pair<String, String>): String? {
        val environment = MockEnvironment()
        properties.forEach { (key, value) -> environment.setProperty(key, value) }
        OtlpMetricsExportSwitch().postProcessEnvironment(environment, SpringApplication())
        return environment.getProperty(OtlpMetricsExportSwitch.ENABLED)
    }

    @Test
    fun `주소가 없으면 끈다`() {
        assertThat(enabled()).isEqualTo("false")
        assertThat(enabled("OTEL_EXPORTER_OTLP_ENDPOINT" to "")).isEqualTo("false")
    }

    @Test
    fun `공통 주소나 메트릭 주소가 있으면 켠다`() {
        assertThat(enabled("OTEL_EXPORTER_OTLP_ENDPOINT" to "https://otlp.example.com/otlp")).isEqualTo("true")
        assertThat(enabled("OTEL_EXPORTER_OTLP_METRICS_ENDPOINT" to "https://otlp.example.com/otlp/v1/metrics")).isEqualTo("true")
        assertThat(enabled("management.opentelemetry.otlp.endpoint" to "https://otlp.example.com/otlp")).isEqualTo("true")
        assertThat(enabled("management.otlp.metrics.export.url" to "https://otlp.example.com/otlp/v1/metrics")).isEqualTo("true")
    }

    @Test
    fun `직접 정한 값이 이긴다`() {
        assertThat(enabled("OTEL_EXPORTER_OTLP_ENDPOINT" to "https://otlp.example.com/otlp", OtlpMetricsExportSwitch.ENABLED to "false"))
            .isEqualTo("false")
    }
}
