package club.happycupcake.commerce.auth.controller.dto.response

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * 콜백 리다이렉트의 error 쿼리 값. OAUTH_CANCELLED: 사용자가 동의 화면에서 취소함. OAUTH_FAILED: 제공자 오류나 state 불일치 등 그 밖의
 * 실패. EMAIL_TAKEN: 같은 이메일이 다른 로그인 방법으로 이미 가입되어 있음. 계정 연결은 하지 않는다. Values:
 * OAUTH_CANCELLED,OAUTH_FAILED,EMAIL_TAKEN
 */
enum class OAuthErrorCode(@get:JsonValue val value: String) {

    OAUTH_CANCELLED("OAUTH_CANCELLED"),
    OAUTH_FAILED("OAUTH_FAILED"),
    EMAIL_TAKEN("EMAIL_TAKEN");

    companion object {
        @JvmStatic
        @JsonCreator
        fun forValue(value: String): OAuthErrorCode {
            return values().firstOrNull { it.value == value }
                ?: throw IllegalArgumentException(
                    "Unexpected value '$value' for enum 'OAuthErrorCode'",
                )
        }
    }
}
