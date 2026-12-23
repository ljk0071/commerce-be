package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.reset
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.CannotCreateTransactionException

/**
 * 필터에서 끝나는 응답을 내장 Tomcat으로 확인한다. 필터 밖으로 나간 예외를 Tomcat이 어떻게 답하는지는 MockMvc로 확인되지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, TestUsers::class)
class LoginProtectionTest(
    @Autowired private val users: TestUsers,
    @Autowired private val redis: StringRedisTemplate,
    @Autowired private val redisConnections: LettuceConnectionFactory,
    @LocalServerPort private val port: Int,
) {

    @MockitoSpyBean
    private lateinit var userRepository: UserRepository

    private val http = HttpClient.newHttpClient()

    @Test
    fun `세션의 회원을 확인하다가 DB가 실패하면 500 Problem이고, 세션은 남아 DB가 돌아오면 이어 쓴다`() {
        val user = users.signUp()
        doThrow(CannotCreateTransactionException("DB down")).`when`(userRepository).findById(user.userId)

        assertInternalError(send(request("/api/v1/me", user)))

        reset(userRepository)
        assertThat(send(request("/api/v1/me", user)).statusCode()).isEqualTo(200)
    }

    @Test
    fun `로그아웃하다가 DB가 실패해도 500 Problem이다`() {
        val user = users.signUp()
        doThrow(CannotCreateTransactionException("DB down")).`when`(userRepository).findById(user.userId)
        val logout = { send(request("/api/v1/auth/logout", user).POST(HttpRequest.BodyPublishers.noBody())) }

        assertInternalError(logout())

        reset(userRepository)
        assertThat(logout().statusCode()).isEqualTo(204)
    }

    @Test
    fun `같은 이메일로 10번 시도하면 비밀번호가 맞아도 429이고, 다른 이메일은 로그인된다`() {
        val email = "limited-${UUID.randomUUID()}@example.com"
        users.signUp(email) // 성공한 로그인도 한 번으로 센다.
        repeat(9) { assertThat(send(login(email, "wrong-password")).statusCode()).isEqualTo(401) }

        val limited = send(login(email, "password123"))

        assertThat(limited.statusCode()).isEqualTo(429)
        assertThat(limited.headers().firstValue("Content-Type")).hasValueSatisfying { assertThat(it).startsWith("application/problem+json") }
        assertThat(limited.headers().firstValueAsLong("Retry-After").orElse(0)).isBetween(1, 60)
        assertThat(limited.body()).contains(""""code":"TOO_MANY_REQUESTS"""")

        val other = "other-${UUID.randomUUID()}@example.com"
        users.signUp(other)
        assertThat(send(login(other, "password123")).statusCode()).isEqualTo(200)
    }

    @Test
    fun `이메일의 대소문자나 경로의 인코딩을 바꿔도 같은 횟수로 센다`() {
        val email = "variant-${UUID.randomUUID()}@example.com"
        val variants =
            listOf(
                login(email, "wrong"),
                login(email.uppercase(), "wrong"),
                login(email, "wrong", path = "/api/v1/auth/%6cogin"),
                login(email.replaceFirstChar { it.uppercase() }, "wrong"),
                login(email, "wrong"),
            )
        repeat(2) { variants.forEach { assertThat(send(it).statusCode()).isEqualTo(401) } }

        variants.forEach { assertThat(send(it).statusCode()).isEqualTo(429) }
    }

    @Test
    fun `한꺼번에 보내도 10번만 비밀번호를 확인한다`() {
        val email = "burst-${UUID.randomUUID()}@example.com"

        val statuses =
            (1..30).map { http.sendAsync(login(email, "wrong").build(), HttpResponse.BodyHandlers.ofString()) }
                .map { it.join().statusCode() }

        assertThat(statuses.groupingBy { it }.eachCount()).isEqualTo(mapOf(401 to 10, 429 to 20))
    }

    @Test
    fun `Redis 클라이언트가 다시 시작해도 이어서 센다`() {
        val email = "restarted-${UUID.randomUUID()}@example.com"
        repeat(5) { assertThat(send(login(email, "wrong")).statusCode()).isEqualTo(401) }

        redisConnections.stop()
        redisConnections.start()

        repeat(5) { assertThat(send(login(email, "wrong")).statusCode()).isEqualTo(401) }
        assertThat(send(login(email, "wrong")).statusCode()).isEqualTo(429)
    }

    @Test
    fun `남은 횟수는 이메일 없이 Redis에 두고 10분쯤 뒤 지워진다`() {
        val email = "stored-${UUID.randomUUID()}@example.com"
        val before = redis.keys("commerce:rate-limit:*")

        send(login(email, "wrong"))

        // 이메일별 횟수와, 이 테스트의 IP로 처음 실패했다면 IP별 실패 횟수
        val keys = redis.keys("commerce:rate-limit:*") - before
        assertThat(keys).hasSizeBetween(1, 2).allSatisfy {
            assertThat(it).doesNotContain(email)
            assertThat(redis.getExpire(it)).isBetween(1, 610)
        }
    }

    private fun login(email: String, password: String, path: String = "/api/v1/auth/login"): HttpRequest.Builder =
        HttpRequest.newBuilder(URI("http://localhost:$port$path"))
            .header("Cookie", "XSRF-TOKEN=$XSRF")
            .header("X-XSRF-TOKEN", XSRF)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"email":"$email","password":"$password"}"""))

    private fun assertInternalError(response: HttpResponse<String>) {
        assertThat(response.statusCode()).isEqualTo(500)
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying { assertThat(it).startsWith("application/problem+json") }
        assertThat(response.body()).contains(""""code":"INTERNAL_ERROR"""").doesNotContain("DB down")
    }

    private fun request(path: String, user: SignedIn): HttpRequest.Builder =
        HttpRequest.newBuilder(URI("http://localhost:$port$path"))
            .header("Cookie", "SESSION=${user.session.value}; XSRF-TOKEN=${user.xsrf.value}")
            .header("X-XSRF-TOKEN", user.xsrf.value)

    private fun send(request: HttpRequest.Builder): HttpResponse<String> = http.send(request.build(), HttpResponse.BodyHandlers.ofString())

    private companion object {
        /** 쿠키와 헤더가 같으면 되는 값이라 서버가 준 것이 아니어도 된다. */
        const val XSRF = "00000000-0000-0000-0000-000000000000"
    }
}
