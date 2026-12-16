package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.orders.domain.Order
import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.PaymentStatus
import club.happycupcake.commerce.payments.toss.TossPayments
import java.time.Clock
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

/**
 * 결제 기한 만료와 결과를 모르는 승인 정리(BACKEND_GUIDE "결제 기한 만료", "타임아웃과 응답을 못 받은 승인").
 * 주문마다 트랜잭션 하나(`REQUIRES_NEW`)에서 주문 행을 잠그고 상태를 다시 확인한다. 부르는 쪽 요청이 실패해도 만료는 남는다.
 */
@Component
class OrderExpiry(
    private val orderRepository: OrderRepository,
    private val paymentRepository: PaymentRepository,
    private val canceller: OrderCanceller,
    private val toss: TossPayments,
    private val properties: OrderProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val eachInOwnTransaction =
        TransactionTemplate(transactionManager).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }

    /** 60초마다 기한이 지난 결제 대기 주문을 만료하고, 오래 남은 승인 시도를 정리한다. */
    @Scheduled(fixedDelayString = "\${commerce.orders.expiry-delay:60s}")
    fun run() {
        val now = Instant.now(clock)
        orderRepository.findOverdueIds(now, BATCH).forEach(::expire)
        paymentRepository.findStaleConfirmingIds(now.minus(properties.confirmingGrace), BATCH).forEach(::settle)
    }

    /**
     * 조회, 결제, 취소 요청이 응답하기 전에 부른다. 사용자의 기한 지난 결제 대기 주문(또는 그 가운데 [orderId])을 만료한다.
     * 응답의 결제 대기 주문은 늘 기한 안이고, `allowedActions`의 `PAY`가 실제로 성공한다.
     */
    fun expireOverdue(userId: Long, orderId: Long? = null) {
        orderRepository.findOverdueIdsByUserId(userId, Instant.now(clock))
            .filter { orderId == null || it == orderId }
            .forEach(::expire)
    }

    /**
     * 주문 하나를 만료한다. 승인 중(CONFIRMING)인 결제가 있으면 먼저 토스에 조회한다. 승인됐으면 PAID로 적고, 모르면 다음 번으로 미룬다.
     * 그러지 않으면 돈은 나갔는데 주문은 취소된 상태가 생긴다. 취소 시각은 결제 기한이다.
     */
    fun expire(orderId: Long) {
        eachInOwnTransaction.executeWithoutResult {
            val order = orderRepository.findForUpdateById(orderId) ?: return@executeWithoutResult
            val now = Instant.now(clock)
            if (order.status != OrderStatus.PENDING_PAYMENT || order.paymentDueAt.isAfter(now)) return@executeWithoutResult
            for (payment in paymentRepository.findAllByOrderIdAndStatus(orderId, PaymentStatus.CONFIRMING)) {
                when (settle(order, payment, now)) {
                    Settled.PAID, Settled.UNKNOWN -> return@executeWithoutResult
                    Settled.REJECTED -> Unit
                }
            }
            canceller.cancelAndRelease(order, order.paymentDueAt)
            log.info("결제 기한이 지난 주문을 취소했다: order={}", orderId)
        }
    }

    /** 결과를 모른 채 남은 승인 시도 하나를 토스에 조회해 마무리한다. */
    fun settle(paymentId: Long) {
        eachInOwnTransaction.executeWithoutResult {
            val orderId = paymentRepository.findById(paymentId).map { it.orderId }.orElse(null) ?: return@executeWithoutResult
            val order = orderRepository.findForUpdateById(orderId) ?: return@executeWithoutResult
            // 주문을 잠근 뒤 다시 읽는다. 그 사이 진행 중이던 승인이 끝났을 수 있다.
            val payment = paymentRepository.findById(paymentId).orElseThrow()
            if (payment.status != PaymentStatus.CONFIRMING) return@executeWithoutResult
            val wasPending = order.status == OrderStatus.PENDING_PAYMENT
            if (settle(order, payment, Instant.now(clock)) == Settled.PAID && !wasPending) {
                // 주문이 이미 취소되었거나 다른 결제로 끝난 뒤에 승인된 결제다. 돈만 빠져나가지 않게 바로 환불한다.
                if (toss.cancel(payment.paymentKey, "이미 처리된 주문의 결제")) {
                    payment.refund()
                    log.warn("이미 처리된 주문의 승인된 결제를 환불했다: order={}, payment={}", orderId, paymentId)
                } else {
                    log.error("이미 처리된 주문의 승인된 결제를 환불하지 못했다: order={}, payment={}", orderId, paymentId)
                }
            }
        }
    }

    private enum class Settled { PAID, REJECTED, UNKNOWN }

    private fun settle(order: Order, payment: Payment, now: Instant): Settled =
        when (val outcome = toss.lookUp(payment.paymentKey, payment.tossOrderId, payment.amount)) {
            is TossPayments.Outcome.Paid -> {
                payment.approve(outcome.payment.method ?: "기타", outcome.payment.approvedAt?.toInstant() ?: now, outcome.payment.receipt?.url)
                if (order.status == OrderStatus.PENDING_PAYMENT) order.markPaid(now)
                log.info("결과를 모르던 승인이 승인된 것을 확인했다: order={}, payment={}", order.id, payment.id)
                Settled.PAID
            }
            is TossPayments.Outcome.Rejected -> {
                payment.reject(outcome.code)
                Settled.REJECTED
            }
            TossPayments.Outcome.Unknown -> Settled.UNKNOWN
        }

    private companion object {
        val BATCH: PageRequest = PageRequest.of(0, 100)
    }
}
