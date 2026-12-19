package club.happycupcake.commerce.payments.service

import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import java.time.Clock
import java.time.Instant
import java.util.UUID
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 승인 시도 기록. 토스를 부르기 전과 후에 따로 커밋해, 서버가 도중에 멈춰도 어떤 paymentKey를 승인하려 했고 어떻게 끝났는지 남는다. */
@Component
class PaymentAttempts(private val paymentRepository: PaymentRepository, private val clock: Clock) {

    /**
     * CONFIRMING으로 적는다. 부르는 쪽이 토스를 부르기 전에 커밋한다. 같은 paymentKey로 다시 시도하면 그 행을 다시 CONFIRMING으로 쓰고 시도 시각을 지금으로 바꾼다.
     * @return 결제 id. paymentKey가 다른 주문의 것이면 null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun begin(orderId: UUID, paymentKey: String, tossOrderId: String, amount: Long): UUID? {
        val now = Instant.now(clock)
        val existing = paymentRepository.findByPaymentKey(paymentKey)
        if (existing != null) {
            // tossOrderId와 금액은 주문에서 오므로 주문이 같으면 같다.
            if (existing.orderId != orderId) return null
            existing.retry(now)
            return existing.id
        }
        return paymentRepository.save(Payment(orderId = orderId, paymentKey = paymentKey, tossOrderId = tossOrderId, amount = amount, attemptedAt = now)).id
    }

    /** 토스가 거절했다. */
    @Transactional
    fun reject(paymentId: UUID, code: String) {
        paymentRepository.findById(paymentId).ifPresent { it.reject(code) }
    }
}
