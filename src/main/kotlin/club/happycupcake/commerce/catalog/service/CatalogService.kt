package club.happycupcake.commerce.catalog.service

import club.happycupcake.commerce.catalog.controller.dto.response.CategoryResponse
import club.happycupcake.commerce.catalog.controller.dto.response.ProductDetailResponse
import club.happycupcake.commerce.catalog.controller.dto.response.ProductSort
import club.happycupcake.commerce.catalog.controller.dto.response.ProductSummaryResponse
import club.happycupcake.commerce.catalog.controller.dto.response.StockStatus
import club.happycupcake.commerce.catalog.domain.Category
import club.happycupcake.commerce.catalog.domain.CategoryRepository
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.catalog.domain.ProductImage
import club.happycupcake.commerce.catalog.domain.ProductRepository
import club.happycupcake.commerce.catalog.domain.ProductSpecifications
import club.happycupcake.commerce.common.controller.dto.response.Image
import club.happycupcake.commerce.common.controller.dto.response.Money
import java.net.URI
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 카테고리와 상품 조회. 응답은 트랜잭션 안에서 만든다(open-in-view를 꺼서 지연 로딩이 트랜잭션 밖에서 안 된다). */
@Service
@Transactional(readOnly = true)
class CatalogService(
    private val categoryRepository: CategoryRepository,
    private val productRepository: ProductRepository,
) {

    fun listCategories(): List<CategoryResponse> =
        categoryRepository.findAllByOrderByDisplayOrderAscIdAsc().map { it.toResponse() }

    /**
     * [keyword]는 앞뒤 공백을 뺀 값이고 비어 있으면 null이다. 정렬은 항상 마지막에 `id DESC`를 붙여 결정적이다. 마지막 페이지를 넘는 [page]는 빈
     * content와 정상 메타데이터다.
     */
    fun listProducts(
        page: Int,
        size: Int,
        categorySlug: String?,
        keyword: String?,
        sort: ProductSort,
    ): Page<ProductSummaryResponse> {
        val spec =
            listOfNotNull(
                    categorySlug?.let(ProductSpecifications::inCategory),
                    keyword?.let(ProductSpecifications::nameContains),
                )
                .fold(Specification.unrestricted<Product>()) { acc, it -> acc.and(it) }
        return productRepository.findAll(spec, PageRequest.of(page, size, sort.toSort())).map {
            it.toSummaryResponse()
        }
    }

    fun getProduct(id: Long): ProductDetailResponse? =
        productRepository.findWithImagesById(id)?.toDetailResponse()

    private fun ProductSort.toSort(): Sort =
        when (this) {
            ProductSort.NEWEST -> Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
            ProductSort.PRICE_ASC -> Sort.by(Sort.Order.asc("price"), Sort.Order.desc("id"))
            ProductSort.PRICE_DESC -> Sort.by(Sort.Order.desc("price"), Sort.Order.desc("id"))
        }

    private fun Category.toResponse() =
        CategoryResponse(id = requireNotNull(id), slug = slug, name = name)

    private fun Product.toSummaryResponse() =
        ProductSummaryResponse(
            id = requireNotNull(id),
            brand = brand,
            name = name,
            price = won(price),
            thumbnail = thumbnail.toResponse(),
            stockStatus = stockStatus(stockQuantity),
            category = category.toResponse(),
            listPrice = listPrice?.let(::won),
            discountRate = discountRate,
        )

    private fun Product.toDetailResponse() =
        ProductDetailResponse(
            id = requireNotNull(id),
            brand = brand,
            name = name,
            price = won(price),
            thumbnail = thumbnail.toResponse(),
            stockStatus = stockStatus(stockQuantity),
            category = category.toResponse(),
            description = description,
            images = images.map { it.toResponse() },
            stockQuantity = stockQuantity,
            maxPerOrder = maxPerOrder,
            listPrice = listPrice?.let(::won),
            discountRate = discountRate,
        )

    private fun ProductImage.toResponse() =
        Image(url = URI.create(url), alt = alt, width = width, height = height)

    companion object {
        fun won(amount: Long) = Money(amount = amount, currency = Money.Currency.KRW)

        /** 10개 이상 IN_STOCK, 1~9개 LOW_STOCK, 0개 SOLD_OUT */
        fun stockStatus(stockQuantity: Int): StockStatus =
            when {
                stockQuantity >= 10 -> StockStatus.IN_STOCK
                stockQuantity >= 1 -> StockStatus.LOW_STOCK
                else -> StockStatus.SOLD_OUT
            }
    }
}
