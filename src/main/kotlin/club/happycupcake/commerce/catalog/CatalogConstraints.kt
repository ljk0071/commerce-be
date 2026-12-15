package club.happycupcake.commerce.catalog

object CatalogConstraints {
    object CategoryResponse {
        const val SLUG_PATTERN = "^[a-z0-9-]+$"
    }
    object ProductDetailResponse {
        const val IMAGES_MIN_ITEMS = 1
        const val STOCK_QUANTITY_MINIMUM = 0L
        const val MAX_PER_ORDER_MINIMUM = 1L
        const val DISCOUNT_RATE_MINIMUM = 1L
        const val DISCOUNT_RATE_MAXIMUM = 99L
    }
    object ProductSummaryResponse {
        const val DISCOUNT_RATE_MINIMUM = 1L
        const val DISCOUNT_RATE_MAXIMUM = 99L
    }
}
