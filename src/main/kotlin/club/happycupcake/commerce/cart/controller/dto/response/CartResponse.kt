package club.happycupcake.commerce.cart.controller.dto.response

import club.happycupcake.commerce.cart.CartConstraints
import club.happycupcake.commerce.common.controller.dto.response.Money
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

/**
 * @param items 담은 순서대로
 * @param itemCount 수량 합계
 * @param subtotal
 * @param shippingFee subtotal이 freeShippingThreshold 이상이면 0, 아니면 3,000원. 빈 장바구니는 0
 * @param freeShippingThreshold 무료 배송 기준 금액 (현재 50,000원). 프론트엔드는 이 값으로 안내 문구를 만든다.
 * @param total
 */
data class CartResponse(
    @field:Valid
    @param:JsonProperty("items", required = true)
    @get:JsonProperty("items", required = true)
    val items: List<CartItemResponse>,
    @get:Min(value = CartConstraints.CartResponse.ITEM_COUNT_MINIMUM)
    @param:JsonProperty("itemCount", required = true)
    @get:JsonProperty("itemCount", required = true)
    val itemCount: Int,
    @field:Valid
    @param:JsonProperty("subtotal", required = true)
    @get:JsonProperty("subtotal", required = true)
    val subtotal: Money,
    @field:Valid
    @param:JsonProperty("shippingFee", required = true)
    @get:JsonProperty("shippingFee", required = true)
    val shippingFee: Money,
    @field:Valid
    @param:JsonProperty("freeShippingThreshold", required = true)
    @get:JsonProperty("freeShippingThreshold", required = true)
    val freeShippingThreshold: Money,
    @field:Valid
    @param:JsonProperty("total", required = true)
    @get:JsonProperty("total", required = true)
    val total: Money,
)
