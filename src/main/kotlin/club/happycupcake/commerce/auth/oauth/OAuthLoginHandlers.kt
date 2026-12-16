package club.happycupcake.commerce.auth.oauth

import club.happycupcake.commerce.auth.controller.dto.response.OAuthErrorCode
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.Authentication
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.web.authentication.AuthenticationFailureHandler
import org.springframework.security.web.authentication.AuthenticationSuccessHandler
import org.springframework.stereotype.Component

/** 콜백이 끝나면 브라우저를 보내는 프론트엔드 경로. 상대 경로이고, `ForwardedHeaderFilter`가 프론트엔드 origin의 절대 URL로 바꾼다. */
private const val FRONTEND_CALLBACK = "/auth/oauth/callback"

private fun HttpServletResponse.toFrontend(query: String) = sendRedirect("$FRONTEND_CALLBACK?$query")

private fun HttpServletResponse.toFrontend(error: OAuthErrorCode) = toFrontend("error=${error.value}")

/**
 * 제공자 로그인이 끝나면 회원을 찾거나 만들고, `binding`에 묶은 1회용 코드를 발급해 프론트엔드로 보낸다(BACKEND_GUIDE "성공과 실패 핸들러").
 * 여기서는 로그인 세션을 만들지 않는다. 세션은 Next.js가 코드를 교환할 때(`POST /api/v1/auth/oauth/token`) 만든다.
 */
@Component
class OAuthLoginSuccessHandler(
    private val profiles: SocialProfiles,
    private val accounts: SocialAccounts,
    private val codes: OAuthLoginCodes,
) : AuthenticationSuccessHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun onAuthenticationSuccess(request: HttpServletRequest, response: HttpServletResponse, authentication: Authentication) {
        val authorizationRequest = request.getAttribute(RedisAuthorizationRequestRepository.ATTRIBUTE) as? OAuth2AuthorizationRequest
        val binding = authorizationRequest?.getAttribute<String>(BindingAuthorizationRequestResolver.BINDING)
        val profile = (authentication as? OAuth2AuthenticationToken)?.let { profiles.from(it, request) }
        if (binding == null || profile == null) {
            response.toFrontend(OAuthErrorCode.OAUTH_FAILED)
            return
        }
        when (val result = accounts.findOrCreate(profile)) {
            SocialAccounts.Result.EmailTaken -> {
                log.info("{} 로그인을 거절한다: 다른 방법으로 가입한 이메일", profile.provider.value)
                response.toFrontend(OAuthErrorCode.EMAIL_TAKEN)
            }
            is SocialAccounts.Result.SignedIn -> response.toFrontend("code=${codes.issue(requireNotNull(result.user.id), binding)}")
        }
    }
}

/**
 * 제공자 로그인이 실패하면 이유를 프론트엔드로 보낸다. 동의 화면에서 취소(`access_denied`)는 OAUTH_CANCELLED,
 * 그 밖(`authorization_request_not_found`, `invalid_state_parameter`, 제공자 오류)은 OAUTH_FAILED다.
 */
@Component
class OAuthLoginFailureHandler : AuthenticationFailureHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun onAuthenticationFailure(request: HttpServletRequest, response: HttpServletResponse, exception: AuthenticationException) {
        val errorCode = (exception as? OAuth2AuthenticationException)?.error?.errorCode
        if (errorCode == OAuth2ErrorCodes.ACCESS_DENIED) {
            response.toFrontend(OAuthErrorCode.OAUTH_CANCELLED)
            return
        }
        log.info("소셜 로그인 실패: {} ({})", errorCode, exception.message)
        response.toFrontend(OAuthErrorCode.OAUTH_FAILED)
    }
}
