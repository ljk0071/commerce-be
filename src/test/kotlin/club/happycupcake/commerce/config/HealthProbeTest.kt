package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.assertj.MockMvcTester

/** 서버의 deploy.sh는 로그인 없이 readiness를 보고 새 컨테이너가 요청을 받을 수 있는지 판단한다. 상태만 보이고 세부 정보는 없다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class HealthProbeTest(@Autowired private val mvc: MockMvcTester, @Autowired private val groups: HealthEndpointGroups) {

    @Test
    fun `readiness는 DB와 Redis를 함께 보고, 다시 띄워도 낫지 않으므로 liveness는 보지 않는다`() {
        for (dependency in listOf("db", "redis")) {
            assertThat(groups.get("readiness")!!.isMember(dependency)).describedAs(dependency).isTrue()
            assertThat(groups.get("liveness")!!.isMember(dependency)).describedAs(dependency).isFalse()
        }
    }

    @Test
    fun `로그인하지 않아도 readiness와 liveness가 UP이다`() {
        for (probe in listOf("readiness", "liveness")) {
            val result = mvc.get().uri("/actuator/health/$probe").exchange()
            assertThat(result).hasStatus(HttpStatus.OK)
            assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("UP")
        }
    }

    @Test
    fun `health는 세부 구성 요소를 보여 주지 않는다`() {
        val result = mvc.get().uri("/actuator/health").exchange()
        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyText().doesNotContain("components")
    }
}
