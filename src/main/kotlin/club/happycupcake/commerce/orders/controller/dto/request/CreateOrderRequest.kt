package club.happycupcake.commerce.orders.controller.dto.request

import club.happycupcake.commerce.orders.controller.dto.response.ShippingAddress
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid

/** @param shippingAddress */
data class CreateOrderRequest(
    @field:Valid
    @param:JsonProperty("shippingAddress", required = true)
    @get:JsonProperty("shippingAddress", required = true)
    val shippingAddress: ShippingAddress,
)
