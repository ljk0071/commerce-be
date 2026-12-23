package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size

/**
 * @param email
 */
data class SignupEmailRequest(
    @get:Email
    @get:Size(
        min = AuthConstraints.SignupEmailRequest.EMAIL_MIN_LENGTH,
        max = AuthConstraints.SignupEmailRequest.EMAIL_MAX_LENGTH,
    )
    @param:JsonProperty("email", required = true)
    @get:JsonProperty("email", required = true)
    val email: String,
)
