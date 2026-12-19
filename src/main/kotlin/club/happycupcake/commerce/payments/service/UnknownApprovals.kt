package club.happycupcake.commerce.payments.service

import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.PaymentStatus
import club.happycupcake.commerce.payments.toss.TossPayments
import java.time.Clock
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 결과를 모르는 승인 시도(CONFIRMING)를 토스에 조회해 적는다(BACKEND_GUIDE "타임아웃과 응답을 못 받은 승인").
 * 결제 기한 만료, 결과를 모르는 승인 정리, 결제 대기 주문 취소가 함께 쓴다.
 * 주문을 맡은([club.happycupcake.commerce.orders.service.OrderLeases]) 채로 트랜잭션 밖에서 부른다.
 */
@Component
class UnknownApprovals(
    private val orderRepository: OrderRepository,
    private val paymentRepository: PaymentRepository,
    private val toss: TossPayments,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val transaction = TransactionTemplate(transactionManager)

    enum class Settled { PAID, REJECTED, UNKNOWN }

    /**
     * [payment]를 조회한다. 승인됐으면 결제를 DONE으로 적고, 주문이 결제 대기면 PAID로, 아니면 환불할 결제로 적는다. 승인되지 않았으면 REJECTED로
     * 적는다. 모르면 아무것도 바꾸지 않는다. 조회하는 사이 다른 요청이 그 결제를 끝냈어도 모르는 것으로 본다.
     */
    fun settle(payment: Payment): Settled {
        check(payment.status == PaymentStatus.CONFIRMING) { "payment ${payment.id} in ${payment.status} is not confirming" }
        val outcome = toss.lookUp(payment.paymentKey, payment.tossOrderId, payment.amount)
        if (outcome == TossPayments.Outcome.Unknown) return Settled.UNKNOWN
        return transaction.execute {
            val order = orderRepository.findForUpdateById(payment.orderId)!!
            val current = paymentRepository.findByIdOrNull(payment.id)!!
            when {
                current.status != PaymentStatus.CONFIRMING -> Settled.UNKNOWN
                outcome is TossPayments.Outcome.Paid -> {
                    val paid = outcome.payment
                    val now = Instant.now(clock)
                    current.approve(paid.method ?: "기타", if (paid.approvedAt != null) paid.approvedAt.toInstant() else now, paid.receipt?.url)
                    if (order.status == OrderStatus.PENDING_PAYMENT) order.markPaid(now) else current.requireRefund()
                    log.info("결과를 모르던 승인이 승인된 것을 확인했다: order={}, payment={}", order.id, current.id)
                    Settled.PAID
                }
                else -> {
                    current.reject((outcome as TossPayments.Outcome.Rejected).code)
                    Settled.REJECTED
                }
            }
        }
    }
}
