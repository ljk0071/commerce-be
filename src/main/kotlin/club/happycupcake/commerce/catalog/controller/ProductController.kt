package club.happycupcake.commerce.catalog.controller

import club.happycupcake.commerce.catalog.controller.dto.response.ProductSummaryResponse
import org.springframework.data.domain.Page
import org.springframework.data.web.PagedModel
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping(version = "v1", path = ["/api/{version}/products"])
class ProductController {

    @GetMapping
    fun getProducts(): PagedModel<ProductSummaryResponse> {
        return PagedModel(Page.empty())
    }
}
