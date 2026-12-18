package club.happycupcake.commerce.catalog

import club.happycupcake.commerce.catalog.domain.Category
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.catalog.domain.ProductImage
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatIllegalArgumentException
import org.junit.jupiter.api.Test

/** 상품을 만들 때 지키는 규칙. DB 제약보다 먼저 엔티티가 막는다. */
class ProductRulesTest {

    private val image = ProductImage(url = "https://images.example.com/coat.jpg", alt = "", width = 800, height = 800)

    private fun product(
        price: Long = 10_000,
        listPrice: Long? = null,
        stockQuantity: Int = 1,
        maxPerOrder: Int = 1,
        images: List<ProductImage> = listOf(image),
    ) = Product(Category("outer", "아우터", 1), "브랜드", "울 코트", "설명", price, listPrice, stockQuantity, maxPerOrder, images)

    @Test
    fun `정가는 없거나 판매가보다 커야 한다`() {
        assertThat(product(listPrice = null).listPrice).isNull()
        assertThat(product(listPrice = 12_000).listPrice).isEqualTo(12_000)
        assertThatIllegalArgumentException().isThrownBy { product(listPrice = 10_000) }.withMessage("listPrice must be greater than price")
    }

    @Test
    fun `가격, 재고, 1회 한도, 사진이 범위를 벗어나면 만들 수 없다`() {
        assertThatIllegalArgumentException().isThrownBy { product(price = -1) }.withMessage("price must not be negative")
        assertThatIllegalArgumentException().isThrownBy { product(stockQuantity = -1) }.withMessage("stockQuantity must not be negative")
        assertThatIllegalArgumentException().isThrownBy { product(maxPerOrder = 0) }.withMessage("maxPerOrder must be at least 1")
        assertThatIllegalArgumentException().isThrownBy { product(images = emptyList()) }.withMessage("a product needs at least one image")
    }
}
