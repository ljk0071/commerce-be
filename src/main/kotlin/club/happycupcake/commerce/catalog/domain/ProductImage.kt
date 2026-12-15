package club.happycupcake.commerce.catalog.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable

/** 상품 사진 한 장. [alt]는 장식 사진이면 빈 문자열이다. */
@Embeddable
class ProductImage(
    @Column(name = "url", nullable = false, length = 2000)
    val url: String,
    @Column(name = "alt", nullable = false, length = 200)
    val alt: String,
    @Column(name = "width", nullable = false)
    val width: Int,
    @Column(name = "height", nullable = false)
    val height: Int,
)
