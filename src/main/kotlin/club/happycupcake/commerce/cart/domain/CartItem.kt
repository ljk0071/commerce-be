package club.happycupcake.commerce.cart.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener

/** 장바구니 항목. [id] 순서가 담은 순서다. 수량은 재고를 잡지 않는다. */
@Entity
@Table(name = "cart_items")
@EntityListeners(AuditingEntityListener::class)
class CartItem(cartId: Long, productId: Long, quantity: Int) {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    var id: Long? = null
        protected set

    @Column(name = "cart_id", nullable = false, updatable = false)
    val cartId: Long = cartId

    @Column(name = "product_id", nullable = false, updatable = false)
    val productId: Long = productId

    @Column(name = "quantity", nullable = false)
    var quantity: Int = quantity
        protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    init {
        require(quantity >= 1) { "quantity must be at least 1" }
    }

    /** 수량을 더하지 않고 지정한다. */
    fun changeQuantity(quantity: Int) {
        require(quantity >= 1) { "quantity must be at least 1" }
        this.quantity = quantity
    }
}
