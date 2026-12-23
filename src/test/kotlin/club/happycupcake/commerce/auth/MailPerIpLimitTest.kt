package club.happycupcake.commerce.auth

import club.happycupcake.commerce.TestcontainersConfiguration
import jakarta.servlet.http.Cookie
import java.util.UUID
import kotlin.random.Random
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/** 메일 요청의 IP별 제한. 다른 테스트는 모두 한 IP에서 메일을 보내므로 local 프로필이 늘려 둔 횟수를 여기서만 운영 값으로 되돌린다. */
@SpringBootTest(properties = ["commerce.account-mail.hourly-limit-per-ip=10"])
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class MailPerIpLimitTest(@Autowired private val mvc: MockMvcTester) {

    @Test
    fun `이메일을 바꿔 가며 요청해도 같은 IP면 열한 번째에 429이고, 다른 IP는 보낼 수 있다`() {
        for (path in listOf("signup", "password-reset")) {
            val ip = "10.${Random.nextInt(256)}.${Random.nextInt(256)}.${Random.nextInt(1, 255)}"
            repeat(10) { assertThat(requestMail(path, ip)).hasStatus(HttpStatus.ACCEPTED) }

            // Cloudflare는 프론트엔드가 넣은 접속자 IP 뒤에 자기 주소를 덧붙인다.
            val limited = requestMail(path, "$ip, 2a06:98c0:3600::103")

            assertThat(limited).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
            assertThat(limited).bodyJson().extractingPath("$.code").isEqualTo("TOO_MANY_REQUESTS")
            assertThat(limited.response.getHeader("Retry-After")!!.toInt()).isBetween(1, 360)
            assertThat(requestMail(path, "192.0.2.${Random.nextInt(1, 255)}")).hasStatus(HttpStatus.ACCEPTED)
        }
    }

    @Test
    fun `IPv6는 앞 64비트가 같으면 같은 IP로 센다`() {
        val network = "2001:db8:${hex()}:${hex()}"
        repeat(10) { assertThat(requestMail("signup", "$network:${hex()}:${hex()}:${hex()}:${hex()}")).hasStatus(HttpStatus.ACCEPTED) }

        assertThat(requestMail("signup", "$network::1")).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(requestMail("signup", "2001:db9:${hex()}:${hex()}::1")).hasStatus(HttpStatus.ACCEPTED)
    }

    private fun hex() = Random.nextInt(1, 0x10000).toString(16)

    private fun requestMail(path: String, forwardedFor: String): MvcTestResult =
        mvc.post().uri("/api/v1/auth/$path/email")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"email":"per-ip-${UUID.randomUUID()}@example.com"}""")
            .cookie(Cookie("XSRF-TOKEN", "token"))
            .header("X-XSRF-TOKEN", "token")
            .header("X-Forwarded-For", forwardedFor)
            .exchange()
}
