package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.common.jpa.Keyset
import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.PaymentStatus
import club.happycupcake.commerce.payments.service.UnknownApprovals
import club.happycupcake.commerce.payments.service.UnknownApprovals.Settled
import club.happycupcake.commerce.payments.toss.TossPayments
import java.time.Clock
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

/**
 * 결제 기한 만료와 결과를 모르는 승인 정리(BACKEND_GUIDE "결제 기한 만료", "타임아웃과 응답을 못 받은 승인").
 * 주문마다 트랜잭션 하나(`REQUIRES_NEW`)에서 주문 행을 먼저 잠그고, 그 뒤에 주문과 결제의 상태를 읽어 다시 확인한다.
 * 요청 트랜잭션 안에서 부르지 않는다. 그러면 토스를 조회하는 동안 커넥션을 둘 쥔다.
 */
@Component
class OrderExpiry(
    private val orderRepository: OrderRepository,
    private val paymentRepository: PaymentRepository,
    private val canceller: OrderCanceller,
    private val approvals: UnknownApprovals,
    private val toss: TossPayments,
    private val properties: OrderProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val eachInOwnTransaction =
        TransactionTemplate(transactionManager).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }

    private val batch = PageRequest.of(0, properties.expiryBatchSize)

    // 단계마다 다음 회차가 이어서 볼 위치. 결과를 모르는 주문이나 승인 시도는 다음 회차에도 그대로 남는다. 늘 처음부터 보면 그것들이 배치를
    // 채워 뒤의 것을 영영 처리하지 못한다. 배치가 다 차지 않으면 끝까지 본 것이므로 다음 회차는 처음부터 본다.
    private var overdueFrom = Keyset.START
    private var confirmingFrom = Keyset.START
    private var refundFrom = Keyset.START.id

    /**
     * 60초마다 기한이 지난 결제 대기 주문을 만료하고, 오래 남은 승인 시도를 정리하고, 환불하지 못한 결제를 다시 환불한다.
     * 한 건이 실패해도 기록하고 다음 건과 다음 단계로 넘어간다. 실패한 건은 다음에 다시 돌아온다.
     */
    @Synchronized
    @Scheduled(fixedDelayString = "\${commerce.orders.expiry-delay:60s}")
    fun run() {
        val now = Instant.now(clock)
        overdueFrom = sweep("결제 기한 만료", overdueFrom, { orderRepository.findOverdue(now, it.at, it.id, batch) }, ::expire)
        val staleBefore = now.minus(properties.confirmingGrace)
        confirmingFrom = sweep("승인 정리", confirmingFrom, { paymentRepository.findStaleConfirming(staleBefore, it.at, it.id, batch) }, ::settle)
        refundFrom = sweep("환불 재시도", Keyset(Instant.EPOCH, refundFrom), { from ->
            paymentRepository.findRefundRequiredIds(from.id, batch).map { Keyset(Instant.EPOCH, it) }
        }, ::refundUnused).id
    }

    /** [from] 다음의 한 배치를 건마다 따로 처리하고, 다음 회차가 이어서 볼 위치를 돌려준다. */
    private fun sweep(step: String, from: Keyset, find: (Keyset) -> List<Keyset>, handle: (UUID) -> Unit): Keyset {
        val rows =
            try {
                find(from)
            } catch (e: Exception) {
                log.error("{}: 대상을 찾지 못했다", step, e)
                return from
            }
        for (row in rows) {
            try {
                handle(row.id)
            } catch (e: Exception) {
                log.error("{}: id={} 처리 실패. 다음 회차에 다시 본다", step, row.id, e)
            }
        }
        return if (rows.size < batch.pageSize) Keyset.START else rows.last()
    }

    /**
     * 조회, 결제, 취소 요청을 처리하기 전에 컨트롤러가 부른다. 사용자의 기한 지난 결제 대기 주문(또는 그 가운데 [orderId])을 만료한다.
     * 요청 트랜잭션이 열리기 전이어야 한다. 응답의 결제 대기 주문은 늘 기한 안이고, `allowedActions`의 `PAY`가 실제로 성공한다.
     */
    fun expireOverdue(userId: UUID, orderId: UUID? = null) {
        orderRepository.findOverdueIdsByUserId(userId, Instant.now(clock))
            .filter { orderId == null || it == orderId }
            .forEach(::expire)
    }

    /**
     * 주문 하나를 만료한다. 승인 중(CONFIRMING)인 결제가 있으면 먼저 토스에 조회한다. 승인됐으면 PAID로 적고, 모르면 다음 번으로 미룬다.
     * 그러지 않으면 돈은 나갔는데 주문은 취소된 상태가 생긴다. 취소 시각은 결제 기한이다.
     */
    fun expire(orderId: UUID) {
        eachInOwnTransaction.executeWithoutResult {
            val order = orderRepository.findForUpdateById(orderId) ?: return@executeWithoutResult
            val now = Instant.now(clock)
            if (order.status != OrderStatus.PENDING_PAYMENT || order.paymentDueAt.isAfter(now)) return@executeWithoutResult
            for (payment in paymentRepository.findAllByOrderIdAndStatus(orderId, PaymentStatus.CONFIRMING)) {
                when (approvals.settle(order, payment, now)) {
                    Settled.PAID, Settled.UNKNOWN -> return@executeWithoutResult
                    Settled.REJECTED -> Unit
                }
            }
            canceller.cancelAndRelease(order, order.paymentDueAt)
            log.info("결제 기한이 지난 주문을 취소했다: order={}", orderId)
        }
    }

    /**
     * 결과를 모른 채 오래 남은 승인 시도 하나를 토스에 조회해 마무리한다. 주문이 이미 취소되었거나 다른 결제로 끝났는데 승인됐으면 환불한다.
     *
     * 주문을 잠그기 전에는 결제 엔티티를 읽지 않는다. 먼저 읽어 두면 잠금을 기다리는 사이 승인 요청이 그 결제를 DONE으로 커밋해도, 잠근 뒤
     * 영속성 컨텍스트의 낡은 엔티티(CONFIRMING)가 돌아와 실제로 결제된 주문의 돈을 환불한다.
     */
    fun settle(paymentId: UUID) {
        eachInOwnTransaction.executeWithoutResult {
            val orderId = paymentRepository.findOrderIdById(paymentId) ?: return@executeWithoutResult
            val order = orderRepository.findForUpdateById(orderId) ?: return@executeWithoutResult
            val payment = paymentRepository.findById(paymentId).orElse(null) ?: return@executeWithoutResult
            val now = Instant.now(clock)
            // 잠금을 기다리는 사이 승인이 끝났거나, 같은 paymentKey로 다시 시도해 막 시작한 승인이면 건드리지 않는다.
            if (payment.status != PaymentStatus.CONFIRMING || !payment.attemptedAt.isBefore(now.minus(properties.confirmingGrace))) {
                return@executeWithoutResult
            }
            val wasPending = order.status == OrderStatus.PENDING_PAYMENT
            if (approvals.settle(order, payment, now) == Settled.PAID && !wasPending) {
                payment.requireRefund()
                refund(payment)
            }
        }
    }

    /** 주문에 쓰이지 않았는데 승인된 결제를 다시 환불한다. 토스 멱등 키가 결제마다 같으므로 두 번 환불되지 않는다. */
    fun refundUnused(paymentId: UUID) {
        eachInOwnTransaction.executeWithoutResult {
            val orderId = paymentRepository.findOrderIdById(paymentId) ?: return@executeWithoutResult
            orderRepository.findForUpdateById(orderId) ?: return@executeWithoutResult
            val payment = paymentRepository.findById(paymentId).orElse(null) ?: return@executeWithoutResult
            if (payment.status != PaymentStatus.DONE || !payment.refundRequired) return@executeWithoutResult
            refund(payment)
        }
    }

    private fun refund(payment: Payment) {
        if (toss.cancel(payment.paymentKey, UNUSED_REFUND_REASON)) {
            payment.refund()
            log.warn("주문에 쓰이지 않은 승인된 결제를 환불했다: order={}, payment={}", payment.orderId, payment.id)
        } else {
            log.error("주문에 쓰이지 않은 승인된 결제를 환불하지 못했다. 다음 회차에 다시 시도한다: order={}, payment={}", payment.orderId, payment.id)
        }
    }

    private companion object {
        const val UNUSED_REFUND_REASON = "이미 처리된 주문의 결제"
    }
}
