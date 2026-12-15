package club.happycupcake.commerce.common.controller.dto.response

import club.happycupcake.commerce.common.CommonConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

/**
 * @param url
 * @param alt 대체 텍스트. 장식 이미지면 빈 문자열
 * @param width
 * @param height
 */
data class Image(
    @field:Valid
    @param:JsonProperty("url", required = true)
    @get:JsonProperty("url", required = true)
    val url: java.net.URI,
    @param:JsonProperty("alt", required = true)
    @get:JsonProperty("alt", required = true)
    val alt: String,
    @get:Min(value = CommonConstraints.Image.WIDTH_MINIMUM)
    @param:JsonProperty("width", required = true)
    @get:JsonProperty("width", required = true)
    val width: Int,
    @get:Min(value = CommonConstraints.Image.HEIGHT_MINIMUM)
    @param:JsonProperty("height", required = true)
    @get:JsonProperty("height", required = true)
    val height: Int,
)
