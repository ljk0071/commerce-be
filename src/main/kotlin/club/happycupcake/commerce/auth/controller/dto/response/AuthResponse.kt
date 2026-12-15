package club.happycupcake.commerce.auth.controller.dto.response

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid

/**
 * 로그인한 사용자. 세션은 Set-Cookie로 온다
 *
 * @param user
 */
data class AuthResponse(
    @field:Valid
    @param:JsonProperty("user", required = true)
    @get:JsonProperty("user", required = true)
    val user: UserResponse,
)
