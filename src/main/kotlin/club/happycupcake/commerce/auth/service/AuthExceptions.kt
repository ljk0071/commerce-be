package club.happycupcake.commerce.auth.service

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.common.controller.dto.response.FieldError
import club.happycupcake.commerce.common.error.ProblemDetails
import org.springframework.http.HttpStatus
import org.springframework.web.ErrorResponseException

/** 409 EMAIL_TAKEN. 탈퇴하지 않은 회원이 이미 쓰는 이메일이다. */
class EmailTakenException(cause: Throwable? = null) :
    ErrorResponseException(
        HttpStatus.CONFLICT,
        ProblemDetails.of(HttpStatus.CONFLICT, ErrorCode.EMAIL_TAKEN, "이미 가입한 이메일입니다."),
        cause,
    )

/**
 * 400 VALIDATION_FAILED. 계약은 64자까지 받지만, 한글처럼 한 글자가 여러 바이트인 비밀번호는 BCrypt 한도(72바이트)를 넘을 수 있다.
 */
class PasswordTooLongException :
    ErrorResponseException(
        HttpStatus.BAD_REQUEST,
        ProblemDetails.validationFailed(listOf(FieldError("password", "비밀번호가 너무 깁니다. 한글은 24자까지 쓸 수 있습니다."))),
        null,
    )
