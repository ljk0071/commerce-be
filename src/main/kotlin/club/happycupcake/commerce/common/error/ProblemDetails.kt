package club.happycupcake.commerce.common.error

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.controller.dto.response.FieldError
import java.net.URI
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail

/** 모든 오류 응답 본문을 만드는 유일한 곳. 계약의 `Problem` 스키마(ProblemDetail + code, errors)를 만든다. */
object ProblemDetails {

    private val ABOUT_BLANK: URI = URI.create("about:blank")

    fun of(
        status: HttpStatus,
        code: ErrorCode,
        detail: String,
        errors: List<FieldError>? = null,
    ): ProblemDetail {
        val problem = ProblemDetail.forStatusAndDetail(status, detail)
        // 계약은 type을 필수로 둔다. Spring 7은 type을 정하지 않으면 null로 두어 JSON에서 뺀다.
        problem.type = ABOUT_BLANK
        problem.title = status.reasonPhrase
        problem.setProperty("code", code)
        if (errors != null) {
            problem.setProperty("errors", errors)
        }
        return problem
    }

    fun validationFailed(errors: List<FieldError>): ProblemDetail =
        of(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "입력값을 확인해 주세요.", errors)

    fun unauthorized(): ProblemDetail =
        of(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED, "로그인이 필요합니다.")

    /** 없는 이메일과 틀린 비밀번호를 구분하지 않는다. */
    fun invalidCredentials(): ProblemDetail =
        of(HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_CREDENTIALS, "이메일 또는 비밀번호가 맞지 않습니다.")

    /** CSRF 토큰이 없거나 틀렸다. */
    fun csrfRejected(): ProblemDetail =
        of(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "요청을 확인할 수 없습니다. 새로 고친 뒤 다시 시도해 주세요.")

    /** 낙관적 잠금 실패. 다른 요청이 같은 자원을 먼저 바꿨다. */
    fun conflict(): ProblemDetail =
        of(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "다른 곳에서 먼저 변경되었습니다. 새로 고친 뒤 다시 시도해 주세요.")

    /** @param humanCheckSiteKey 있으면 기다리는 대신 이 키의 Turnstile 위젯으로 사람인지 확인하고 바로 다시 할 수 있다 */
    fun tooManyRequests(humanCheckSiteKey: String?): ProblemDetail =
        if (humanCheckSiteKey == null) {
            of(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.TOO_MANY_REQUESTS, "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.")
        } else {
            of(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.HUMAN_CHECK_REQUIRED, "같은 네트워크에서 메일 요청이 많았습니다. 사람인지 확인한 뒤 다시 보내 주세요.")
                .apply { setProperty("humanCheckSiteKey", humanCheckSiteKey) }
        }

    /** code를 정하지 않은 오류의 기본값. 계약(BACKEND_GUIDE "오류 응답")의 상태별 기본 code를 따른다. */
    fun forStatus(status: HttpStatus): ProblemDetail =
        when (status) {
            HttpStatus.BAD_REQUEST -> of(status, ErrorCode.VALIDATION_FAILED, "입력값을 확인해 주세요.")
            HttpStatus.UNAUTHORIZED -> unauthorized()
            HttpStatus.FORBIDDEN -> of(status, ErrorCode.FORBIDDEN, "접근할 수 없습니다.")
            HttpStatus.NOT_FOUND -> of(status, ErrorCode.NOT_FOUND, "요청한 정보를 찾을 수 없습니다.")
            HttpStatus.METHOD_NOT_ALLOWED,
            HttpStatus.NOT_ACCEPTABLE,
            HttpStatus.UNSUPPORTED_MEDIA_TYPE,
            -> of(status, ErrorCode.UNSUPPORTED_REQUEST, "지원하지 않는 요청입니다.")
            HttpStatus.CONFLICT -> conflict()
            else -> of(status, ErrorCode.INTERNAL_ERROR, "일시적인 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.")
        }
}
