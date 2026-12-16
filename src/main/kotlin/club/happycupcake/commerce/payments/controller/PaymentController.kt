package club.happycupcake.commerce.payments.controller

import club.happycupcake.commerce.auth.security.UserPrincipal
import club.happycupcake.commerce.orders.controller.dto.request.ConfirmPaymentRequest
import club.happycupcake.commerce.orders.controller.dto.response.OrderResponse
import club.happycupcake.commerce.orders.controller.dto.response.PaymentCheckoutResponse
import club.happycupcake.commerce.orders.service.OrderExpiry
import club.happycupcake.commerce.payments.service.PaymentService
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import java.util.UUID
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 토스페이먼츠 결제위젯으로 주문을 결제한다. 프론트엔드는 토스 API를 부르지 않고 이 두 API만 부른다.
 * 기한이 지난 결제 대기 주문은 서비스의 트랜잭션이 열리기 전에 먼저 만료한다([OrderExpiry.expireOverdue]).
 */
@RestController
@RequestMapping(version = "v1", path = ["/api/{version}/orders/{orderId}/payment"])
class PaymentController(private val paymentService: PaymentService, private val expiry: OrderExpiry) {

    @PostMapping("/checkout")
    fun startPaymentCheckout(@AuthenticationPrincipal principal: UserPrincipal, @PathVariable @Min(1) orderId: Long): PaymentCheckoutResponse {
        expiry.expireOverdue(principal.id, orderId)
        return paymentService.startCheckout(principal.id, orderId)
    }

    @PostMapping("/confirm")
    fun confirmPayment(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Min(1) orderId: Long,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody body: ConfirmPaymentRequest,
    ): OrderResponse {
        expiry.expireOverdue(principal.id, orderId)
        return paymentService.confirm(principal.id, orderId, idempotencyKey, body)
    }
}
