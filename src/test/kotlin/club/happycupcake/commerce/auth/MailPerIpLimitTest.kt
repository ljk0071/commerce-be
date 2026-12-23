package club.happycupcake.commerce.auth

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.support.FakeTurnstile
import club.happycupcake.commerce.support.FakeTurnstileConfiguration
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
@SpringBootTest(properties = ["commerce.account-mail.hourly-limit-per-ip=20"])
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, FakeTurnstileConfiguration::class)
class MailPerIpLimitTest(@Autowired private val mvc: MockMvcTester, @Autowired private val turnstile: FakeTurnstile) {

    @Test
    fun `이메일을 바꿔 가며 요청해도 같은 IP면 스물한 번째에 사람인지 확인하게 하고, 다른 IP는 보낼 수 있다`() {
        for (path in listOf("signup", "password-reset")) {
            val ip = newIp()
            repeat(20) { assertThat(requestMail(path, ip)).hasStatus(HttpStatus.ACCEPTED) }

            // Cloudflare는 프론트엔드가 넣은 접속자 IP 뒤에 자기 주소를 덧붙인다.
            val limited = requestMail(path, "$ip, 2a06:98c0:3600::103")

            assertThat(limited).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
            assertThat(limited).bodyJson().extractingPath("$.code").isEqualTo("HUMAN_CHECK_REQUIRED")
            assertThat(limited).bodyJson().extractingPath("$.humanCheckSiteKey").isEqualTo(FakeTurnstile.SITE_KEY)
            assertThat(limited.response.getHeader("Retry-After")!!.toInt()).isBetween(1, 180)
            assertThat(requestMail(path, "192.0.2.${Random.nextInt(1, 255)}")).hasStatus(HttpStatus.ACCEPTED)
        }
    }

    @Test
    fun `IPv6는 앞 64비트가 같으면 같은 IP로 센다`() {
        val network = "2001:db8:${hex()}:${hex()}"
        repeat(20) { assertThat(requestMail("signup", "$network:${hex()}:${hex()}:${hex()}:${hex()}")).hasStatus(HttpStatus.ACCEPTED) }

        assertThat(requestMail("signup", "$network::1")).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(requestMail("signup", "2001:db9:${hex()}:${hex()}::1")).hasStatus(HttpStatus.ACCEPTED)
    }

    /** 통신사망이나 회사처럼 IP를 같이 쓰는 사람은 남이 횟수를 다 썼어도 보낼 수 있어야 한다. */
    @Test
    fun `횟수를 다 쓴 IP에서도 사람인지 확인하면 보내고, 확인 한 번으로는 한 번만 보낸다`() {
        for (path in listOf("signup", "password-reset")) {
            val ip = newIp()
            repeat(20) { requestMail(path, ip) }
            val token = turnstile.solve()

            assertThat(requestMail(path, ip, token)).hasStatus(HttpStatus.ACCEPTED)
            assertThat(requestMail(path, ip, token)).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
            assertThat(requestMail(path, ip, turnstile.solve())).hasStatus(HttpStatus.ACCEPTED)
        }
    }

    @Test
    fun `틀린 토큰이나 답하지 않는 Turnstile로는 제한을 넘지 못하고, 횟수가 남았으면 그래도 보낸다`() {
        val ip = newIp()
        assertThat(requestMail("signup", ip, "forged")).hasStatus(HttpStatus.ACCEPTED)
        repeat(19) { requestMail("signup", ip) }

        for (token in listOf("forged", "down")) {
            val refused = requestMail("signup", ip, token)
            assertThat(refused).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
            assertThat(refused).bodyJson().extractingPath("$.code").isEqualTo("HUMAN_CHECK_REQUIRED")
        }
    }

    @Test
    fun `사람인지 확인해도 한 이메일로는 세 번까지만 보낸다`() {
        val email = newEmail()
        repeat(3) { assertThat(requestMail("signup", newIp(), turnstile.solve(), email)).hasStatus(HttpStatus.ACCEPTED) }

        val limited = requestMail("signup", newIp(), turnstile.solve(), email)

        assertThat(limited).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(limited).bodyJson().extractingPath("$.code").isEqualTo("TOO_MANY_REQUESTS")
        assertThat(limited).bodyJson().doesNotHavePath("$.humanCheckSiteKey")
    }

    private fun newIp() = "10.${Random.nextInt(256)}.${Random.nextInt(256)}.${Random.nextInt(1, 255)}"

    private fun newEmail() = "per-ip-${UUID.randomUUID()}@example.com"

    private fun hex() = Random.nextInt(1, 0x10000).toString(16)

    private fun requestMail(path: String, forwardedFor: String, humanCheckToken: String? = null, email: String = newEmail()): MvcTestResult =
        mvc.post().uri("/api/v1/auth/$path/email")
            .contentType(MediaType.APPLICATION_JSON)
            .content(if (humanCheckToken == null) """{"email":"$email"}""" else """{"email":"$email","humanCheckToken":"$humanCheckToken"}""")
            .cookie(Cookie("XSRF-TOKEN", "token"))
            .header("X-XSRF-TOKEN", "token")
            .header("X-Forwarded-For", forwardedFor)
            .exchange()
}
