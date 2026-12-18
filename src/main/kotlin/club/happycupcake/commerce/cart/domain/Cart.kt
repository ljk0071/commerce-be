package club.happycupcake.commerce.cart.domain

import club.happycupcake.commerce.common.jpa.JpaFieldSetter
import club.happycupcake.commerce.common.jpa.UnversionedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener

/**
 * 사용자의 장바구니. 사용자마다 한 행이고, 장바구니를 바꾸는 요청과 주문 생성이 이 행을 잠가 차례로 처리된다.
 * 항목은 [CartItem]이 [id]로 가리킨다. 변경 이력과 soft delete는 두지 않는다.
 */
@Entity
@Table(name = "carts")
@EntityListeners(AuditingEntityListener::class)
class Cart(userId: UUID) : UnversionedEntity() {

    @Column(name = "user_id", nullable = false, updatable = false)
    val userId: UUID = userId

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        @JpaFieldSetter protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        @JpaFieldSetter protected set
}
