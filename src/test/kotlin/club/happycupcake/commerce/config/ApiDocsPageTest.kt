package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.assertj.MockMvcTester

/** local 프로필은 Scalar 문서 페이지를 켠다. 문서 파일은 테스트용 리소스(src/test/resources/docs)로 대신한다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ApiDocsPageTest(@Autowired private val mvc: MockMvcTester) {

    @Test
    fun `로그인하지 않아도 문서 페이지가 열리고 OpenAPI 문서 경로를 가리킨다`() {
        val result = mvc.get().uri("/docs").accept(MediaType.TEXT_HTML).exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).hasContentTypeCompatibleWith(MediaType.TEXT_HTML)
        assertThat(result).bodyText().contains("/docs/openapi3.yaml")
    }

    @Test
    fun `OpenAPI 문서를 classpath의 docs 폴더에서 내준다`() {
        val result = mvc.get().uri("/docs/openapi3.yaml").exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyText().startsWith("openapi: 3")
    }
}

/** local이 아닌 프로필(운영)은 문서 페이지가 없다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class ApiDocsPageDisabledTest(@Autowired private val mvc: MockMvcTester) {

    @Test
    fun `문서 페이지와 OpenAPI 문서가 404다`() {
        assertThat(mvc.get().uri("/docs").exchange()).hasStatus(HttpStatus.NOT_FOUND)
        assertThat(mvc.get().uri("/docs/openapi3.yaml").exchange()).hasStatus(HttpStatus.NOT_FOUND)
    }
}
