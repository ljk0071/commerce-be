package club.happycupcake.commerce.orders.domain

import club.happycupcake.commerce.common.jpa.Keyset
import jakarta.persistence.LockModeType
import java.time.Instant
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

/** 주문은 항상 사용자 id와 함께 찾는다. 남의 주문은 찾지 못하므로 404가 된다. */
interface OrderRepository : JpaRepository<Order, Long> {

    fun findByIdAndUserId(id: Long, userId: Long): Order?

    fun findAllByUserId(userId: Long, pageable: Pageable): Page<Order>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateById(id: Long): Order?

    /** 기한이 지난 결제 대기 주문. 만료 작업이 (afterAt, afterId) 다음부터 (결제 기한, id) 순서로 하나씩 처리한다. */
    @Query(
        """
        select new club.happycupcake.commerce.common.jpa.Keyset(o.paymentDueAt, o.id) from CustomerOrder o
        where o.status = 'PENDING_PAYMENT' and o.paymentDueAt <= :now
          and (o.paymentDueAt > :afterAt or (o.paymentDueAt = :afterAt and o.id > :afterId))
        order by o.paymentDueAt, o.id
        """,
    )
    fun findOverdue(now: Instant, afterAt: Instant, afterId: Long, pageable: Pageable): List<Keyset>

    @Query("select o.id from CustomerOrder o where o.userId = :userId and o.status = 'PENDING_PAYMENT' and o.paymentDueAt <= :now")
    fun findOverdueIdsByUserId(userId: Long, now: Instant): List<Long>

    /** `SELECT ... FOR UPDATE`. 같은 주문의 결제, 취소, 만료가 하나씩 처리된다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateByIdAndUserId(id: Long, userId: Long): Order?
}
