package club.happycupcake.commerce.auth

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.support.FakeTurnstile
import club.happycupcake.commerce.support.FakeTurnstileConfiguration
import club.happycupcake.commerce.support.TestUsers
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

/** 로그인 실패의 IP별 제한. 다른 테스트는 모두 한 IP에서 로그인하므로 local 프로필이 늘려 둔 횟수를 여기서만 운영 값으로 되돌린다. */
@SpringBootTest(properties = ["commerce.login.failures-per-ip=20"])
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, FakeTurnstileConfiguration::class, TestUsers::class)
class LoginFailuresPerIpTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val users: TestUsers,
    @Autowired private val turnstile: FakeTurnstile,
) {

    private val ip = "10.${Random.nextInt(256)}.${Random.nextInt(256)}.${Random.nextInt(1, 255)}"

    @Test
    fun `이메일을 바꿔 가며 스무 번 틀린 IP는 비밀번호가 맞아도 사람인지 확인하게 하고, 다른 IP는 로그인된다`() {
        val member = member()
        repeat(20) { assertThat(fail()).hasStatus(HttpStatus.UNAUTHORIZED) }

        val limited = logIn(member)

        assertThat(limited).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(limited).bodyJson().extractingPath("$.code").isEqualTo("HUMAN_CHECK_REQUIRED")
        assertThat(limited).bodyJson().extractingPath("$.humanCheckSiteKey").isEqualTo(FakeTurnstile.SITE_KEY)
        assertThat(limited.response.getHeader("Retry-After")!!.toInt()).isBetween(1, 600)
        assertThat(logIn(member, from = "192.0.2.${Random.nextInt(1, 255)}")).hasStatus(HttpStatus.OK)
    }

    /** 회사에서 여러 명이 한꺼번에 로그인해도 막히지 않아야 한다. */
    @Test
    fun `성공한 로그인은 몇 번이든 세지 않는다`() {
        repeat(19) { fail() }
        repeat(4) {
            val member = member()
            repeat(8) { assertThat(logIn(member)).hasStatus(HttpStatus.OK) }
        }

        assertThat(fail()).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(fail()).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
    }

    @Test
    fun `사람인지 확인하면 로그인되고, 확인 한 번으로는 한 번만 시도한다`() {
        val member = member()
        repeat(20) { fail() }
        val token = turnstile.solve()

        assertThat(logIn(member, token = token)).hasStatus(HttpStatus.OK)
        assertThat(logIn(member, token = token)).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(logIn(member, password = "wrong", token = turnstile.solve())).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(logIn(member, token = "down")).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
    }

    @Test
    fun `사람인지 확인해도 한 이메일로는 열 번까지만 시도한다`() {
        val member = member() // 가입하면서 한 번 로그인했다.
        repeat(9) { assertThat(logIn(member, password = "wrong", token = turnstile.solve())).hasStatus(HttpStatus.UNAUTHORIZED) }

        val limited = logIn(member, token = turnstile.solve())

        assertThat(limited).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
        assertThat(limited).bodyJson().extractingPath("$.code").isEqualTo("TOO_MANY_REQUESTS")
    }

    private fun member() = "member-${UUID.randomUUID()}@example.com".also(users::signUp)

    private fun fail() = logIn("nobody-${UUID.randomUUID()}@example.com")

    private fun logIn(email: String, password: String = "password123", from: String = ip, token: String? = null): MvcTestResult =
        mvc.post().uri("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"email":"$email","password":"$password"${token?.let { ""","humanCheckToken":"$it"""" }.orEmpty()}}""")
            .cookie(Cookie("XSRF-TOKEN", XSRF))
            .header("X-XSRF-TOKEN", XSRF)
            // Cloudflare는 프론트엔드가 넣은 접속자 IP 뒤에 자기 주소를 덧붙인다.
            .header("X-Forwarded-For", "$from, 2a06:98c0:3600::103")
            .exchange()

    private companion object {
        const val XSRF = "00000000-0000-0000-0000-000000000000"
    }
}
