package club.happycupcake.commerce.catalog.controller.dto.response

import club.happycupcake.commerce.catalog.CatalogConstraints
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.Pattern

/**
 * @param id
 * @param slug
 * @param name
 */
data class CategoryResponse(
    @param:JsonProperty("id", required = true)
    @get:JsonProperty("id", required = true)
    val id: java.util.UUID,
    @get:Pattern(regexp = CatalogConstraints.CategoryResponse.SLUG_PATTERN)
    @param:JsonProperty("slug", required = true)
    @get:JsonProperty("slug", required = true)
    val slug: String,
    @param:JsonProperty("name", required = true)
    @get:JsonProperty("name", required = true)
    val name: String,
)
