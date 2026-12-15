package club.happycupcake.commerce.auth.controller.dto.request

import club.happycupcake.commerce.auth.AuthConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * @param code
 * @param binding startOAuthLogin에 보낸 binding. Next.js가 쿠키에서 읽어 보낸다
 */
data class OAuthTokenRequest(
    @get:Size(
        min = AuthConstraints.OAuthTokenRequest.CODE_MIN_LENGTH,
        max = AuthConstraints.OAuthTokenRequest.CODE_MAX_LENGTH,
    )
    @param:JsonProperty("code", required = true)
    @get:JsonProperty("code", required = true)
    val code: String,
    @get:Pattern(regexp = AuthConstraints.OAuthTokenRequest.BINDING_PATTERN)
    @param:JsonProperty("binding", required = true)
    @get:JsonProperty("binding", required = true)
    val binding: String,
)
