package club.happycupcake.commerce.common.error

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.common.UuidV7
import club.happycupcake.commerce.common.turnstile.HumanCheck
import club.happycupcake.commerce.common.turnstile.TurnstileApi
import club.happycupcake.commerce.common.turnstile.TurnstileProperties
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.web.servlet.assertj.MockMvcTester

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ApiErrorResponseTest(@Autowired private val mvc: MockMvcTester) {

    @Test
    fun `세션 없이 보호된 경로를 부르면 401 Problem을 준다`() {
        val result = mvc.get().uri("/api/v1/me").exchange()

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(result).hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNAUTHORIZED")
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(401)
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Unauthorized")
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("로그인이 필요합니다.")
    }

    @Test
    fun `없는 세션 쿠키도 같은 401 Problem을 준다`() {
        val result = mvc.get().uri("/api/v1/me").cookie(Cookie("SESSION", "bm8tc3VjaC1zZXNzaW9u")).exchange()

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(result).hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNAUTHORIZED")
    }

    @Test
    fun `공개 경로는 세션 없이 통과하고 세션 쿠키를 만들지 않는다`() {
        val result = mvc.get().uri("/api/v1/categories").exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).cookies().doesNotContainCookie("SESSION")
    }

    @Test
    fun `핸들러가 없는 공개 경로는 HTML이 아닌 404 Problem을 준다`() {
        val result = mvc.get().uri("/api/v1/products/{id}", UuidV7.generate()).accept(MediaType.TEXT_HTML).exchange()

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND)
        assertThat(result).hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND")
    }

    @Test
    fun `api 밖의 경로는 버전을 요구하지 않고 없으면 404 Problem을 준다`() {
        val result = mvc.get().uri("/docs/no-such-file.yaml").exchange()

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND")
    }

    @Test
    fun `지원하지 않는 HTTP 메서드는 405 UNSUPPORTED_REQUEST다`() {
        val result = mvc.get().uri("/api/v1/auth/signup").with(user("member")).exchange()

        assertThat(result).hasStatus(HttpStatus.METHOD_NOT_ALLOWED)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNSUPPORTED_REQUEST")
    }

    @Test
    fun `낙관적 잠금 실패는 409 CONFLICT다`() {
        val response = GlobalExceptionHandler(HumanCheck(Mockito.mock(TurnstileApi::class.java), TurnstileProperties())).handleOptimisticLocking(ObjectOptimisticLockingFailureException(Any::class.java, 1L))

        assertThat(response.statusCode).isEqualTo(HttpStatus.CONFLICT)
        assertThat(response.body?.properties?.get("code").toString()).isEqualTo("CONFLICT")
    }
}
