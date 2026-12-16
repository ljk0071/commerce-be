package club.happycupcake.commerce.payments.service

import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import java.time.Clock
import java.time.Instant
import java.util.UUID
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 승인 시도 기록. 부르는 쪽 트랜잭션과 따로 커밋한다(`REQUIRES_NEW`). 승인 트랜잭션이 롤백해도 어떤 paymentKey를 승인하려 했고
 * 어떻게 끝났는지는 남는다.
 */
@Component
class PaymentAttempts(private val paymentRepository: PaymentRepository, private val clock: Clock) {

    /**
     * 토스를 부르기 전에 CONFIRMING으로 커밋한다. 같은 paymentKey로 다시 시도하면 그 행을 다시 CONFIRMING으로 쓰고 시도 시각을 지금으로 바꾼다.
     * @return 결제 id. paymentKey가 다른 주문의 것이면 null
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun begin(orderId: UUID, paymentKey: String, tossOrderId: String, amount: Long): UUID? {
        val now = Instant.now(clock)
        val existing = paymentRepository.findByPaymentKey(paymentKey)
        if (existing != null) {
            if (existing.orderId != orderId || existing.tossOrderId != tossOrderId || existing.amount != amount) return null
            existing.retry(now)
            return existing.id
        }
        return paymentRepository.save(Payment(orderId = orderId, paymentKey = paymentKey, tossOrderId = tossOrderId, amount = amount, attemptedAt = now)).id
    }

    /** 토스가 거절했다. 승인 트랜잭션은 롤백하므로 따로 커밋한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun reject(paymentId: UUID, code: String) {
        paymentRepository.findById(paymentId).ifPresent { it.reject(code) }
    }
}
