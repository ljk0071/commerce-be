package club.happycupcake.commerce.common.error

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerExceptionResolver

/**
 * 세션 쿠키가 없거나, 없는 세션이거나, 만료된 요청을 401 `Problem`(code UNAUTHORIZED)으로 응답한다.
 * 필터 단계라 `@RestControllerAdvice`가 직접 받지 못하므로, MVC의 예외 처리기에 넘겨 [GlobalExceptionHandler]가 본문을 만들게 한다.
 */
@Component
class ProblemAuthenticationEntryPoint(
    @param:Qualifier("handlerExceptionResolver") private val handlerExceptionResolver: HandlerExceptionResolver,
) : AuthenticationEntryPoint {

    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        handlerExceptionResolver.resolveException(request, response, null, authException)
    }
}
