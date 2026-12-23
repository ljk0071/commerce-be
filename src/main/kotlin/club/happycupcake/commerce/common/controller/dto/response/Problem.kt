package club.happycupcake.commerce.common.controller.dto.response

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid

/**
 * RFC 9457 Problem Details. Spring의 ProblemDetail에 code, errors 속성을 더한 형태
 *
 * @param type
 * @param title
 * @param status
 * @param code
 * @param detail 사용자에게 보여줄 수 있는 한국어 문장
 * @param instance
 * @param tossCode PAYMENT_REJECTED일 때 토스페이먼츠 오류 코드 (예 REJECT_CARD_PAYMENT)
 * @param humanCheckSiteKey HUMAN_CHECK_REQUIRED일 때 Turnstile 위젯을 그릴 공개 사이트 키
 * @param errors
 */
data class Problem(
    @param:JsonProperty("type", required = true)
    @get:JsonProperty("type", required = true)
    val type: String = "about:blank",
    @param:JsonProperty("title", required = true)
    @get:JsonProperty("title", required = true)
    val title: String,
    @param:JsonProperty("status", required = true)
    @get:JsonProperty("status", required = true)
    val status: Int,
    @field:Valid
    @param:JsonProperty("code", required = true)
    @get:JsonProperty("code", required = true)
    val code: ErrorCode,
    @param:JsonProperty("detail")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("detail")
    val detail: String? = null,
    @param:JsonProperty("instance")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("instance")
    val instance: String? = null,
    @param:JsonProperty("tossCode")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("tossCode")
    val tossCode: String? = null,
    @param:JsonProperty("humanCheckSiteKey")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("humanCheckSiteKey")
    val humanCheckSiteKey: String? = null,
    @field:Valid
    @param:JsonProperty("errors")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("errors")
    val errors: List<FieldError>? = null,
)
