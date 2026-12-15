package club.happycupcake.commerce.payments.domain

import java.time.Instant
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface PaymentRepository : JpaRepository<Payment, Long> {

    fun findByPaymentKey(paymentKey: String): Payment?

    fun findAllByOrderIdAndStatus(orderId: Long, status: PaymentStatus): List<Payment>

    /** 결과를 모른 채 [before]보다 오래 남은 승인 시도. 정리 작업이 하나씩 처리한다. */
    @Query("select p.id from Payment p where p.status = 'CONFIRMING' and p.createdAt < :before order by p.createdAt")
    fun findStaleConfirmingIds(before: Instant, pageable: Pageable): List<Long>

    /** 주문의 승인된 결제. 승인은 주문마다 하나뿐이다. 환불한 뒤에도 결제 정보로 보여 준다. */
    fun findFirstByOrderIdAndApprovedAtIsNotNull(orderId: Long): Payment?
}
