package club.happycupcake.commerce.catalog.controller

import club.happycupcake.commerce.catalog.controller.dto.response.CategoryResponse
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping(version = "v1", path = ["/api/{version}/categories"])
class CategoryController {

    @GetMapping
    fun getCategories(): List<CategoryResponse> {
        return listOf()
    }
}
