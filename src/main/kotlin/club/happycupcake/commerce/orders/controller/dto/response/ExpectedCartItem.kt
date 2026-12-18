package club.happycupcake.commerce.orders.controller.dto.response

import club.happycupcake.commerce.orders.OrdersConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Min

/**
 * @param productId
 * @param quantity
 */
data class ExpectedCartItem(
    @param:JsonProperty("productId", required = true)
    @get:JsonProperty("productId", required = true)
    val productId: java.util.UUID,
    @get:Min(value = OrdersConstraints.ExpectedCartItem.QUANTITY_MINIMUM)
    @param:JsonProperty("quantity", required = true)
    @get:JsonProperty("quantity", required = true)
    val quantity: Int,
)
