package club.happycupcake.commerce.config

import club.happycupcake.commerce.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.session.web.http.CookieSerializer
import org.springframework.test.context.ActiveProfiles

/**
 * local 프로필 없이(운영과 같은 설정으로) 세션 쿠키 속성을 확인한다.
 * 내장 서버를 띄워야 Boot가 `server.servlet.session.cookie.*`로 쿠키를 설정한다. MOCK 환경은 WAR 배포로 취급되어 이 설정을 읽지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class SessionCookieTest(@Autowired private val cookieSerializer: CookieSerializer) {

    @Test
    fun `세션 쿠키는 HttpOnly, Secure, SameSite=Lax다`() {
        val response = MockHttpServletResponse()
        cookieSerializer.writeCookieValue(CookieSerializer.CookieValue(MockHttpServletRequest(), response, "session-id"))

        val setCookie = response.getHeader(HttpHeaders.SET_COOKIE)
        assertThat(setCookie).startsWith("SESSION=")
        assertThat(setCookie).contains("Path=/", "HttpOnly", "Secure", "SameSite=Lax")
    }
}
