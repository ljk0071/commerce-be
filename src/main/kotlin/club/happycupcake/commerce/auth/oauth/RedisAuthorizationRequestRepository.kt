package club.happycupcake.commerce.auth.oauth

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.time.Duration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.security.jackson.SecurityJacksonModules
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.web.util.WebUtils
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator

/**
 * 인가 요청(state, nonce, redirect_uri, `binding`)을 로그인 세션 없이 보관한다(BACKEND_GUIDE "Apple은 세 가지를 더 챙긴다"의 SameSite 문제).
 *
 * 기본 저장소는 인가 요청을 HTTP 세션에 두는데, API 세션 쿠키는 `SameSite=Lax`라 Apple의 cross-site form POST에 실리지 않는다.
 * 그래서 인가 요청은 Redis에 state를 키로 두고, 브라우저에는 state만 담은 쿠키([COOKIE])를 준다.
 * 콜백은 쿼리의 state와 쿠키의 state가 같을 때만 인가 요청을 찾는다. 로그인을 시작한 브라우저만 콜백을 마칠 수 있다.
 * 쿠키는 콜백 경로에만 실리고, https에서는 cross-site POST에도 실리게 `SameSite=None; Secure`다.
 * 로컬 http에서는 `Secure` 쿠키를 저장하지 않는 브라우저(Safari)가 있어 `SameSite=Lax`로 둔다. Apple은 https에서만 시험할 수 있다.
 *
 * 꺼낼 때([removeAuthorizationRequest]) 지우면서 요청 속성([ATTRIBUTE])에 남긴다. `OAuth2LoginAuthenticationFilter`가 인증 전에 꺼내 지우므로,
 * 성공 핸들러는 저장소가 아니라 이 속성에서 `binding`을 읽는다.
 */
class RedisAuthorizationRequestRepository(
    private val redis: StringRedisTemplate,
    private val ttl: Duration,
) : AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    /** 세션 직렬화([club.happycupcake.commerce.config.SessionConfig])와 같이 Spring Security의 Jackson 형식을 쓴다. */
    private val jsonMapper =
        JsonMapper.builder()
            .addModules(SecurityJacksonModules.getModules(javaClass.classLoader, BasicPolymorphicTypeValidator.builder()))
            .build()

    override fun loadAuthorizationRequest(request: HttpServletRequest): OAuth2AuthorizationRequest? =
        stateOf(request)?.let { redis.opsForValue().get(key(it)) }?.let(::read)

    override fun saveAuthorizationRequest(
        authorizationRequest: OAuth2AuthorizationRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        val state = requireNotNull(authorizationRequest.state)
        redis.opsForValue().set(key(state), jsonMapper.writeValueAsString(authorizationRequest), ttl)
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(request, state, ttl).toString())
    }

    override fun removeAuthorizationRequest(request: HttpServletRequest, response: HttpServletResponse): OAuth2AuthorizationRequest? {
        val state = stateOf(request) ?: return null
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(request, "", Duration.ZERO).toString())
        val removed = redis.opsForValue().getAndDelete(key(state))?.let(::read) ?: return null
        request.setAttribute(ATTRIBUTE, removed)
        return removed
    }

    /** 쿼리의 state. 이 브라우저의 쿠키와 같을 때만 준다. */
    private fun stateOf(request: HttpServletRequest): String? {
        val state = request.getParameter(OAuth2ParameterNames.STATE) ?: return null
        return state.takeIf { it == WebUtils.getCookie(request, COOKIE)?.value }
    }

    private fun read(json: String): OAuth2AuthorizationRequest = jsonMapper.readValue(json, OAuth2AuthorizationRequest::class.java)

    private fun cookie(request: HttpServletRequest, value: String, maxAge: Duration): ResponseCookie =
        ResponseCookie.from(COOKIE, value)
            .path(CALLBACK_PATH)
            .httpOnly(true)
            .secure(request.isSecure)
            .sameSite(if (request.isSecure) "None" else "Lax")
            .maxAge(maxAge)
            .build()

    private fun key(state: String) = KEY_PREFIX + state

    companion object {
        const val COOKIE = "OAUTH2_STATE"
        const val ATTRIBUTE = "club.happycupcake.commerce.auth.oauth.AUTHORIZATION_REQUEST"
        private const val CALLBACK_PATH = "/login/oauth2/code"
        private const val KEY_PREFIX = "commerce:oauth2:request:"
    }
}
