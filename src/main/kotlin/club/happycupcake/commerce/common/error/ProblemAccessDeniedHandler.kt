package club.happycupcake.commerce.common.error

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerExceptionResolver

/**
 * CSRF 토큰이 없거나 틀린 요청, 권한이 없는 요청을 403 `Problem`으로 응답한다.
 * [ProblemAuthenticationEntryPoint]와 같은 이유로 MVC 예외 처리기에 넘겨 [GlobalExceptionHandler]가 본문을 만들게 한다.
 */
@Component
class ProblemAccessDeniedHandler(
    @param:Qualifier("handlerExceptionResolver") private val handlerExceptionResolver: HandlerExceptionResolver,
) : AccessDeniedHandler {

    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        handlerExceptionResolver.resolveException(request, response, null, accessDeniedException)
    }
}
