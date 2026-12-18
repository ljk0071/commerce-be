package club.happycupcake.commerce.payments.service

import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.catalog.service.CatalogService.Companion.won
import club.happycupcake.commerce.common.truncate
import club.happycupcake.commerce.orders.controller.dto.request.ConfirmPaymentRequest
import club.happycupcake.commerce.orders.controller.dto.response.OrderResponse
import club.happycupcake.commerce.orders.controller.dto.response.PaymentCheckoutResponse
import club.happycupcake.commerce.orders.domain.Order
import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.orders.service.IdempotencyKeyReusedException
import club.happycupcake.commerce.orders.service.IdempotencyRecords
import club.happycupcake.commerce.orders.service.IdempotentOperation
import club.happycupcake.commerce.orders.service.OrderExpiry
import club.happycupcake.commerce.orders.service.OrderNotFoundException
import club.happycupcake.commerce.orders.service.OrderResponses
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.findOrderPayment
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.payments.toss.TossProperties
import java.time.Clock
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 토스페이먼츠 결제(BACKEND_GUIDE "토스페이먼츠 결제"). 결제창에 넘길 값과 결제 승인.
 * 그 전에 기한이 지난 결제 대기 주문을 만료하는 일([OrderExpiry.expireOverdue])은 컨트롤러가 이 트랜잭션이 열리기 전에 한다.
 */
@Service
@Transactional
class PaymentService(
    private val orderRepository: OrderRepository,
    private val userRepository: UserRepository,
    private val paymentRepository: PaymentRepository,
    private val idempotencyRecords: IdempotencyRecords,
    private val attempts: PaymentAttempts,
    private val toss: TossPayments,
    private val tossProperties: TossProperties,
    private val responses: OrderResponses,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /** 결제위젯에 넘길 값. 상태를 바꾸지 않는다. 결제 대기가 아니거나 기한이 지났으면 409 `ORDER_NOT_PAYABLE`이다. */
    @Transactional(readOnly = true)
    fun startCheckout(userId: UUID, orderId: UUID): PaymentCheckoutResponse {
        val order = orderRepository.findByIdAndUserId(orderId, userId) ?: throw OrderNotFoundException()
        requirePayable(order, Instant.now(clock))
        val user = userRepository.findByIdOrNull(userId) ?: throw OrderNotFoundException()
        return PaymentCheckoutResponse(
            clientKey = tossProperties.clientKey,
            customerKey = user.customerKey.toString(),
            tossOrderId = order.tossOrderId,
            orderName = orderName(order.lines.first().name, order.lines.size),
            amount = won(order.total),
            customerName = user.name,
            customerEmail = user.email,
            paymentDueAt = responses.time(order.paymentDueAt),
        )
    }

    /**
     * 결제를 승인한다. 계약의 순서를 그대로 따른다(BACKEND_GUIDE "confirmPayment"):
     * 키 차지 → 주문 잠금 → 같은 paymentKey로 이미 결제했으면 200 → 결제할 수 없으면 409 → 금액이 다르면 422
     * → 승인 시도를 따로 커밋 → 토스 승인 → PAID. 409, 422, 500으로 끝나면 롤백해 키 행이 남지 않는다.
     */
    fun confirm(userId: UUID, orderId: UUID, idempotencyKey: UUID, request: ConfirmPaymentRequest): OrderResponse {
        val requestHash = idempotencyRecords.hash(orderId, request)
        idempotencyRecords.claim(userId, idempotencyKey, IdempotentOperation.CONFIRM_PAYMENT, requestHash)?.let { previous ->
            if (previous.operation != IdempotentOperation.CONFIRM_PAYMENT || previous.requestHash != requestHash) {
                throw IdempotencyKeyReusedException()
            }
            // 기록은 이 사용자가 끝낸 요청이라 주문이 늘 있다.
            return responses.toResponse(orderRepository.findByIdAndUserId(previous.orderId!!, userId)!!)
        }

        val order = orderRepository.findForUpdateByIdAndUserId(orderId, userId) ?: throw OrderNotFoundException()
        if (order.status == OrderStatus.PAID && paidWith(order) == request.paymentKey) {
            return complete(userId, idempotencyKey, order)
        }
        requirePayable(order, Instant.now(clock))
        if (request.tossOrderId != order.tossOrderId || request.amount != order.total) throw PaymentAmountMismatchException()

        val paymentId =
            attempts.begin(order.id, request.paymentKey, order.tossOrderId, order.total)
                ?: throw PaymentAmountMismatchException()
        when (val outcome = toss.confirm(request.paymentKey, order.tossOrderId, order.total)) {
            is TossPayments.Outcome.Paid -> {
                val paid = outcome.payment
                if (paid.status != "DONE") {
                    // 가상계좌처럼 입금을 기다리는 결제는 받지 않는다. 바로 취소하고 거절로 끝낸다.
                    toss.cancel(request.paymentKey, "지원하지 않는 결제수단")
                    attempts.reject(paymentId, paid.status)
                    throw PaymentRejectedException(paid.status, "지원하지 않는 결제수단입니다. 다른 결제수단으로 다시 결제해 주세요.")
                }
                val now = Instant.now(clock)
                paymentRepository.findByIdOrNull(paymentId)!!.approve(
                    method = paid.method ?: "기타",
                    approvedAt = if (paid.approvedAt != null) paid.approvedAt.toInstant() else now,
                    receiptUrl = paid.receipt?.url,
                )
                order.markPaid(now)
                return complete(userId, idempotencyKey, order)
            }
            is TossPayments.Outcome.Rejected -> {
                attempts.reject(paymentId, outcome.code)
                throw PaymentRejectedException(outcome.code, outcome.message)
            }
            TossPayments.Outcome.Unknown -> {
                log.error("결제 승인 결과를 모른다: order={}, payment={}", order.id, paymentId)
                throw PaymentResultUnknownException()
            }
        }
    }

    private fun complete(userId: UUID, idempotencyKey: UUID, order: Order): OrderResponse {
        idempotencyRecords.complete(userId, idempotencyKey, order.id)
        return responses.toResponse(order)
    }

    /** PAID 주문에는 승인된(DONE) 결제가 늘 있다. */
    private fun paidWith(order: Order): String = paymentRepository.findOrderPayment(order.id)!!.paymentKey

    private fun requirePayable(order: Order, now: Instant) {
        if (!order.isPayable(now)) throw OrderNotPayableException(order.status, expired = order.status == OrderStatus.PENDING_PAYMENT)
    }

    companion object {
        private const val ORDER_NAME_MAX = 100

        /** 첫 상품명과 "외 N건". 토스 규칙대로 100자까지다. */
        internal fun orderName(firstName: String, lineCount: Int): String {
            val name = firstName + if (lineCount > 1) " 외 ${lineCount - 1}건" else ""
            return name.truncate(ORDER_NAME_MAX)
        }
    }
}
