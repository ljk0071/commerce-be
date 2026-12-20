package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size

/**
 * @param email
 * @param password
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
)
