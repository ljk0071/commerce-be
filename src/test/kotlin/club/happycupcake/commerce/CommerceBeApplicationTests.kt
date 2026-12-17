package club.happycupcake.commerce

import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.trace.export.SpanExporter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import

@SpringBootTest
@Import(TestcontainersConfiguration::class)
class CommerceBeApplicationTests(@Autowired private val context: ApplicationContext) {

    @Test fun contextLoads() {}

    /** OTLP 주소가 없으면(기본) 메트릭, 트레이스, 로그를 보낼 곳을 만들지 않아 연결을 시도하지 않는다. 켠 경우는 OtlpExportTest. */
    @Test
    fun `OTLP 주소가 없으면 내보내지 않는다`() {
        // micrometer-registry-otlp는 runtime 의존성이라 이름으로 찾는다.
        assertThat(context.getBeanNamesForType(Class.forName("io.micrometer.registry.otlp.OtlpMeterRegistry"))).isEmpty()
        assertThat(context.getBeansOfType(SpanExporter::class.java)).isEmpty()
        assertThat(context.getBeansOfType(LogRecordExporter::class.java)).isEmpty()
    }
}
