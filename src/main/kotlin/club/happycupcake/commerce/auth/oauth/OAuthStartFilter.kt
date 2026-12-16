package club.happycupcake.commerce.auth.oauth

import club.happycupcake.commerce.auth.AuthConstraints
import club.happycupcake.commerce.common.controller.dto.response.FieldError
import club.happycupcake.commerce.common.error.ProblemDetails
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.web.ErrorResponseException
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerExceptionResolver

/**
 * 소셜 로그인 시작(`GET /oauth2/authorization/{provider}`)의 입력을 인가 요청을 만들기 전에 확인한다(BACKEND_GUIDE "코드를 시작한 브라우저에 묶기" 2).
 * - 등록하지 않은 제공자: 404 NOT_FOUND. 기본 필터는 500으로 답한다.
 * - `binding`이 없거나 base64url 43자가 아님: 400 VALIDATION_FAILED.
 * `OAuth2AuthorizationRequestRedirectFilter` 앞에 둔다. 본문은 MVC 예외 처리기가 만든다.
 */
class OAuthStartFilter(
    private val clientRegistrationRepository: ClientRegistrationRepository,
    private val handlerExceptionResolver: HandlerExceptionResolver,
) : OncePerRequestFilter() {

    private val matcher = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "${BindingAuthorizationRequestResolver.AUTHORIZATION_BASE_URI}/{provider}")
    private val bindingPattern = Regex(AuthConstraints.OAuthTokenRequest.BINDING_PATTERN)

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, filterChain: FilterChain) {
        val match = matcher.matcher(request)
        if (!match.isMatch) {
            filterChain.doFilter(request, response)
            return
        }
        val provider = match.variables["provider"].orEmpty()
        val binding = request.getParameter(BindingAuthorizationRequestResolver.BINDING)
        val error =
            when {
                clientRegistrationRepository.findByRegistrationId(provider) == null ->
                    ErrorResponseException(HttpStatus.NOT_FOUND, ProblemDetails.forStatus(HttpStatus.NOT_FOUND), null)
                binding == null || !bindingPattern.matches(binding) ->
                    ErrorResponseException(
                        HttpStatus.BAD_REQUEST,
                        ProblemDetails.validationFailed(listOf(FieldError(BindingAuthorizationRequestResolver.BINDING, BINDING_MESSAGE))),
                        null,
                    )
                else -> null
            }
        if (error == null) {
            filterChain.doFilter(request, response)
        } else {
            handlerExceptionResolver.resolveException(request, response, null, error)
        }
    }

    private companion object {
        const val BINDING_MESSAGE = "binding은 base64url 43자여야 합니다."
    }
}
