package club.happycupcake.commerce.catalog.domain

import club.happycupcake.commerce.common.jpa.BaseEntity
import club.happycupcake.commerce.common.jpa.JpaFieldSetter
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OrderColumn
import jakarta.persistence.Table
import org.hibernate.annotations.SQLDelete
import org.hibernate.envers.Audited
import org.hibernate.envers.NotAudited
import org.hibernate.jdbc.Expectation

/**
 * 상품. 금액은 원 단위 정수다. 할인 중이면 [listPrice](정가)가 있고 [price](파는 가격)보다 크다.
 * 정렬, 장바구니, 주문 금액은 모두 [price] 기준이다.
 */
@Entity
@Table(name = "products")
@Audited
@SQLDelete(
    sql = "update products set deleted_at = current_timestamp, version = version + 1 where id = ? and version = ?",
    verify = Expectation.RowCount::class,
)
class Product(
    category: Category,
    brand: String,
    name: String,
    description: String,
    price: Long,
    listPrice: Long?,
    stockQuantity: Int,
    maxPerOrder: Int,
    images: List<ProductImage>,
) : BaseEntity() {

    init {
        require(price >= 0) { "price must not be negative" }
        require(listPrice == null || listPrice > price) { "listPrice must be greater than price" }
        require(stockQuantity >= 0) { "stockQuantity must not be negative" }
        require(maxPerOrder >= 1) { "maxPerOrder must be at least 1" }
        require(images.isNotEmpty()) { "a product needs at least one image" }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    var category: Category = category
        @JpaFieldSetter protected set

    @Column(name = "brand", nullable = false, length = 50)
    var brand: String = brand
        @JpaFieldSetter protected set

    @Column(name = "name", nullable = false, length = 100)
    var name: String = name
        @JpaFieldSetter protected set

    /** 평문. HTML을 넣지 않는다. */
    @Column(name = "description", nullable = false)
    var description: String = description
        @JpaFieldSetter protected set

    @Column(name = "price", nullable = false)
    var price: Long = price
        @JpaFieldSetter protected set

    @Column(name = "list_price")
    var listPrice: Long? = listPrice
        @JpaFieldSetter protected set

    /** 주문은 조건부 UPDATE로 줄인다. 주문마다 바뀌어서 변경 이력에 남기지 않는다. */
    @NotAudited
    @Column(name = "stock_quantity", nullable = false)
    var stockQuantity: Int = stockQuantity
        @JpaFieldSetter protected set

    @Column(name = "max_per_order", nullable = false)
    var maxPerOrder: Int = maxPerOrder
        @JpaFieldSetter protected set

    /** 첫 장이 대표 사진([thumbnail])이다. */
    @NotAudited
    @ElementCollection
    @CollectionTable(name = "product_images", joinColumns = [JoinColumn(name = "product_id")])
    @OrderColumn(name = "position")
    var images: MutableList<ProductImage> = images.toMutableList()
        @JpaFieldSetter protected set

    val thumbnail: ProductImage
        get() = images.first()

    /** 정가 대비 할인율(%). 계약대로 `floor((listPrice - price) * 100 / listPrice)`이고, 할인하지 않으면 null이다. */
    val discountRate: Int?
        get() = listPrice?.let { ((it - price) * 100 / it).toInt() }
}
