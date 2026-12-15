package club.happycupcake.commerce.auth.security

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Component

/**
 * 인증을 마친 사용자를 세션에 로그인시킨다. 직접 만든 로그인 API(회원가입, 로그인, 소셜 로그인 코드 교환)가 함께 쓴다.
 *
 * Spring Security 6부터 [SessionAuthenticationStrategy]는 formLogin 같은 인증 필터만 부른다. 직접 만든 API는 아래 순서를 스스로 지켜야 한다.
 * 1~3의 순서는 `AbstractAuthenticationProcessingFilter`와 같다.
 * 1. [sessionAuthenticationStrategy]: 세션 id를 바꾸고(세션 고정 공격 방지) CSRF 토큰을 새로 만든다.
 * 2. SecurityContext를 만들어 현재 요청에 둔다.
 * 3. [securityContextRepository]로 세션에 저장한다. 세션이 없으면 이때 만든다.
 * 4. 새 CSRF 토큰을 읽어 이 응답에 `XSRF-TOKEN` 쿠키로 싣는다. `CsrfAuthenticationStrategy`는 새 토큰을 처음 읽힐 때 만들기 때문에,
 *    읽지 않으면 이 응답에는 옛 쿠키를 지우는 `Set-Cookie`만 나가고 로그인 직후의 POST가 403이 된다.
 *    Spring Security SPA 문서의 `CsrfCookieFilter`와 같은 방법이다.
 */
@Component
class LoginSession(
    private val sessionAuthenticationStrategy: SessionAuthenticationStrategy,
    private val securityContextRepository: SecurityContextRepository,
) {

    private val securityContextHolderStrategy = SecurityContextHolder.getContextHolderStrategy()

    fun start(authentication: Authentication, request: HttpServletRequest, response: HttpServletResponse) {
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response)
        val context = securityContextHolderStrategy.createEmptyContext()
        context.authentication = authentication
        securityContextHolderStrategy.context = context
        securityContextRepository.saveContext(context, request, response)
        (request.getAttribute(CsrfToken::class.java.name) as? CsrfToken)?.token
    }
}
