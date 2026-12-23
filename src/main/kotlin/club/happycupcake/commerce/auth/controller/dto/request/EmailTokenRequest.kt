package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Size

/**
 * @param token 메일 링크의 token
 */
data class EmailTokenRequest(
    @get:Size(max = AuthConstraints.EmailTokenRequest.TOKEN_MAX_LENGTH)
    @param:JsonProperty("token", required = true)
    @get:JsonProperty("token", required = true)
    val token: String,
)
