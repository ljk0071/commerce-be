package club.happycupcake.commerce.support

import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import jakarta.servlet.http.Cookie
import java.time.Instant
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.springframework.boot.test.context.TestComponent
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder

/** 로그인한 사용자. 요청에 [signedIn]으로 세션 쿠키와 CSRF 토큰을 붙인다. */
data class SignedIn(val userId: Long, val session: Cookie, val xsrf: Cookie)

/** [SignedIn]의 세션 쿠키, `XSRF-TOKEN` 쿠키, `X-XSRF-TOKEN` 헤더를 붙인다. */
fun <B : AbstractMockHttpServletRequestBuilder<B>> B.signedIn(user: SignedIn): B =
    cookie(user.session, user.xsrf).header("X-XSRF-TOKEN", user.xsrf.value)

/** 테스트용 회원을 만들고 실제 로그인 API로 로그인한다. */
@TestComponent
class TestUsers(
    private val mvc: MockMvcTester,
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
) {

    fun signUp(email: String = "member-${UUID.randomUUID()}@example.com"): SignedIn {
        val user =
            userRepository.saveAndFlush(
                User(email = email, name = "회원").apply { changePassword(requireNotNull(passwordEncoder.encode(PASSWORD)), Instant.now()) },
            )
        val xsrf = requireNotNull(mvc.get().uri("/api/v1/categories").exchange().response.getCookie("XSRF-TOKEN"))
        val login =
            mvc.post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"$email","password":"$PASSWORD"}""")
                .cookie(xsrf)
                .header("X-XSRF-TOKEN", xsrf.value)
                .exchange()
        assertThat(login).hasStatus(HttpStatus.OK)
        val cookies = login.response.cookies
        return SignedIn(
            userId = requireNotNull(user.id),
            session = cookies.last { it.name == "SESSION" },
            xsrf = cookies.last { it.name == "XSRF-TOKEN" },
        )
    }

    private companion object {
        const val PASSWORD = "password123"
    }
}
