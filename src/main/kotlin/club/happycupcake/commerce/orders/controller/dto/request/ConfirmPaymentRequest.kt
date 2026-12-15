package club.happycupcake.commerce.orders.controller.dto.request

import club.happycupcake.commerce.orders.OrdersConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * @param paymentKey
 * @param tossOrderId
 * @param amount successUrl 쿼리의 amount. 원 단위
 */
data class ConfirmPaymentRequest(
    @get:Size(
        min = OrdersConstraints.ConfirmPaymentRequest.PAYMENT_KEY_MIN_LENGTH,
        max = OrdersConstraints.ConfirmPaymentRequest.PAYMENT_KEY_MAX_LENGTH,
    )
    @param:JsonProperty("paymentKey", required = true)
    @get:JsonProperty("paymentKey", required = true)
    val paymentKey: String,
    @get:Pattern(regexp = OrdersConstraints.ConfirmPaymentRequest.TOSS_ORDER_ID_PATTERN)
    @param:JsonProperty("tossOrderId", required = true)
    @get:JsonProperty("tossOrderId", required = true)
    val tossOrderId: String,
    @get:Min(value = 0L)
    @param:JsonProperty("amount", required = true)
    @get:JsonProperty("amount", required = true)
    val amount: Long,
)
