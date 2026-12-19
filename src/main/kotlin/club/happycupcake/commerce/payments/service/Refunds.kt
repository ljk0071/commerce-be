package club.happycupcake.commerce.payments.service

import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.service.OrderCanceller
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.PaymentStatus
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.payments.toss.TossPayments.Cancellation
import java.time.Clock
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 승인된 결제를 토스로 전액 환불하고 결과를 적는다(BACKEND_GUIDE "결제한 주문 취소와 환불"). 사용자 취소와 정리 작업이 함께 쓴다.
 * 주문을 맡은([club.happycupcake.commerce.orders.service.OrderLeases]) 채로 트랜잭션 밖에서 부른다.
 */
@Component
class Refunds(
    private val orderRepository: OrderRepository,
    private val paymentRepository: PaymentRepository,
    private val canceller: OrderCanceller,
    private val toss: TossPayments,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val transaction = TransactionTemplate(transactionManager)

    /**
     * [payment]는 [Payment.awaitsRefund]인 결제다. 주문을 취소하려던 환불(REFUNDING)이면 환불과 주문 취소, 재고 반환을 한 트랜잭션에 적는다.
     * 토스가 거절하면 주문은 결제 완료 그대로다. 결과를 모르면 아무것도 바꾸지 않아 정리 작업이 다시 시도한다. 전액 취소라서 여러 번 요청해도 두 번
     * 환불되지 않는다([TossPayments.cancel]).
     */
    fun refund(payment: Payment): Cancellation {
        val cancelsOrder = payment.status == PaymentStatus.REFUNDING
        val cancellation = toss.cancel(payment.paymentKey, if (cancelsOrder) "구매자 요청 취소" else "이미 처리된 주문의 결제")
        when (cancellation) {
            Cancellation.CANCELLED ->
                transaction.executeWithoutResult {
                    val order = orderRepository.findForUpdateById(payment.orderId)!!
                    paymentRepository.findByIdOrNull(payment.id)!!.refund()
                    if (cancelsOrder) canceller.cancelAndRelease(order, Instant.now(clock))
                    log.info("결제를 환불했다: order={}, payment={}, 주문 취소={}", order.id, payment.id, cancelsOrder)
                }
            Cancellation.REJECTED -> {
                if (cancelsOrder) transaction.executeWithoutResult { paymentRepository.findByIdOrNull(payment.id)!!.refuseRefund() }
                log.error("토스가 환불을 거절했다: order={}, payment={}, 주문 취소={}", payment.orderId, payment.id, cancelsOrder)
            }
            Cancellation.UNKNOWN -> log.error("환불 결과를 모른다. 정리 작업이 다시 시도한다: order={}, payment={}", payment.orderId, payment.id)
        }
        return cancellation
    }
}
