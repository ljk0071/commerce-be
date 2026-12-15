package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.security.UserPrincipal
import jakarta.servlet.http.Cookie
import java.time.Instant
import java.util.Base64
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.session.Session
import org.springframework.session.SessionRepository
import org.springframework.test.web.servlet.assertj.MockMvcTester

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class SessionAuthenticationTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val userRepository: UserRepository,
    @Autowired sessionRepository: SessionRepository<*>,
) {

    @Suppress("UNCHECKED_CAST")
    private val sessionRepository = sessionRepository as SessionRepository<Session>

    @Test
    fun `Redis 세션에 저장한 인증은 JSON으로 다시 읽혀 SESSION 쿠키로 인증된다`() {
        val member = saveMember()
        val cookie = sessionCookieFor(principal(member, passwordChangedAt = member.passwordChangedAt))

        val result = mvc.get().uri("/api/v1/me").cookie(cookie).exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(member.id!!.toInt())
        assertThat(result).cookies().doesNotContainCookie("SESSION")
    }

    @Test
    fun `세션의 비밀번호 변경 시각이 DB와 다르면 401이다`() {
        val member = saveMember()
        val cookie = sessionCookieFor(principal(member, passwordChangedAt = Instant.parse("2000-01-01T00:00:00Z")))

        assertThat(mvc.get().uri("/api/v1/me").cookie(cookie).exchange()).hasStatus(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `공개 API 요청은 세션을 만들지 않는다`() {
        val result = mvc.get().uri("/api/v1/categories").exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).cookies().doesNotContainCookie("SESSION")
        assertThat(result.request.getSession(false)).isNull()
    }

    private fun saveMember(): User =
        userRepository.saveAndFlush(
            User(email = "member-${UUID.randomUUID()}@example.com", name = "회원").apply {
                changePassword("\$2a\$10\$abcdefghijklmnopqrstuuMlQGxvZ5XJr2V0xGzXPZbVb9wGnSW1a", Instant.now())
            },
        )

    private fun principal(member: User, passwordChangedAt: Instant?) =
        UserPrincipal(id = member.id!!, email = member.email, passwordChangedAt = passwordChangedAt, passwordHash = null)

    private fun sessionCookieFor(principal: UserPrincipal): Cookie {
        val session = sessionRepository.createSession()
        val authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.authorities)
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, SecurityContextImpl(authentication))
        sessionRepository.save(session)
        // Spring Session은 쿠키 값에 세션 id를 base64로 넣는다.
        return Cookie("SESSION", Base64.getEncoder().encodeToString(session.id.toByteArray()))
    }
}
