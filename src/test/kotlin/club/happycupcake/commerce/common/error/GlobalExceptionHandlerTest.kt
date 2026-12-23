package club.happycupcake.commerce.common.error

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.controller.dto.response.FieldError
import club.happycupcake.commerce.common.turnstile.HumanCheck
import club.happycupcake.commerce.common.turnstile.TurnstileApi
import club.happycupcake.commerce.common.turnstile.TurnstileProperties
import com.giffing.bucket4j.spring.boot.starter.context.RateLimitException
import java.beans.PropertyChangeEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.TypeMismatchException
import org.springframework.context.support.DefaultMessageSourceResolvable
import org.springframework.core.DefaultParameterNameDiscoverer
import org.springframework.core.MethodParameter
import org.springframework.core.annotation.SynthesizingMethodParameter
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.AuthenticationServiceException
import org.springframework.security.web.csrf.MissingCsrfTokenException
import org.springframework.validation.BeanPropertyBindingResult
import org.springframework.validation.FieldError as BindingFieldError
import org.springframework.validation.method.MethodValidationResult
import org.springframework.validation.method.ParameterErrors
import org.springframework.validation.method.ParameterValidationResult
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.ServletRequestBindingException
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.context.request.ServletWebRequest
import org.springframework.web.method.annotation.HandlerMethodValidationException

/**
 * API 요청으로는 만들기 어려운 예외(기본 메시지가 없는 검증 오류, 이름 없는 파라미터, code 없는 본문)를 직접 넘겨 응답 본문을 확인한다.
 * 요청으로 확인하는 경우는 [ApiErrorResponseTest]에 있다.
 */
class GlobalExceptionHandlerTest {

    /** [handleExceptionInternal]은 protected라 열어서 부른다. */
    private class Handler : GlobalExceptionHandler(HumanCheck(Mockito.mock(TurnstileApi::class.java), TurnstileProperties())) {
        fun internal(ex: Exception, body: Any?, status: HttpStatusCode): ResponseEntity<Any>? = handleExceptionInternal(ex, body, HttpHeaders(), status, request())
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class Endpoint {
        fun handle(
            @RequestParam("productId") productIds: String,
            @RequestParam page: Int,
            @PathVariable("orderId") orderId: String,
            @RequestHeader("Idempotency-Key") key: String,
            plain: String,
        ) = Unit
    }

    private val handler = Handler()
    private val method = Endpoint::class.java.declaredMethods.single { it.name == "handle" }

    @Test
    fun `Turnstile 키가 없으면 IP별 제한도 기다리게 한다`() {
        for (limit in listOf("mail-per-ip", "login-failures-per-ip")) {
            val response = handler.handleRateLimit(RateLimitException(1, 0, limit, ""))

            assertThat(response.body!!.properties).isEqualTo(mapOf("code" to ErrorCode.TOO_MANY_REQUESTS))
        }
    }

    @Test
    fun `본문 검증 오류에 기본 메시지가 없으면 공통 문구를 쓴다`() {
        val errors = BeanPropertyBindingResult(Any(), "request").apply { addError(BindingFieldError("request", "name", null, false, null, null, null)) }

        val problem = problemOf(handler.handleException(MethodArgumentNotValidException(parameter(0), errors), request()))

        assertThat(problem.properties).containsEntry("code", ErrorCode.VALIDATION_FAILED)
        assertThat(problem.properties!!["errors"]).isEqualTo(listOf(FieldError("name", "올바른 값이 아닙니다.")))
    }

    @Test
    fun `파라미터 검증 오류의 field는 요청의 이름이고, 이름을 모르면 unknown이다`() {
        val page = parameter(1).apply { initParameterNameDiscovery(DefaultParameterNameDiscoverer()) }
        val form =
            BeanPropertyBindingResult(Any(), "form").apply {
                addError(BindingFieldError("form", "name", null, false, null, null, null))
                addError(BindingFieldError("form", "memo", "100자까지입니다."))
            }
        val results =
            listOf(
                violation(parameter(0), "1개에서 100개까지입니다."),
                violation(page, null),
                violation(parameter(2), "형식이 다릅니다."),
                violation(parameter(3), "형식이 다릅니다."),
                // JDK 클래스는 -parameters 없이 컴파일되어 이름을 알 수 없다.
                violation(SynthesizingMethodParameter(String::class.java.getMethod("repeat", Int::class.java), 0), "형식이 다릅니다."),
                ParameterErrors(parameter(4), null, form, null, null, null),
            )
        val ex = HandlerMethodValidationException(MethodValidationResult.create(Endpoint(), method, results))

        val problem = problemOf(handler.handleException(ex, request()))

        assertThat(problem.properties!!["errors"])
            .isEqualTo(
                listOf(
                    FieldError("productId", "1개에서 100개까지입니다."),
                    FieldError("page", "올바른 값이 아닙니다."),
                    FieldError("orderId", "형식이 다릅니다."),
                    FieldError("Idempotency-Key", "형식이 다릅니다."),
                    FieldError("unknown", "형식이 다릅니다."),
                    FieldError("name", "올바른 값이 아닙니다."),
                    FieldError("memo", "100자까지입니다."),
                ),
            )
    }

    @Test
    fun `타입을 바꿀 수 없는 값은 속성 이름으로, 이름을 모르면 unknown으로 알린다`() {
        val named = TypeMismatchException(PropertyChangeEvent(Any(), "page", null, "abc"), Int::class.java)
        val unnamed = TypeMismatchException("abc", Int::class.java)

        assertThat(problemOf(handler.handleException(named, request())).properties!!["errors"]).isEqualTo(listOf(FieldError("page", "올바른 값이 아닙니다.")))
        assertThat(problemOf(handler.handleException(unnamed, request())).properties!!["errors"]).isEqualTo(listOf(FieldError("unknown", "올바른 값이 아닙니다.")))
    }

    @Test
    fun `필수 헤더가 아닌 바인딩 오류는 400 기본 본문이다`() {
        val problem = problemOf(handler.handleException(ServletRequestBindingException("세션 속성이 없다"), request()))

        assertThat(problem.status).isEqualTo(400)
        assertThat(problem.properties).containsEntry("code", ErrorCode.VALIDATION_FAILED)
    }

    @Test
    fun `code가 있는 본문은 그대로 두고, 없으면 상태별 기본 본문으로 바꾼다`() {
        val withCode = ProblemDetails.conflict()
        val withoutProperties = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST)
        val withoutCode = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST).apply { setProperty("reason", "x") }

        assertThat(handler.internal(RuntimeException(), withCode, HttpStatus.CONFLICT)!!.body).isSameAs(withCode)
        for (body in listOf(withoutProperties, withoutCode, "본문", null)) {
            assertThat(problemOf(handler.internal(RuntimeException(), body, HttpStatus.BAD_REQUEST)).properties)
                .containsEntry("code", ErrorCode.VALIDATION_FAILED)
        }
        assertThat(problemOf(handler.internal(RuntimeException(), null, HttpStatusCode.valueOf(599))).properties)
            .containsEntry("code", ErrorCode.INTERNAL_ERROR)
    }

    @Test
    fun `인증 처리 중 오류와 처리하지 못한 예외는 500, 권한 부족은 403이다`() {
        val internalError = handler.handleAuthenticationService(AuthenticationServiceException("회원 조회 실패"))
        val unexpected = handler.handleUnexpected(IllegalStateException("버그"))
        val forbidden = handler.handleAccessDenied(AccessDeniedException("관리자만"))
        val csrf = handler.handleAccessDenied(MissingCsrfTokenException(null))

        assertThat(internalError.statusCode).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(internalError.body!!.properties).containsEntry("code", ErrorCode.INTERNAL_ERROR)
        assertThat(unexpected.statusCode).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(unexpected.body!!.properties).containsEntry("code", ErrorCode.INTERNAL_ERROR)
        assertThat(forbidden.body!!.properties).containsEntry("code", ErrorCode.FORBIDDEN)
        assertThat(csrf.body!!.properties).isEqualTo(ProblemDetails.csrfRejected().properties)
    }

    private fun parameter(index: Int): MethodParameter = SynthesizingMethodParameter(method, index)

    private fun violation(parameter: MethodParameter, message: String?) =
        ParameterValidationResult(parameter, null, listOf(DefaultMessageSourceResolvable(arrayOf("Size"), null, message)), null, null, null) { _, _ -> error("쓰지 않는다") }

    private fun problemOf(response: ResponseEntity<*>?): ProblemDetail = response!!.body as ProblemDetail

    private companion object {
        fun request() = ServletWebRequest(MockHttpServletRequest(), MockHttpServletResponse())
    }
}
