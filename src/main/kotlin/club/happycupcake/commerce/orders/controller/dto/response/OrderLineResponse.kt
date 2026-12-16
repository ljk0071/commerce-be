package club.happycupcake.commerce.orders.controller.dto.response

import club.happycupcake.commerce.common.controller.dto.response.Image
import club.happycupcake.commerce.common.controller.dto.response.Money
import club.happycupcake.commerce.orders.OrdersConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

/**
 * @param productId
 * @param name 주문 시점 상품명 스냅샷
 * @param thumbnail
 * @param unitPrice
 * @param quantity
 * @param lineTotal
 */
data class OrderLineResponse(
    @param:JsonProperty("productId", required = true)
    @get:JsonProperty("productId", required = true)
    val productId: java.util.UUID,
    @param:JsonProperty("name", required = true)
    @get:JsonProperty("name", required = true)
    val name: String,
    @field:Valid
    @param:JsonProperty("thumbnail", required = true)
    @get:JsonProperty("thumbnail", required = true)
    val thumbnail: Image,
    @field:Valid
    @param:JsonProperty("unitPrice", required = true)
    @get:JsonProperty("unitPrice", required = true)
    val unitPrice: Money,
    @get:Min(value = OrdersConstraints.OrderLineResponse.QUANTITY_MINIMUM)
    @param:JsonProperty("quantity", required = true)
    @get:JsonProperty("quantity", required = true)
    val quantity: Int,
    @field:Valid
    @param:JsonProperty("lineTotal", required = true)
    @get:JsonProperty("lineTotal", required = true)
    val lineTotal: Money,
)
