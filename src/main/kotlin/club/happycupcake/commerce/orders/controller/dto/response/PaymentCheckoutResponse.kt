package club.happycupcake.commerce.orders.controller.dto.response

import club.happycupcake.commerce.common.controller.dto.response.Money
import club.happycupcake.commerce.orders.OrdersConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * 토스페이먼츠 결제위젯 SDK v2에 넘길 값
 *
 * @param clientKey 결제위젯 연동 키 (test_gck_ 또는 live_gck_로 시작)
 * @param customerKey 사용자별 고정값. 추측할 수 없는 값(UUID 등)을 쓰고 이메일이나 일련번호를 쓰지 않는다
 * @param tossOrderId 토스에 넘길 주문 id. 주문마다 고유하다. Order.orderNumber를 그대로 써도 된다
 * @param orderName
 * @param amount
 * @param customerName
 * @param customerEmail
 * @param paymentDueAt 결제 기한. 주문의 paymentDueAt과 같다. 지나면 결제할 수 없다
 */
data class PaymentCheckoutResponse(
    @param:JsonProperty("clientKey", required = true)
    @get:JsonProperty("clientKey", required = true)
    val clientKey: String,
    @get:Pattern(regexp = OrdersConstraints.PaymentCheckoutResponse.CUSTOMER_KEY_PATTERN)
    @param:JsonProperty("customerKey", required = true)
    @get:JsonProperty("customerKey", required = true)
    val customerKey: String,
    @get:Pattern(regexp = OrdersConstraints.PaymentCheckoutResponse.TOSS_ORDER_ID_PATTERN)
    @param:JsonProperty("tossOrderId", required = true)
    @get:JsonProperty("tossOrderId", required = true)
    val tossOrderId: String,
    @get:Size(max = OrdersConstraints.PaymentCheckoutResponse.ORDER_NAME_MAX_LENGTH)
    @param:JsonProperty("orderName", required = true)
    @get:JsonProperty("orderName", required = true)
    val orderName: String,
    @field:Valid
    @param:JsonProperty("amount", required = true)
    @get:JsonProperty("amount", required = true)
    val amount: Money,
    @param:JsonProperty("customerName", required = true)
    @get:JsonProperty("customerName", required = true)
    val customerName: String,
    @get:Email
    @param:JsonProperty("customerEmail", required = true)
    @get:JsonProperty("customerEmail", required = true)
    val customerEmail: String,
    @param:JsonProperty("paymentDueAt", required = true)
    @get:JsonProperty("paymentDueAt", required = true)
    val paymentDueAt: java.time.OffsetDateTime,
)
