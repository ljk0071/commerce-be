package club.happycupcake.commerce.support

import jakarta.servlet.http.Cookie
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.springframework.boot.test.context.TestComponent
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult
import org.springframework.web.util.UriComponentsBuilder

/**
 * 소셜 로그인을 브라우저와 Next.js 프록시처럼 진행한다. 요청에는 프록시가 보내는 `X-Forwarded-Host`(프론트엔드 origin)를 붙인다.
 * 제공자 동의 화면 대신 [FakeOAuthProvider.grant]로 인가 코드를 정해 두고 콜백을 부른다.
 */
@TestComponent
class OAuthFlow(private val mvc: MockMvcTester, private val provider: FakeOAuthProvider) {

    /** 시작 요청의 결과. [query]는 제공자 인가 URL의 쿼리다. */
    data class Started(val providerId: String, val binding: String, val result: MvcTestResult, val query: Map<String, String>, val stateCookie: Cookie?) {
        val state: String get() = query.getValue("state")
        val nonce: String? get() = query["nonce"]
    }

    fun newBinding(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

    fun start(providerId: String, binding: String = newBinding(), https: Boolean = false): Started {
        val request = mvc.get().uri("/oauth2/authorization/{provider}?binding={binding}", providerId, binding).header("X-Forwarded-Host", FRONTEND_HOST)
        if (https) request.header("X-Forwarded-Proto", "https")
        val result = request.exchange()
        assertThat(result).hasStatus(HttpStatus.FOUND)
        val query =
            UriComponentsBuilder.fromUriString(requireNotNull(result.response.getHeader("Location"))).build().queryParams
                .mapValues { (_, values) -> java.net.URLDecoder.decode(values.first(), Charsets.UTF_8) }
        return Started(providerId, binding, result, query, result.response.getCookie(STATE_COOKIE))
    }

    /** 제공자가 [code]를 발급하고 브라우저를 돌려보낸 콜백. Apple은 form POST로, 나머지는 GET으로 온다. */
    fun callback(started: Started, code: String, cookie: Cookie? = started.stateCookie, extra: Map<String, String> = emptyMap()): MvcTestResult {
        val params = mapOf("code" to code, "state" to started.state) + extra
        return callback(started.providerId, params, cookie)
    }

    fun callback(providerId: String, params: Map<String, String>, cookie: Cookie?): MvcTestResult {
        val request =
            if (providerId == "apple") {
                mvc.post().uri("/login/oauth2/code/{provider}", providerId).contentType(MediaType.APPLICATION_FORM_URLENCODED)
            } else {
                mvc.get().uri("/login/oauth2/code/{provider}", providerId)
            }
        params.forEach { (name, value) -> request.param(name, value) }
        if (cookie != null) request.cookie(cookie)
        return request.header("X-Forwarded-Host", FRONTEND_HOST).exchange()
    }

    /** 동의까지 마치고 프론트엔드 콜백 URL의 1회용 코드를 준다. */
    fun loginCode(providerId: String, profile: FakeOAuthProvider.Profile, binding: String = newBinding(), extra: Map<String, String> = emptyMap()): String {
        val started = start(providerId, binding)
        val code = "code-${UUID.randomUUID()}"
        provider.grant(providerId, code, profile, started.nonce)
        val callback = callback(started, code, extra = extra)
        assertThat(callback).hasStatus(HttpStatus.FOUND)
        val location = requireNotNull(callback.response.getHeader("Location"))
        assertThat(location).startsWith("http://$FRONTEND_HOST/auth/oauth/callback?code=")
        return location.substringAfter("code=")
    }

    /** Next.js 서버처럼 `XSRF-TOKEN`을 받아 1회용 코드를 교환한다. */
    fun exchange(code: String, binding: String): MvcTestResult {
        val xsrf = requireNotNull(mvc.get().uri("/api/v1/categories").exchange().response.getCookie("XSRF-TOKEN"))
        return mvc.post().uri("/api/v1/auth/oauth/token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"code":"$code","binding":"$binding"}""")
            .cookie(xsrf)
            .header("X-XSRF-TOKEN", xsrf.value)
            .exchange()
    }

    companion object {
        const val FRONTEND_HOST = "localhost:3000"
        const val STATE_COOKIE = "OAUTH2_STATE"
    }
}
