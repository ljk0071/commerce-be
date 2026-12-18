package club.happycupcake.commerce.common.error

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.http.HttpStatus

/** code를 정하지 않은 오류의 상태별 기본 code(BACKEND_GUIDE "오류 응답") */
class ProblemDetailsTest {

    @ParameterizedTest
    @CsvSource(
        "BAD_REQUEST, VALIDATION_FAILED",
        "UNAUTHORIZED, UNAUTHORIZED",
        "FORBIDDEN, FORBIDDEN",
        "NOT_FOUND, NOT_FOUND",
        "METHOD_NOT_ALLOWED, UNSUPPORTED_REQUEST",
        "NOT_ACCEPTABLE, UNSUPPORTED_REQUEST",
        "UNSUPPORTED_MEDIA_TYPE, UNSUPPORTED_REQUEST",
        "CONFLICT, CONFLICT",
        "I_AM_A_TEAPOT, INTERNAL_ERROR",
        "SERVICE_UNAVAILABLE, INTERNAL_ERROR",
    )
    fun `상태마다 계약의 기본 code를 쓴다`(status: HttpStatus, code: ErrorCode) {
        val problem = ProblemDetails.forStatus(status)

        assertThat(problem.status).isEqualTo(status.value())
        assertThat(problem.properties).containsEntry("code", code)
        assertThat(problem.type.toString()).isEqualTo("about:blank")
    }
}
