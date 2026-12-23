package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Size

/**
 * @param token 재설정 메일 링크의 token
 * @param password
 */
data class PasswordResetRequest(
    @get:Size(max = AuthConstraints.PasswordResetRequest.TOKEN_MAX_LENGTH)
    @param:JsonProperty("token", required = true)
    @get:JsonProperty("token", required = true)
    val token: String,
    @get:Size(
        min = AuthConstraints.PasswordResetRequest.PASSWORD_MIN_LENGTH,
        max = AuthConstraints.PasswordResetRequest.PASSWORD_MAX_LENGTH,
    )
    @param:JsonProperty("password", required = true)
    @get:JsonProperty("password", required = true)
    val password: String,
)
