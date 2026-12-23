package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.controller.AuthController
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.security.ActiveUserSecurityContextRepository
import club.happycupcake.commerce.auth.security.LoginSession
import club.happycupcake.commerce.auth.security.UserPrincipal
import club.happycupcake.commerce.auth.service.AuthService
import jakarta.servlet.http.Cookie
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.authentication.ott.GenerateOneTimeTokenRequest
import org.springframework.security.authentication.ott.OneTimeTokenService
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.session.Session
import org.springframework.session.SessionRepository
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.web.ErrorResponseException

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class SessionAuthenticationTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val authController: AuthController,
    @Autowired private val authService: AuthService,
    @Autowired private val loginSession: LoginSession,
    @Autowired private val redis: StringRedisTemplate,
    @Autowired private val oneTimeTokens: OneTimeTokenService,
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
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(member.id.toString())
        assertThat(result).cookies().doesNotContainCookie("SESSION")
    }

    @Test
    fun `세션의 비밀번호 변경 시각이 DB와 다르면 401이다`() {
        val member = saveMember()
        val cookie = sessionCookieFor(principal(member, passwordChangedAt = Instant.parse("2000-01-01T00:00:00Z")))

        assertThat(mvc.get().uri("/api/v1/me").cookie(cookie).exchange()).hasStatus(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `세션을 만든 지 12시간이 지나면 계속 쓰던 세션도 401이 되고 Redis에서 지워진다`() {
        val member = saveMember()
        val cookie = sessionCookieFor(principal(member, passwordChangedAt = member.passwordChangedAt))
        val sessionId = String(Base64.getDecoder().decode(cookie.value))

        createdBefore(sessionId, Duration.ofHours(12).minusMinutes(1))
        assertThat(mvc.get().uri("/api/v1/me").cookie(cookie).exchange()).hasStatus(HttpStatus.OK)

        createdBefore(sessionId, Duration.ofHours(12))
        assertThat(mvc.get().uri("/api/v1/me").cookie(cookie).exchange()).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(sessionRepository.findById(sessionId)).isNull()
    }

    /** 세션을 [age] 전에 만든 것으로 바꾼다. 마지막 요청 시각은 그대로라 30분 제한에는 걸리지 않는다. */
    private fun createdBefore(sessionId: String, age: Duration) =
        redis.opsForHash<String, String>()
            .put("commerce:session:sessions:$sessionId", "creationTime", Instant.now().minus(age).toEpochMilli().toString())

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
        UserPrincipal(id = member.id, email = member.email, passwordChangedAt = passwordChangedAt, passwordHash = null)

    private fun sessionCookieFor(principal: UserPrincipal): Cookie {
        val session = sessionRepository.createSession()
        val authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.authorities)
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, SecurityContextImpl(authentication))
        sessionRepository.save(session)
        // Spring Session은 쿠키 값에 세션 id를 base64로 넣는다.
        return Cookie("SESSION", Base64.getEncoder().encodeToString(session.id.toByteArray()))
    }

    @Test
    fun `세션을 확인한 뒤 응답을 만들기 전에 탈퇴했으면 내 정보는 401이다`() {
        val gone = UserPrincipal(id = UUID.randomUUID(), email = "gone@example.com", passwordChangedAt = null, passwordHash = null)

        assertThatThrownBy { authController.me(gone) }
            .isInstanceOfSatisfying(ErrorResponseException::class.java) { assertThat(it.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED) }
    }

    @Test
    fun `세션 없이 실린 탈퇴 회원의 인증은 빈 인증으로 바꾸고 새로 만든 것으로 본다`() {
        val stored = RequestAttributeSecurityContextRepository()
        val repository = ActiveUserSecurityContextRepository(stored, userRepository, Clock.systemUTC())
        val request = MockHttpServletRequest()
        val gone = UserPrincipal(id = UUID.randomUUID(), email = "gone@example.com", passwordChangedAt = null, passwordHash = null)
        stored.saveContext(SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(gone, null, gone.authorities)), request, MockHttpServletResponse())

        val loaded = repository.loadDeferredContext(request)

        assertThat(loaded.get().authentication).isNull()
        assertThat(loaded.isGenerated).isTrue()
        assertThat(request.getSession(false)).isNull()
    }

    @Test
    fun `CSRF 토큰이 없는 요청에서도 로그인 세션을 만든다`() {
        val principal = UserPrincipal(id = UUID.randomUUID(), email = "member@example.com", passwordChangedAt = null, passwordHash = null)
        val request = MockHttpServletRequest()

        try {
            loginSession.start(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.authorities), request, MockHttpServletResponse())
        } finally {
            SecurityContextHolder.clearContext()
        }

        assertThat(request.getSession(false)).isNotNull()
    }

    @Test
    fun `가입할 때 이메일이 아닌 다른 제약을 어기면 EMAIL_TAKEN으로 바꾸지 않고 그대로 던진다`() {
        val token = requireNotNull(oneTimeTokens.generate(GenerateOneTimeTokenRequest("long-name-${UUID.randomUUID()}@example.com")).tokenValue)

        assertThatThrownBy { authService.signup(token, "password-1234", "가".repeat(31)) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
