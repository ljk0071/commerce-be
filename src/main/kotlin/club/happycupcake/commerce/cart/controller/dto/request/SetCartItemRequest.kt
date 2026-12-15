package club.happycupcake.commerce.cart.controller.dto.request

import club.happycupcake.commerce.cart.CartConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Min

/** @param quantity maxPerOrder 이하 */
data class SetCartItemRequest(
    @get:Min(value = CartConstraints.SetCartItemRequest.QUANTITY_MINIMUM)
    @param:JsonProperty("quantity", required = true)
    @get:JsonProperty("quantity", required = true)
    val quantity: Int,
)
