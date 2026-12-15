package club.happycupcake.commerce.auth.controller.dto.request

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email

/**
 * @param email
 * @param password
 */
data class LoginRequest(
    @get:Email
    @param:JsonProperty("email", required = true)
    @get:JsonProperty("email", required = true)
    val email: String,
    @param:JsonProperty("password", required = true)
    @get:JsonProperty("password", required = true)
    val password: String,
)
