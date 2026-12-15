package club.happycupcake.commerce.catalog

import club.happycupcake.commerce.catalog.domain.Category
import club.happycupcake.commerce.catalog.domain.CategoryRepository
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.catalog.domain.ProductImage
import club.happycupcake.commerce.catalog.domain.ProductRepository
import java.util.UUID
import org.springframework.boot.test.context.TestComponent

/** 테스트마다 새 카테고리를 만들어 그 안에서만 확인한다. 테스트끼리 같은 DB를 쓰기 때문이다. */
@TestComponent
class CatalogTestData(
    private val categoryRepository: CategoryRepository,
    private val productRepository: ProductRepository,
) {

    fun category(name: String = "카테고리", displayOrder: Int = 0): Category =
        categoryRepository.saveAndFlush(
            Category(slug = "c-${UUID.randomUUID()}", name = name, displayOrder = displayOrder),
        )

    fun product(
        category: Category,
        name: String = "상품",
        price: Long = 10_000,
        listPrice: Long? = null,
        stockQuantity: Int = 10,
        maxPerOrder: Int = 5,
    ): Product {
        val photo = UUID.randomUUID()
        return productRepository.saveAndFlush(
            Product(
                category = category,
                brand = "브랜드",
                name = name,
                description = "$name 설명",
                price = price,
                listPrice = listPrice,
                stockQuantity = stockQuantity,
                maxPerOrder = maxPerOrder,
                images =
                    listOf(
                        ProductImage(
                            url = "https://images.example.com/$photo-1.jpg",
                            alt = "$name 앞",
                            width = 720,
                            height = 900,
                        ),
                        ProductImage(
                            url = "https://images.example.com/$photo-2.jpg",
                            alt = "",
                            width = 720,
                            height = 900,
                        ),
                    ),
            ),
        )
    }
}
