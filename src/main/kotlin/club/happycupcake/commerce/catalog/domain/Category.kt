package club.happycupcake.commerce.catalog.domain

import club.happycupcake.commerce.common.jpa.BaseEntity
import club.happycupcake.commerce.common.jpa.JpaFieldSetter
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.hibernate.annotations.SQLDelete
import org.hibernate.envers.Audited
import org.hibernate.jdbc.Expectation

/** 상품 카테고리. [slug]가 목록 필터(`?category=`)의 값이고, 목록은 [displayOrder] 순서로 보여 준다. */
@Entity
@Table(name = "categories")
@Audited
@SQLDelete(
    sql = "update categories set deleted_at = current_timestamp, version = version + 1 where id = ? and version = ?",
    verify = Expectation.RowCount::class,
)
class Category(slug: String, name: String, displayOrder: Int) : BaseEntity() {

    @Column(name = "slug", nullable = false, length = 50)
    var slug: String = slug
        @JpaFieldSetter protected set

    @Column(name = "name", nullable = false, length = 50)
    var name: String = name
        @JpaFieldSetter protected set

    @Column(name = "display_order", nullable = false)
    var displayOrder: Int = displayOrder
        @JpaFieldSetter protected set
}
