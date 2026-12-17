package club.happycupcake.commerce.config

import io.micrometer.observation.ObservationFilter
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender
import org.springframework.beans.factory.InitializingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.observation.ClientRequestObservationContext

/** OTLP 내보내기(docs/observability.md). 설정은 application.yaml의 `management`, 켜는 조건은 [OtlpMetricsExportSwitch]에 있다. */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfig {

    /** logback-spring.xml의 OTEL appender가 쓸 OpenTelemetry를 넘긴다. Boot 4.2 레퍼런스(Loggers > OpenTelemetry)의 방법이다. */
    @Bean
    fun openTelemetryAppenderInitializer(openTelemetry: OpenTelemetry) =
        InitializingBean { OpenTelemetryAppender.install(openTelemetry) }

    /**
     * 나가는 요청의 span과 메트릭에서 전체 URL(`http.url`)을 뺀다. 토스 조회와 취소는 경로에 paymentKey가 있고, URL에는 쿼리 값도 들어간다.
     * 경로 템플릿(`uri`, 예: `/v1/payments/{paymentKey}`)과 `client.name`은 남는다. 들어오는 요청의 `http.url`은 쿼리가 없는 경로다.
     */
    @Bean
    fun dropClientRequestUrl() = ObservationFilter { context ->
        if (context is ClientRequestObservationContext) context.removeHighCardinalityKeyValue("http.url")
        context
    }
}
