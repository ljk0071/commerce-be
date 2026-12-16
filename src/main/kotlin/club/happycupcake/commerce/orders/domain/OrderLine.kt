package club.happycupcake.commerce.orders.domain

import club.happycupcake.commerce.catalog.domain.ProductImage
import jakarta.persistence.AttributeOverride
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded
import java.util.UUID

/** 주문 항목. 주문할 때의 상품명, 사진, 가격을 복사해 둔다. */
@Embeddable
class OrderLine(
    @Column(name = "product_id", nullable = false)
    val productId: UUID,
    @Column(name = "name", nullable = false, length = 100)
    val name: String,
    @Embedded
    @AttributeOverride(name = "url", column = Column(name = "thumbnail_url", nullable = false, length = 2000))
    @AttributeOverride(name = "alt", column = Column(name = "thumbnail_alt", nullable = false, length = 200))
    @AttributeOverride(name = "width", column = Column(name = "thumbnail_width", nullable = false))
    @AttributeOverride(name = "height", column = Column(name = "thumbnail_height", nullable = false))
    val thumbnail: ProductImage,
    @Column(name = "unit_price", nullable = false)
    val unitPrice: Long,
    @Column(name = "quantity", nullable = false)
    val quantity: Int,
) {
    val lineTotal: Long
        get() = unitPrice * quantity
}
