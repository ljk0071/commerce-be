package club.happycupcake.commerce.orders.controller.dto.response

import club.happycupcake.commerce.common.controller.dto.response.Money
import club.happycupcake.commerce.orders.OrdersConstraints
import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonValue
import jakarta.validation.Valid
import jakarta.validation.constraints.Size

/**
 * @param id
 * @param orderNumber
 * @param status
 * @param createdAt
 * @param paymentDueAt PENDING_PAYMENT일 때만 값이 있다. 기한이 지난 PENDING_PAYMENT 주문은 응답 전에 CANCELLED로 바뀌므로,
 *   응답의 paymentDueAt은 항상 미래다.
 * @param paidAt
 * @param cancelledAt
 * @param lines
 * @param subtotal
 * @param shippingFee
 * @param total
 * @param shippingAddress
 * @param payment PAID 이후 결제 정보. 결제 전이면 null
 * @param allowedActions 지금 상태에서 사용자가 할 수 있는 행동. 프론트엔드는 상태값으로 버튼을 계산하지 않고 이 배열만 본다. PENDING_PAYMENT
 *   → [PAY, CANCEL], PAID → [CANCEL], 그 외 → []
 */
data class OrderResponse(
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
    @param:JsonProperty("paymentDueAt", required = true)
    @get:JsonProperty("paymentDueAt", required = true)
    val paymentDueAt: java.time.OffsetDateTime?,
    @param:JsonProperty("paidAt", required = true)
    @get:JsonProperty("paidAt", required = true)
    val paidAt: java.time.OffsetDateTime?,
    @param:JsonProperty("cancelledAt", required = true)
    @get:JsonProperty("cancelledAt", required = true)
    val cancelledAt: java.time.OffsetDateTime?,
    @field:Valid
    @get:Size(min = OrdersConstraints.OrderResponse.LINES_MIN_ITEMS)
    @param:JsonProperty("lines", required = true)
    @get:JsonProperty("lines", required = true)
    val lines: List<OrderLineResponse>,
    @field:Valid
    @param:JsonProperty("subtotal", required = true)
    @get:JsonProperty("subtotal", required = true)
    val subtotal: Money,
    @field:Valid
    @param:JsonProperty("shippingFee", required = true)
    @get:JsonProperty("shippingFee", required = true)
    val shippingFee: Money,
    @field:Valid
    @param:JsonProperty("total", required = true)
    @get:JsonProperty("total", required = true)
    val total: Money,
    @field:Valid
    @param:JsonProperty("shippingAddress", required = true)
    @get:JsonProperty("shippingAddress", required = true)
    val shippingAddress: ShippingAddress,
    @field:Valid
    @param:JsonProperty("payment", required = true)
    @get:JsonProperty("payment", required = true)
    val payment: PaymentSummaryResponse?,
    @param:JsonProperty("allowedActions", required = true)
    @get:JsonProperty("allowedActions", required = true)
    val allowedActions: List<OrderResponse.AllowedActions>,
) {

    /**
     * 지금 상태에서 사용자가 할 수 있는 행동. 프론트엔드는 상태값으로 버튼을 계산하지 않고 이 배열만 본다. PENDING_PAYMENT → [PAY, CANCEL],
     * PAID → [CANCEL], 그 외 → [] Values: PAY,CANCEL
     */
    enum class AllowedActions(@get:JsonValue val value: String) {

        PAY("PAY"),
        CANCEL("CANCEL");

        companion object {
            @JvmStatic
            @JsonCreator
            fun forValue(value: String): AllowedActions {
                return values().firstOrNull { it.value == value }
                    ?: throw IllegalArgumentException(
                        "Unexpected value '$value' for enum 'AllowedActions'",
                    )
            }
        }
    }
}
