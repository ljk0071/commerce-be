package club.happycupcake.commerce.orders.controller

import club.happycupcake.commerce.auth.security.UserPrincipal
import club.happycupcake.commerce.orders.controller.dto.request.CreateOrderRequest
import club.happycupcake.commerce.orders.controller.dto.response.OrderResponse
import club.happycupcake.commerce.orders.controller.dto.response.OrderSummaryResponse
import club.happycupcake.commerce.orders.service.OrderExpiry
import club.happycupcake.commerce.orders.service.OrderService
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import java.util.UUID
import org.springframework.data.web.PagedModel
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 로그인한 사용자의 주문. 남의 주문은 404다.
 * 조회와 취소는 기한이 지난 결제 대기 주문을 먼저 만료한다(BACKEND_GUIDE "결제 기한 만료"). 만료는 토스를 조회할 수 있으므로 서비스의 트랜잭션이
 * 열리기 전에 여기서 부른다. 서비스 안에서 부르면 요청 트랜잭션의 커넥션을 쥔 채 만료 트랜잭션의 커넥션을 하나 더 잡는다.
 */
@RestController
@RequestMapping(version = "v1", path = ["/api/{version}/orders"])
class OrderController(private val orderService: OrderService, private val expiry: OrderExpiry) {

    @GetMapping
    fun listOrders(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(60) size: Int,
    ): PagedModel<OrderSummaryResponse> {
        expiry.expireOverdue(principal.id)
        return PagedModel(orderService.listOrders(principal.id, page, size))
    }

    /** 새 주문이면 201, 같은 Idempotency-Key로 이미 만든 주문이면 200이다. */
    @PostMapping
    fun createOrder(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody body: CreateOrderRequest,
    ): ResponseEntity<OrderResponse> {
        val result = orderService.createOrder(principal.id, idempotencyKey, body)
        return ResponseEntity.status(if (result.created) HttpStatus.CREATED else HttpStatus.OK).body(result.order)
    }

    @GetMapping("/{orderId}")
    fun getOrder(@AuthenticationPrincipal principal: UserPrincipal, @PathVariable @Min(1) orderId: Long): OrderResponse {
        expiry.expireOverdue(principal.id, orderId)
        return orderService.getOrder(principal.id, orderId)
    }

    /** 이미 취소한 주문도 200과 현재 주문이다. */
    @PostMapping("/{orderId}/cancel")
    fun cancelOrder(@AuthenticationPrincipal principal: UserPrincipal, @PathVariable @Min(1) orderId: Long): OrderResponse {
        expiry.expireOverdue(principal.id, orderId)
        return orderService.cancelOrder(principal.id, orderId)
    }
}
