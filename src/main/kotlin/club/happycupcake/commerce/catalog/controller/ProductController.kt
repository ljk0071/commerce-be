package club.happycupcake.commerce.catalog.controller

import club.happycupcake.commerce.catalog.controller.dto.response.ProductDetailResponse
import club.happycupcake.commerce.catalog.controller.dto.response.ProductSort
import club.happycupcake.commerce.catalog.controller.dto.response.ProductSummaryResponse
import club.happycupcake.commerce.catalog.service.CatalogService
import club.happycupcake.commerce.common.error.ProblemDetails
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import java.util.UUID
import org.springframework.data.web.PagedModel
import org.springframework.http.HttpStatus
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 상품 목록과 상세. 목록 인자는 `Pageable`로 받지 않는다. `PageableHandlerMethodArgumentResolver`가 `sort=NEWEST`를 속성 이름으로
 * 읽어 오류가 나기 때문이다(BACKEND_GUIDE "페이지"). 범위 밖의 `page`, `size`는 잘라 쓰지 않고 400이다.
 */
@RestController
@RequestMapping(version = "v1", path = ["/api/{version}/products"])
class ProductController(private val catalogService: CatalogService) {

    @GetMapping
    fun listProducts(
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(60) size: Int,
        @RequestParam(required = false) category: String?,
        @RequestParam(required = false) @Size(max = 100) q: String?,
        @RequestParam(defaultValue = "NEWEST") sort: ProductSort,
    ): PagedModel<ProductSummaryResponse> =
        PagedModel(
            catalogService.listProducts(
                page = page,
                size = size,
                categorySlug = category,
                keyword = q?.let { it.trim().takeIf(String::isNotEmpty) },
                sort = sort,
            ),
        )

    @GetMapping("/{productId}")
    fun getProduct(@PathVariable productId: UUID): ProductDetailResponse =
        catalogService.getProduct(productId)
            ?: throw ErrorResponseException(HttpStatus.NOT_FOUND, ProblemDetails.forStatus(HttpStatus.NOT_FOUND), null)
}
