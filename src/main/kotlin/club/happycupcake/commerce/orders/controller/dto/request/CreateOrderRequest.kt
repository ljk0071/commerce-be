package club.happycupcake.commerce.orders.controller.dto.request

import club.happycupcake.commerce.orders.OrdersConstraints
import club.happycupcake.commerce.orders.controller.dto.response.ExpectedCartItem
import club.happycupcake.commerce.orders.controller.dto.response.ShippingAddress
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Size

/**
 * @param shippingAddress
 * @param expectedItems 주문서에서 사용자가 확인한 장바구니 항목. 보내면 지금 장바구니와 상품, 수량이 모두 같아야 한다(순서는 보지 않는다). 주문서를 연 뒤 다른 탭이나 기기에서 장바구니를 바꿨으면 409 CART_CHANGED다. 보내지 않으면 지금 장바구니 그대로 주문한다.
 */
data class CreateOrderRequest(
    @field:Valid
    @param:JsonProperty("shippingAddress", required = true)
    @get:JsonProperty("shippingAddress", required = true)
    val shippingAddress: ShippingAddress,
    @field:Valid
    @get:Size(max = OrdersConstraints.CreateOrderRequest.EXPECTED_ITEMS_MAX_ITEMS)
    @param:JsonProperty("expectedItems")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("expectedItems")
    val expectedItems: List<ExpectedCartItem>? = null,
)
