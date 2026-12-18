package club.happycupcake.commerce.payments.service

import club.happycupcake.commerce.orders.domain.Order
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentStatus
import club.happycupcake.commerce.payments.toss.TossPayments
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 결과를 모르는 승인 시도(CONFIRMING)를 토스에 조회해 적는다(BACKEND_GUIDE "타임아웃과 응답을 못 받은 승인").
 * 결제 기한 만료, 결과를 모르는 승인 정리, 결제 대기 주문 취소가 함께 쓴다. 주문을 잠근 트랜잭션 안에서 부른다.
 */
@Component
class UnknownApprovals(private val toss: TossPayments) {

    private val log = LoggerFactory.getLogger(javaClass)

    enum class Settled { PAID, REJECTED, UNKNOWN }

    /**
     * [payment]를 조회한다. 승인됐으면 결제를 DONE으로 적고, 주문이 결제 대기면 PAID로 적는다. 승인되지 않았으면 REJECTED로 적는다.
     * 모르면 아무것도 바꾸지 않는다.
     */
    fun settle(order: Order, payment: Payment, now: Instant): Settled {
        check(payment.status == PaymentStatus.CONFIRMING) { "payment ${payment.id} in ${payment.status} is not confirming" }
        return when (val outcome = toss.lookUp(payment.paymentKey, payment.tossOrderId, payment.amount)) {
            is TossPayments.Outcome.Paid -> {
                val paid = outcome.payment
                payment.approve(paid.method ?: "기타", if (paid.approvedAt != null) paid.approvedAt.toInstant() else now, paid.receipt?.url)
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
    }
}
