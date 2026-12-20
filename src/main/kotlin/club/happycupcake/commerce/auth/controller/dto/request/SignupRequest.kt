package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * @param email
 * @param password
 * @param name 공백(스페이스, 탭, 줄바꿈)만으로 된 값은 받지 않는다
 */
data class SignupRequest(
    @get:Email
    @get:Size(
        min = AuthConstraints.SignupRequest.EMAIL_MIN_LENGTH,
        max = AuthConstraints.SignupRequest.EMAIL_MAX_LENGTH,
    )
    @param:JsonProperty("email", required = true)
    @get:JsonProperty("email", required = true)
    val email: String,
    @get:Size(
        min = AuthConstraints.SignupRequest.PASSWORD_MIN_LENGTH,
        max = AuthConstraints.SignupRequest.PASSWORD_MAX_LENGTH,
    )
    @param:JsonProperty("password", required = true)
    @get:JsonProperty("password", required = true)
    val password: String,
    @get:Pattern(regexp = AuthConstraints.SignupRequest.NAME_PATTERN)
    @get:Size(
        min = AuthConstraints.SignupRequest.NAME_MIN_LENGTH,
        max = AuthConstraints.SignupRequest.NAME_MAX_LENGTH,
    )
    @param:JsonProperty("name", required = true)
    @get:JsonProperty("name", required = true)
    val name: String,
)
