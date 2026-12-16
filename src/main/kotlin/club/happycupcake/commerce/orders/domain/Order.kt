package club.happycupcake.commerce.orders.domain

import club.happycupcake.commerce.common.jpa.BaseEntity
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.JoinColumn
import jakarta.persistence.OrderColumn
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID
import org.hibernate.envers.Audited
import org.hibernate.envers.NotAudited

/**
 * 주문. 금액은 원 단위 정수이고 만들 때 정해져 바뀌지 않는다. 상태는 [OrderStatus]의 전이만 따른다.
 * 엔티티 이름이 `CustomerOrder`인 것은 JPQL에서 `Order`가 예약어이기 때문이다. 테이블은 `orders`다.
 */
@Entity(name = "CustomerOrder")
@Table(name = "orders")
@Audited
class Order(
    userId: UUID,
    orderNumber: String,
    tossOrderId: String,
    lines: List<OrderLine>,
    shippingFee: Long,
    address: OrderAddress,
    paymentDueAt: Instant,
) : BaseEntity() {

    init {
        require(lines.isNotEmpty()) { "an order needs at least one line" }
        require(shippingFee >= 0) { "shippingFee must not be negative" }
    }

    @Column(name = "user_id", nullable = false, updatable = false)
    val userId: UUID = userId

    /** 사람이 읽는 주문번호. 예 `20261124-000123`. 주문마다 한 번 만들고 바꾸지 않는다. 만드는 방법은 `OrderService`에 있다. */
    @Column(name = "order_number", nullable = false, updatable = false, length = 30)
    val orderNumber: String = orderNumber

    /** 토스에 넘기는 주문 id. 주문마다 한 번 만들고 바꾸지 않는다. */
    @Column(name = "toss_order_id", nullable = false, updatable = false, length = 64)
    val tossOrderId: String = tossOrderId

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    var status: OrderStatus = OrderStatus.PENDING_PAYMENT
        protected set

    /** 장바구니에 담은 순서다. 만든 뒤 바뀌지 않으므로 변경 이력에 남기지 않는다. */
    @NotAudited
    @ElementCollection
    @CollectionTable(name = "order_lines", joinColumns = [JoinColumn(name = "order_id")])
    @OrderColumn(name = "position")
    val lines: MutableList<OrderLine> = lines.toMutableList()

    @Column(name = "subtotal", nullable = false, updatable = false)
    val subtotal: Long = lines.sumOf { it.lineTotal }

    @Column(name = "shipping_fee", nullable = false, updatable = false)
    val shippingFee: Long = shippingFee

    @Column(name = "total", nullable = false, updatable = false)
    val total: Long = subtotal + shippingFee

    @Embedded
    val address: OrderAddress = address

    @Column(name = "payment_due_at", nullable = false, updatable = false)
    val paymentDueAt: Instant = paymentDueAt

    @Column(name = "paid_at")
    var paidAt: Instant? = null
        protected set

    @Column(name = "cancelled_at")
    var cancelledAt: Instant? = null
        protected set

    /** 결제 기한 안에서 [OrderAction.PAY]를 허용하는 상태일 때만 결제할 수 있다. */
    fun isPayable(now: Instant): Boolean = status.allows(OrderAction.PAY) && paymentDueAt.isAfter(now)

    /** 토스 승인이 끝났다. */
    fun markPaid(at: Instant) {
        check(status.allows(OrderAction.PAY)) { "order $id in $status cannot be paid" }
        status = OrderStatus.PAID
        paidAt = at
    }

    /** [OrderAction.CANCEL]을 허용하는 상태에서만 부른다. 재고를 돌려주는 일은 부르는 쪽이 같은 트랜잭션에서 한다. */
    fun cancel(at: Instant) {
        check(status.allows(OrderAction.CANCEL)) { "order $id in $status cannot be cancelled" }
        status = OrderStatus.CANCELLED
        cancelledAt = at
    }
}
