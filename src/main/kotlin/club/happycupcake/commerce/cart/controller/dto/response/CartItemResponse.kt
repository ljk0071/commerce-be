package club.happycupcake.commerce.cart.controller.dto.response

import club.happycupcake.commerce.cart.CartConstraints
import club.happycupcake.commerce.catalog.controller.dto.response.StockStatus
import club.happycupcake.commerce.common.controller.dto.response.Image
import club.happycupcake.commerce.common.controller.dto.response.Money
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

/**
 * @param productId
 * @param name
 * @param thumbnail
 * @param unitPrice
 * @param quantity
 * @param lineTotal
 * @param stockStatus
 * @param maxPerOrder
 * @param maxQuantity 지금 지정할 수 있는 최대 수량. min(현재 재고, maxPerOrder). 0이면 품절이다.
 */
data class CartItemResponse(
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
    @get:Min(value = CartConstraints.CartItemResponse.QUANTITY_MINIMUM)
    @param:JsonProperty("quantity", required = true)
    @get:JsonProperty("quantity", required = true)
    val quantity: Int,
    @field:Valid
    @param:JsonProperty("lineTotal", required = true)
    @get:JsonProperty("lineTotal", required = true)
    val lineTotal: Money,
    @field:Valid
    @param:JsonProperty("stockStatus", required = true)
    @get:JsonProperty("stockStatus", required = true)
    val stockStatus: StockStatus,
    @get:Min(value = CartConstraints.CartItemResponse.MAX_PER_ORDER_MINIMUM)
    @param:JsonProperty("maxPerOrder", required = true)
    @get:JsonProperty("maxPerOrder", required = true)
    val maxPerOrder: Int,
    @get:Min(value = CartConstraints.CartItemResponse.MAX_QUANTITY_MINIMUM)
    @param:JsonProperty("maxQuantity", required = true)
    @get:JsonProperty("maxQuantity", required = true)
    val maxQuantity: Int,
)
