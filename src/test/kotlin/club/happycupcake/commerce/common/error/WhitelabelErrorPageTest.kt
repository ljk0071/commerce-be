package club.happycupcake.commerce.common.error

import club.happycupcake.commerce.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import

/**
 * The browser error page stays off. Boot 4 reads spring.web.error.whitelabel.enabled; the old
 * server.error.whitelabel.enabled is ignored without an error, which is how the page came back once.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class)
class WhitelabelErrorPageTest(@Autowired private val context: ApplicationContext) {

    @Test
    fun `기본 오류 페이지(Whitelabel)를 만들지 않는다`() {
        assertThat(context.containsBean("error")).isFalse()
    }
}
