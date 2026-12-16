package club.happycupcake.commerce.auth.controller.dto.response

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Email

/**
 * @param id
 * @param email
 * @param name
 */
data class UserResponse(
    @param:JsonProperty("id", required = true)
    @get:JsonProperty("id", required = true)
    val id: java.util.UUID,
    @get:Email
    @param:JsonProperty("email", required = true)
    @get:JsonProperty("email", required = true)
    val email: String,
    @param:JsonProperty("name", required = true)
    @get:JsonProperty("name", required = true)
    val name: String,
)
