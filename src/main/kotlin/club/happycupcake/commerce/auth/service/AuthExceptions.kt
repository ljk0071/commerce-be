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

/** 400 SIGNUP_TOKEN_INVALID. 가입 확인 메일의 토큰이 없거나, 이미 썼거나, 만료됐다. */
class SignupTokenInvalidException :
    ErrorResponseException(
        HttpStatus.BAD_REQUEST,
        ProblemDetails.of(HttpStatus.BAD_REQUEST, ErrorCode.SIGNUP_TOKEN_INVALID, "링크가 만료되었거나 이미 사용되었습니다. 메일을 다시 받아 주세요."),
        null,
    )

/** 400 PASSWORD_RESET_TOKEN_INVALID. 비밀번호 재설정 메일의 토큰이 없거나, 이미 썼거나, 만료됐다. */
class PasswordResetTokenInvalidException :
    ErrorResponseException(
        HttpStatus.BAD_REQUEST,
        ProblemDetails.of(HttpStatus.BAD_REQUEST, ErrorCode.PASSWORD_RESET_TOKEN_INVALID, "링크가 만료되었거나 이미 사용되었습니다. 메일을 다시 받아 주세요."),
        null,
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

/** 400 OAUTH_CODE_INVALID. 소셜 로그인 1회용 코드가 없거나, 이미 썼거나, 60초가 지났거나, 다른 브라우저(binding)에서 시작했다. 넷을 구분하지 않는다. */
class OAuthCodeInvalidException :
    ErrorResponseException(
        HttpStatus.BAD_REQUEST,
        ProblemDetails.of(HttpStatus.BAD_REQUEST, ErrorCode.OAUTH_CODE_INVALID, "로그인 코드가 올바르지 않거나 만료되었습니다. 다시 로그인해 주세요."),
        null,
    )
