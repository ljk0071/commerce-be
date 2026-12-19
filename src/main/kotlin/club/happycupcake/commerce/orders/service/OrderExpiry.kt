package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.common.jpa.Keyset
import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.PaymentStatus
import club.happycupcake.commerce.payments.service.Refunds
import club.happycupcake.commerce.payments.service.UnknownApprovals
import club.happycupcake.commerce.payments.service.UnknownApprovals.Settled
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 결제 기한 만료와 결과를 모르는 승인 정리(BACKEND_GUIDE "결제 기한 만료", "타임아웃과 응답을 못 받은 승인").
 * 주문마다 먼저 맡고([OrderLeases]), 그 뒤에 주문과 결제의 상태를 읽는다. 토스를 부르는 동안에는 트랜잭션을 열지 않는다.
 */
@Component
class OrderExpiry(
    private val orderRepository: OrderRepository,
    private val paymentRepository: PaymentRepository,
    private val canceller: OrderCanceller,
    private val approvals: UnknownApprovals,
    private val refunds: Refunds,
    private val leases: OrderLeases,
    private val properties: OrderProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val transaction = TransactionTemplate(transactionManager)

    private val batch = PageRequest.of(0, properties.expiryBatchSize)

    /** 다른 요청이 맡은 주문을 기다리는 시간. 만료 한 건은 이보다 빨리 끝난다. 그보다 오래 걸리면 다음에 다시 본다. */
    private val busyWait = Duration.ofSeconds(1)

    // 단계마다 다음 회차가 이어서 볼 위치. 결과를 모르는 주문이나 승인 시도는 다음 회차에도 그대로 남는다. 늘 처음부터 보면 그것들이 배치를
    // 채워 뒤의 것을 영영 처리하지 못한다. 배치가 다 차지 않으면 끝까지 본 것이므로 다음 회차는 처음부터 본다.
    private var overdueFrom = Keyset.START
    private var confirmingFrom = Keyset.START
    private var refundFrom = Keyset.START.id

    /**
     * 60초마다 기한이 지난 결제 대기 주문을 만료하고, 오래 남은 승인 시도를 정리하고, 끝내지 못한 환불을 마무리한다.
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
            paymentRepository.findAwaitingRefundIds(from.id, batch).map { Keyset(Instant.EPOCH, it) }
        }, ::finishRefund).id
    }

    /** [from] 다음의 한 배치를 건마다 따로 처리하고, 다음 회차가 이어서 볼 위치를 돌려준다. */
    private fun sweep(step: String, from: Keyset, find: (Keyset) -> List<Keyset>, handle: (UUID) -> Unit): Keyset {
        // 조회가 실패하면(DB 장애) 이번 회차를 멈춘다. 스케줄러가 기록하고 다음 회차에 같은 위치부터 다시 본다.
        val rows = find(from)
        for (row in rows) {
            try {
                handle(row.id)
            } catch (_: OrderBusyException) {
                log.info("{}: id={}의 주문을 다른 요청이 처리하고 있다. 다음 회차에 다시 본다", step, row.id)
            } catch (e: Exception) {
                log.error("{}: id={} 처리 실패. 다음 회차에 다시 본다", step, row.id, e)
            }
        }
        return if (rows.size < batch.pageSize) Keyset.START else rows.last()
    }

    /**
     * 조회, 결제, 취소 요청을 처리하기 전에 컨트롤러가 부른다. 사용자의 기한 지난 결제 대기 주문(또는 그 가운데 [orderId])을 만료한다.
     * 요청 트랜잭션이 열리기 전이어야 한다. 응답의 결제 대기 주문은 늘 기한 안이고, `allowedActions`의 `PAY`가 실제로 성공한다.
     * 다른 요청이 처리하고 있는 주문은 그 요청에 맡기고 넘어간다. 조회가 그 요청을 기다리다 늦어지거나 실패하지 않는다.
     */
    fun expireOverdue(userId: UUID, orderId: UUID? = null) {
        orderRepository.findOverdueIdsByUserId(userId, Instant.now(clock))
            .filter { orderId == null || it == orderId }
            .forEach {
                try {
                    expire(it)
                } catch (_: OrderBusyException) {
                    log.info("기한이 지난 주문을 다른 요청이 처리하고 있다: order={}", it)
                }
            }
    }

    /**
     * 주문 하나를 만료한다. 승인 중(CONFIRMING)인 결제가 있으면 먼저 토스에 조회한다. 승인됐으면 PAID로 적고, 모르면 다음 번으로 미룬다.
     * 그러지 않으면 돈은 나갔는데 주문은 취소된 상태가 생긴다. 취소 시각은 결제 기한이다.
     */
    fun expire(orderId: UUID) {
        orderRepository.findByIdOrNull(orderId) ?: return
        leases.hold(orderId, busyWait) {
            // 기다리는 사이 결제되거나 취소됐을 수 있으므로 맡은 뒤에 읽은 상태로 판단한다.
            val overdue = orderRepository.findByIdOrNull(orderId)!!.let { it.status == OrderStatus.PENDING_PAYMENT && !it.paymentDueAt.isAfter(Instant.now(clock)) }
            if (overdue && paymentRepository.findAllByOrderIdAndStatus(orderId, PaymentStatus.CONFIRMING).all { approvals.settle(it) == Settled.REJECTED }) {
                cancelUnpaid(orderId)
            }
        }
    }

    private fun cancelUnpaid(orderId: UUID) {
        transaction.executeWithoutResult {
            val order = orderRepository.findForUpdateById(orderId)!!
            // 토스 조회가 맡은 시간보다 길어진 사이 다른 요청이 결제했으면 취소하지 않는다.
            if (order.status == OrderStatus.PENDING_PAYMENT) {
                canceller.cancelAndRelease(order, order.paymentDueAt)
                log.info("결제 기한이 지난 주문을 취소했다: order={}", orderId)
            }
        }
    }

    /** 결과를 모른 채 오래 남은 승인 시도 하나를 토스에 조회해 마무리한다. 주문이 이미 취소되었거나 다른 결제로 끝났는데 승인됐으면 환불한다. */
    fun settle(paymentId: UUID) {
        val orderId = paymentRepository.findOrderIdById(paymentId) ?: return
        leases.hold(orderId, busyWait) {
            // 주문과 결제는 지우지 않으므로 결제가 있으면 둘 다 있다.
            val payment = paymentRepository.findByIdOrNull(paymentId)!!
            // 기다리는 사이 승인이 끝났거나, 같은 paymentKey로 다시 시도해 막 시작한 승인이면 건드리지 않는다.
            if (payment.status == PaymentStatus.CONFIRMING && payment.attemptedAt.isBefore(Instant.now(clock).minus(properties.confirmingGrace))) {
                approvals.settle(payment)
                refundIfAwaited(paymentId)
            }
        }
    }

    /**
     * 환불됐는지 모르거나 아직 환불하지 못한 결제를 다시 환불한다. 주문을 취소하려던 환불이면 주문 취소와 재고 반환까지 끝낸다([Refunds.refund]).
     */
    fun finishRefund(paymentId: UUID) {
        val orderId = paymentRepository.findOrderIdById(paymentId) ?: return
        leases.hold(orderId, busyWait) { refundIfAwaited(paymentId) }
    }

    private fun refundIfAwaited(paymentId: UUID) {
        val payment = paymentRepository.findByIdOrNull(paymentId)!!
        if (payment.awaitsRefund) refunds.refund(payment)
    }
}
