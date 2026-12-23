package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size

/**
 * @param email
 * @param password
 * @param humanCheckToken 429 HUMAN_CHECK_REQUIRED를 받은 뒤 다시 보낼 때만 넣는다. 화면의 Turnstile 위젯이 준 값이고 한 번만 쓸 수 있다
 */
data class LoginRequest(
    @get:Email
    @get:Size(min = AuthConstraints.LoginRequest.EMAIL_MIN_LENGTH)
    @param:JsonProperty("email", required = true)
    @get:JsonProperty("email", required = true)
    val email: String,
    @param:JsonProperty("password", required = true)
    @get:JsonProperty("password", required = true)
    val password: String,
    @get:Size(max = AuthConstraints.LoginRequest.HUMAN_CHECK_TOKEN_MAX_LENGTH)
    @param:JsonProperty("humanCheckToken")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("humanCheckToken")
    val humanCheckToken: String? = null,
)
