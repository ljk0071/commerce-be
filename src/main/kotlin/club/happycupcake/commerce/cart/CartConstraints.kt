package club.happycupcake.commerce.cart

object CartConstraints {
    object CartItemResponse {
        const val QUANTITY_MINIMUM = 1L
        const val MAX_PER_ORDER_MINIMUM = 1L
        const val MAX_QUANTITY_MINIMUM = 0L
    }
    object CartResponse {
        const val ITEM_COUNT_MINIMUM = 0L
    }
    object SetCartItemRequest {
        const val QUANTITY_MINIMUM = 1L
    }
}
