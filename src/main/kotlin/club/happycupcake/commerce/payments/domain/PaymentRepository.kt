package club.happycupcake.commerce.payments.domain

import club.happycupcake.commerce.common.jpa.Keyset
import java.time.Instant
import java.util.UUID
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface PaymentRepository : JpaRepository<Payment, UUID> {

    fun findByPaymentKey(paymentKey: String): Payment?

    fun findAllByOrderIdAndStatus(orderId: UUID, status: PaymentStatus): List<Payment>

    /** 결제의 주문 id. 엔티티를 읽지 않으므로 영속성 컨텍스트에 결제가 남지 않는다. */
    @Query("select p.orderId from Payment p where p.id = :id")
    fun findOrderIdById(id: UUID): UUID?

    /**
     * 결과를 모른 채 마지막 시도가 [before]보다 오래된 승인 시도. 정리 작업이 (afterAt, afterId) 다음부터 (시도 시각, id) 순서로 하나씩 처리한다.
     */
    @Query(
        """
        select new club.happycupcake.commerce.common.jpa.Keyset(p.attemptedAt, p.id) from Payment p
        where p.status = 'CONFIRMING' and p.attemptedAt < :before
          and (p.attemptedAt > :afterAt or (p.attemptedAt = :afterAt and p.id > :afterId))
        order by p.attemptedAt, p.id
        """,
    )
    fun findStaleConfirming(before: Instant, afterAt: Instant, afterId: UUID, pageable: Pageable): List<Keyset>

    /** 환불됐는지 모르거나 아직 환불하지 못한 결제([Payment.awaitsRefund]). 정리 작업이 [afterId] 다음부터 id 순서로 다시 시도한다. */
    @Query(
        """
        select p.id from Payment p
        where (p.status = 'REFUNDING' or (p.status = 'DONE' and p.refundRequired = true)) and p.id > :afterId
        order by p.id
        """,
    )
    fun findAwaitingRefundIds(afterId: UUID, pageable: Pageable): List<UUID>

    /**
     * 주문의 승인된 결제. 첫째가 주문의 결제다. 환불하지 않은 것, 주문에 쓰인 것(환불할 결제가 아닌 것), 먼저 승인된 것, id 순이다.
     * 승인된 결제는 보통 하나지만 결과를 모르던 승인이 뒤늦게 확인되면 둘일 수 있다. 환불한 뒤에도 결제 정보로 보여 준다.
     */
    @Query(
        """
        select p from Payment p where p.orderId = :orderId and p.approvedAt is not null
        order by case when p.status = 'CANCELLED' then 1 else 0 end, p.refundRequired, p.approvedAt, p.id
        """,
    )
    fun findApprovedByOrderId(orderId: UUID): List<Payment>
}

/** 주문의 결제([PaymentRepository.findApprovedByOrderId]의 첫째). 승인된 결제가 없으면 null이다. */
fun PaymentRepository.findOrderPayment(orderId: UUID): Payment? = findApprovedByOrderId(orderId).firstOrNull()
