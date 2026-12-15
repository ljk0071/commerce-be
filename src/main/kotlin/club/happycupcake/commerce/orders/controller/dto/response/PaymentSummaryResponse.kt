package club.happycupcake.commerce.orders.controller.dto.response

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid

/**
 * @param method 토스 응답의 method 그대로 (예 카드, 간편결제, 계좌이체)
 * @param approvedAt
 * @param receiptUrl 토스 영수증 주소
 */
data class PaymentSummaryResponse(
    @param:JsonProperty("method", required = true)
    @get:JsonProperty("method", required = true)
    val method: String,
    @param:JsonProperty("approvedAt", required = true)
    @get:JsonProperty("approvedAt", required = true)
    val approvedAt: java.time.OffsetDateTime,
    @field:Valid
    @param:JsonProperty("receiptUrl", required = true)
    @get:JsonProperty("receiptUrl", required = true)
    val receiptUrl: java.net.URI?,
)
