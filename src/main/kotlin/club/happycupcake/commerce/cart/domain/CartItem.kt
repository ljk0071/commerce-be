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
 * 장바구니 항목. [id] 순서가 담은 순서다. id는 UUIDv7이라 만든 밀리초가 앞에 있고, 같은 밀리초면 생성기가 1씩 올린다.
 * 항목은 장바구니 행을 잠근 채 하나씩 만들어지므로 같은 서버에서는 나중에 담은 항목의 id가 더 크다. 서버가 여러 대면 시계 차이만큼 순서가
 * 바뀔 수 있다(`created_at`도 같은 시계라 마찬가지다). 수량은 재고를 잡지 않는다.
 */
@Entity
@Table(name = "cart_items")
@EntityListeners(AuditingEntityListener::class)
class CartItem(cartId: UUID, productId: UUID, quantity: Int) : UnversionedEntity() {

    @Column(name = "cart_id", nullable = false, updatable = false)
    val cartId: UUID = cartId

    @Column(name = "product_id", nullable = false, updatable = false)
    val productId: UUID = productId

    @Column(name = "quantity", nullable = false)
    var quantity: Int = quantity
        protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        @JpaFieldSetter protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        @JpaFieldSetter protected set

    init {
        require(quantity >= 1) { "quantity must be at least 1" }
    }

    /** 수량을 더하지 않고 지정한다. */
    fun changeQuantity(quantity: Int) {
        require(quantity >= 1) { "quantity must be at least 1" }
        this.quantity = quantity
    }
}
