package club.happycupcake.commerce.auth.controller.dto.response

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email

/**
 * @param email 메일을 받은 이메일(소문자)
 */
data class EmailTokenResponse(
    @get:Email
    @param:JsonProperty("email", required = true)
    @get:JsonProperty("email", required = true)
    val email: String,
)
