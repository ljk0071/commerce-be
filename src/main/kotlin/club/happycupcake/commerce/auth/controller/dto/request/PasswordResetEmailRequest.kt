package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size

/**
 * @param email
 */
data class PasswordResetEmailRequest(
    @get:Email
    @get:Size(
        min = AuthConstraints.PasswordResetEmailRequest.EMAIL_MIN_LENGTH,
        max = AuthConstraints.PasswordResetEmailRequest.EMAIL_MAX_LENGTH,
    )
    @param:JsonProperty("email", required = true)
    @get:JsonProperty("email", required = true)
    val email: String,
)
