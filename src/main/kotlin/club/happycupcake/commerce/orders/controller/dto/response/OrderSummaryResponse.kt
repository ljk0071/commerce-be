package club.happycupcake.commerce.orders.controller.dto.response

import club.happycupcake.commerce.common.controller.dto.response.Money
import club.happycupcake.commerce.orders.OrdersConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

/**
 * @param id
 * @param orderNumber
 * @param status
 * @param createdAt ISO-8601, 오프셋 포함 (예 2026-11-24T10:00:00+09:00)
 * @param total
 * @param firstLineName
 * @param lineCount
 */
data class OrderSummaryResponse(
    @param:JsonProperty("id", required = true)
    @get:JsonProperty("id", required = true)
    val id: java.util.UUID,
    @param:JsonProperty("orderNumber", required = true)
    @get:JsonProperty("orderNumber", required = true)
    val orderNumber: String,
    @field:Valid
    @param:JsonProperty("status", required = true)
    @get:JsonProperty("status", required = true)
    val status: OrderStatus,
    @param:JsonProperty("createdAt", required = true)
    @get:JsonProperty("createdAt", required = true)
    val createdAt: java.time.OffsetDateTime,
    @field:Valid
    @param:JsonProperty("total", required = true)
    @get:JsonProperty("total", required = true)
    val total: Money,
    @param:JsonProperty("firstLineName", required = true)
    @get:JsonProperty("firstLineName", required = true)
    val firstLineName: String,
    @get:Min(value = OrdersConstraints.OrderSummaryResponse.LINE_COUNT_MINIMUM)
    @param:JsonProperty("lineCount", required = true)
    @get:JsonProperty("lineCount", required = true)
    val lineCount: Int,
)
