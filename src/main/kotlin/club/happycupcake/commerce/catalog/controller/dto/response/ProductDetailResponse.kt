package club.happycupcake.commerce.catalog.controller.dto.response

import club.happycupcake.commerce.catalog.CatalogConstraints
import club.happycupcake.commerce.common.controller.dto.response.Image
import club.happycupcake.commerce.common.controller.dto.response.Money
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size

/**
 * @param id
 * @param brand 브랜드 이름. 상품명 위에 따로 표시한다
 * @param name
 * @param price 지금 파는 가격. 할인 중이면 할인가다
 * @param thumbnail
 * @param stockStatus
 * @param category
 * @param description 평문. HTML을 넣지 않는다
 * @param images
 * @param stockQuantity
 * @param maxPerOrder 한 주문에 담을 수 있는 최대 수량
 * @param listPrice 정가. 할인 중일 때만 있고 price보다 크다
 * @param discountRate 정가 대비 할인율(%). listPrice가 있을 때만 있다. 백엔드가 floor((listPrice - price) * 100 /
 *   listPrice)로 계산하고 프론트엔드는 다시 계산하지 않는다
 */
data class ProductDetailResponse(
    @param:JsonProperty("id", required = true)
    @get:JsonProperty("id", required = true)
    val id: java.util.UUID,
    @param:JsonProperty("brand", required = true)
    @get:JsonProperty("brand", required = true)
    val brand: String,
    @param:JsonProperty("name", required = true)
    @get:JsonProperty("name", required = true)
    val name: String,
    @field:Valid
    @param:JsonProperty("price", required = true)
    @get:JsonProperty("price", required = true)
    val price: Money,
    @field:Valid
    @param:JsonProperty("thumbnail", required = true)
    @get:JsonProperty("thumbnail", required = true)
    val thumbnail: Image,
    @field:Valid
    @param:JsonProperty("stockStatus", required = true)
    @get:JsonProperty("stockStatus", required = true)
    val stockStatus: StockStatus,
    @field:Valid
    @param:JsonProperty("category", required = true)
    @get:JsonProperty("category", required = true)
    val category: CategoryResponse,
    @param:JsonProperty("description", required = true)
    @get:JsonProperty("description", required = true)
    val description: String,
    @field:Valid
    @get:Size(min = CatalogConstraints.ProductDetailResponse.IMAGES_MIN_ITEMS)
    @param:JsonProperty("images", required = true)
    @get:JsonProperty("images", required = true)
    val images: List<Image>,
    @get:Min(value = CatalogConstraints.ProductDetailResponse.STOCK_QUANTITY_MINIMUM)
    @param:JsonProperty("stockQuantity", required = true)
    @get:JsonProperty("stockQuantity", required = true)
    val stockQuantity: Int,
    @get:Min(value = CatalogConstraints.ProductDetailResponse.MAX_PER_ORDER_MINIMUM)
    @param:JsonProperty("maxPerOrder", required = true)
    @get:JsonProperty("maxPerOrder", required = true)
    val maxPerOrder: Int,
    @field:Valid
    @param:JsonProperty("listPrice")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("listPrice")
    val listPrice: Money? = null,
    @get:Min(value = CatalogConstraints.ProductDetailResponse.DISCOUNT_RATE_MINIMUM)
    @get:Max(value = CatalogConstraints.ProductDetailResponse.DISCOUNT_RATE_MAXIMUM)
    @param:JsonProperty("discountRate")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @get:JsonProperty("discountRate")
    val discountRate: Int? = null,
)
