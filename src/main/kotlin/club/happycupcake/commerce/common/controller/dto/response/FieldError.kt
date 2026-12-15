package club.happycupcake.commerce.common.controller.dto.response

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * @param `field` JSON 경로. 예 shippingAddress.phone
 * @param message 사용자에게 그대로 보여줄 한국어 문장
 */
data class FieldError(
    @param:JsonProperty("field", required = true)
    @get:JsonProperty("field", required = true)
    val `field`: String,
    @param:JsonProperty("message", required = true)
    @get:JsonProperty("message", required = true)
    val message: String,
)
