package club.happycupcake.commerce.orders.controller.dto.response

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * 상태 전이 (spec/tla/Checkout.tla 로 검증): PENDING_PAYMENT → PAID → SHIPPED → DELIVERED PENDING_PAYMENT
 * → CANCELLED (사용자 취소 또는 결제 기한 30분 만료) PAID → CANCELLED (사용자 취소, 환불) SHIPPED, DELIVERED 이후 취소 불가.
 * SHIPPED/DELIVERED 전이는 백엔드(관리자) 전용. Values: PENDING_PAYMENT,PAID,SHIPPED,DELIVERED,CANCELLED
 */
enum class OrderStatus(@get:JsonValue val value: String) {

    PENDING_PAYMENT("PENDING_PAYMENT"),
    PAID("PAID"),
    SHIPPED("SHIPPED"),
    DELIVERED("DELIVERED"),
    CANCELLED("CANCELLED");

    companion object {
        @JvmStatic
        @JsonCreator
        fun forValue(value: String): OrderStatus {
            return values().firstOrNull { it.value == value }
                ?: throw IllegalArgumentException(
                    "Unexpected value '$value' for enum 'OrderStatus'",
                )
        }
    }
}
