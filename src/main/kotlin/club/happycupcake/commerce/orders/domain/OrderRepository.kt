package club.happycupcake.commerce.orders.domain

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock

/** 주문은 항상 사용자 id와 함께 찾는다. 남의 주문은 찾지 못하므로 404가 된다. */
interface OrderRepository : JpaRepository<Order, Long> {

    fun findByIdAndUserId(id: Long, userId: Long): Order?

    fun findAllByUserId(userId: Long, pageable: Pageable): Page<Order>

    /** `SELECT ... FOR UPDATE`. 같은 주문의 결제, 취소, 만료가 하나씩 처리된다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateByIdAndUserId(id: Long, userId: Long): Order?
}
