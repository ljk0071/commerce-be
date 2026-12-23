package club.happycupcake.commerce.common.error

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.controller.dto.response.FieldError
import club.happycupcake.commerce.common.turnstile.HumanCheck
import com.giffing.bucket4j.spring.boot.starter.context.RateLimitException
import java.time.Duration
import org.slf4j.LoggerFactory
import org.springframework.beans.TypeMismatchException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.context.i18n.LocaleContextHolder
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.AuthenticationServiceException
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.csrf.CsrfException
import org.springframework.validation.method.ParameterErrors
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingRequestHeaderException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.ServletRequestBindingException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler

/**
 * 모든 예외를 계약의 `Problem` 응답으로 바꾼다. 본문은 [ProblemDetails]로만 만든다.
 * Spring MVC가 아는 예외(형식이 틀린 JSON, 빠진 헤더, 숫자가 아닌 쿼리 값, 404, 405 등)는 [ResponseEntityExceptionHandler]가 받고,
 * [handleExceptionInternal]에서 상태별 기본 code를 붙인다.
 * 업무 오류는 본문(code 포함)을 가진 [org.springframework.web.ErrorResponseException]으로 던진다. [ResponseEntityExceptionHandler]가 그 본문을 그대로 쓴다.
 */
@RestControllerAdvice
class GlobalExceptionHandler(private val humanCheck: HumanCheck) : ResponseEntityExceptionHandler() {

    private val log = LoggerFactory.getLogger(javaClass)

    /** `@Valid @RequestBody` 검증 실패 */
    override fun handleMethodArgumentNotValid(
        ex: MethodArgumentNotValidException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val errors = ex.bindingResult.fieldErrors.map { FieldError(it.field, it.defaultMessage ?: INVALID_VALUE) }
        return handleExceptionInternal(ex, ProblemDetails.validationFailed(errors), headers, status, request)
    }

    /** `@RequestParam`, `@PathVariable`, `@RequestHeader`의 `@Min`, `@Size` 등 메서드 파라미터 검증 실패 */
    override fun handleHandlerMethodValidationException(
        ex: HandlerMethodValidationException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val errors =
            ex.parameterValidationResults.flatMap { result ->
                if (result is ParameterErrors) {
                    result.fieldErrors.map { FieldError(it.field, it.defaultMessage ?: INVALID_VALUE) }
                } else {
                    val parameter = result.methodParameter
                    val name =
                        listOfNotNull(
                            parameter.getParameterAnnotation(RequestParam::class.java)?.name,
                            parameter.getParameterAnnotation(PathVariable::class.java)?.name,
                            parameter.getParameterAnnotation(RequestHeader::class.java)?.name,
                            parameter.parameterName,
                        ).firstOrNull { it.isNotEmpty() } ?: "unknown"
                    result.resolvableErrors.map { FieldError(name, it.defaultMessage ?: INVALID_VALUE) }
                }
            }
        return handleExceptionInternal(ex, ProblemDetails.validationFailed(errors), headers, status, request)
    }

    /** `?sort=BAD`, `/products/abc`처럼 파라미터를 그 타입으로 바꿀 수 없다. */
    override fun handleTypeMismatch(
        ex: TypeMismatchException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val name = if (ex is MethodArgumentTypeMismatchException) ex.name else ex.propertyName ?: "unknown"
        val problem = ProblemDetails.validationFailed(listOf(FieldError(name, INVALID_VALUE)))
        return handleExceptionInternal(ex, problem, headers, status, request)
    }

    /** `?productId=`처럼 필수 쿼리 파라미터가 없다. */
    override fun handleMissingServletRequestParameter(
        ex: MissingServletRequestParameterException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val problem = ProblemDetails.validationFailed(listOf(FieldError(ex.parameterName, REQUIRED_VALUE)))
        return handleExceptionInternal(ex, problem, headers, status, request)
    }

    /** `Idempotency-Key`처럼 필수 헤더가 없다. 그 밖의 바인딩 오류는 상태별 기본 본문이다. */
    override fun handleServletRequestBindingException(
        ex: ServletRequestBindingException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val problem = (ex as? MissingRequestHeaderException)?.let { ProblemDetails.validationFailed(listOf(FieldError(it.headerName, REQUIRED_VALUE))) }
        return handleExceptionInternal(ex, problem, headers, status, request)
    }

    /**
     * code가 없는 본문(Spring이 만든 ProblemDetail 포함)을 상태별 기본 `Problem`으로 바꾼다.
     * [ErrorResponse] 예외는 [body]가 null로 오고 본문은 예외가 가진다. 상위 구현과 같은 방법으로 꺼낸다.
     */
    override fun handleExceptionInternal(
        ex: Exception,
        body: Any?,
        headers: HttpHeaders,
        statusCode: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val candidate = body ?: (ex as? ErrorResponse)?.updateAndGetBody(messageSource, LocaleContextHolder.getLocale())
        val problem =
            (candidate as? ProblemDetail)?.takeIf { it.properties?.containsKey("code") == true }
                ?: ProblemDetails.forStatus(HttpStatus.resolve(statusCode.value()) ?: HttpStatus.INTERNAL_SERVER_ERROR)
        return super.handleExceptionInternal(ex, problem, headers, statusCode, request)
    }

    /** 로그인할 때 이메일이 없거나 비밀번호가 틀렸다. `DaoAuthenticationProvider`는 없는 이메일도 이 예외로 바꿔 둘을 구분하지 않는다. */
    @ExceptionHandler(BadCredentialsException::class)
    fun handleBadCredentials(ex: BadCredentialsException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ProblemDetails.invalidCredentials())

    /** 인증하다가 회원 조회 같은 내부 처리가 실패했다. 사용자 잘못이 아니므로 500이다. */
    @ExceptionHandler(AuthenticationServiceException::class)
    fun handleAuthenticationService(ex: AuthenticationServiceException): ResponseEntity<ProblemDetail> {
        log.error("인증 처리 중 오류", ex)
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(ProblemDetails.forStatus(HttpStatus.INTERNAL_SERVER_ERROR))
    }

    /** [ProblemAuthenticationEntryPoint]가 넘긴 인증 실패(세션 없음, 만료, 강제 종료) */
    @ExceptionHandler(AuthenticationException::class)
    fun handleAuthentication(ex: AuthenticationException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ProblemDetails.unauthorized())

    /** [ProblemAccessDeniedHandler]가 넘긴 CSRF 실패와 권한 부족 */
    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDenied(ex: AccessDeniedException): ResponseEntity<ProblemDetail> {
        val problem = if (ex is CsrfException) ProblemDetails.csrfRejected() else ProblemDetails.forStatus(HttpStatus.FORBIDDEN)
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem)
    }

    /** 낙관적 잠금 실패. 동시 요청 중 늦은 쪽이라 서버 오류가 아니므로 ERROR 로그를 남기지 않는다. */
    @ExceptionHandler(OptimisticLockingFailureException::class)
    fun handleOptimisticLocking(ex: OptimisticLockingFailureException): ResponseEntity<ProblemDetail> {
        log.info("낙관적 잠금 실패: {}", ex.message)
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ProblemDetails.conflict())
    }

    /** `@RateLimiting`을 붙인 메서드를 너무 많이 불렀다. IP별 제한은 사람인지 확인하면 넘을 수 있어 위젯의 키를 함께 준다. */
    @ExceptionHandler(RateLimitException::class)
    fun handleRateLimit(ex: RateLimitException): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .header(HttpHeaders.RETRY_AFTER, (Duration.ofNanos(ex.retryAfterNanoSeconds).toSeconds() + 1).toString())
            .body(humanCheckRequired(ex.configurationName) ?: ProblemDetails.tooManyRequests())

    private fun humanCheckRequired(limit: String): ProblemDetail? =
        humanCheck.siteKey?.let { siteKey ->
            when (limit) {
                "mail-per-ip" -> ProblemDetails.humanCheckRequired(siteKey, "같은 네트워크에서 메일 요청이 많았습니다. 사람인지 확인한 뒤 다시 보내 주세요.")
                "login-failures-per-ip" -> ProblemDetails.humanCheckRequired(siteKey, "같은 네트워크에서 로그인 실패가 많았습니다. 사람인지 확인한 뒤 다시 로그인해 주세요.")
                else -> null
            }
        }

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ResponseEntity<ProblemDetail> {
        log.error("처리하지 못한 예외", ex)
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(ProblemDetails.forStatus(HttpStatus.INTERNAL_SERVER_ERROR))
    }

    private companion object {
        const val INVALID_VALUE = "올바른 값이 아닙니다."
        const val REQUIRED_VALUE = "값이 필요합니다."
    }
}
