package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.assertj.MockMvcTester

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CsrfTest(@Autowired private val mvc: MockMvcTester) {

    @Test
    fun `GET 응답에 XSRF-TOKEN 쿠키가 내려온다`() {
        val result = mvc.get().uri("/api/v1/categories").exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).cookies().containsCookie("XSRF-TOKEN")
    }

    @Test
    fun `CSRF 토큰 없는 POST는 403 Problem이다`() {
        val result = mvc.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}").exchange()

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN)
        assertThat(result).hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(403)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("FORBIDDEN")
    }

    @Test
    fun `XSRF-TOKEN 쿠키 값을 X-XSRF-TOKEN 헤더로 보내면 CSRF 검사를 통과한다`() {
        val result =
            mvc.post().uri("/api/v1/auth/login")
                .cookie(Cookie("XSRF-TOKEN", "token-value"))
                .header("X-XSRF-TOKEN", "token-value")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .exchange()

        // CSRF는 통과했고, 빈 본문이라 로그인 핸들러가 400을 준다.
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
    }
}
