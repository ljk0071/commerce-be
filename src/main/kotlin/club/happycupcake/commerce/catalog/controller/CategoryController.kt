package club.happycupcake.commerce.catalog.controller

import club.happycupcake.commerce.catalog.controller.dto.response.CategoryResponse
import club.happycupcake.commerce.catalog.service.CatalogService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping(version = "v1", path = ["/api/{version}/categories"])
class CategoryController(private val catalogService: CatalogService) {

    /** 전체 카테고리. 표시 순서대로 준다. */
    @GetMapping
    fun listCategories(): List<CategoryResponse> = catalogService.listCategories()
}
