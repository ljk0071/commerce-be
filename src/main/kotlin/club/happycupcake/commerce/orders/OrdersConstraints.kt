package club.happycupcake.commerce.orders

object OrdersConstraints {
    object ConfirmPaymentRequest {
        const val PAYMENT_KEY_MIN_LENGTH = 1
        const val PAYMENT_KEY_MAX_LENGTH = 200
        const val TOSS_ORDER_ID_PATTERN = "^[A-Za-z0-9_-]{6,64}$"
        const val AMOUNT_MINIMUM = 0L
    }
    object CreateOrderRequest {
        const val EXPECTED_ITEMS_MAX_ITEMS = 100
    }
    object ExpectedCartItem {
        const val QUANTITY_MINIMUM = 1L
    }
    object OrderLineResponse {
        const val QUANTITY_MINIMUM = 1L
    }
    object OrderResponse {
        const val LINES_MIN_ITEMS = 1
    }
    object OrderSummaryResponse {
        const val LINE_COUNT_MINIMUM = 1L
    }
    object PaymentCheckoutResponse {
        const val CUSTOMER_KEY_PATTERN = "^[A-Za-z0-9_=.@-]{2,50}$"
        const val TOSS_ORDER_ID_PATTERN = "^[A-Za-z0-9_-]{6,64}$"
        const val ORDER_NAME_MAX_LENGTH = 100
    }
    object ShippingAddress {
        const val RECIPIENT_PATTERN = "^(?![ \\t\\r\\n]+$)[\\s\\S]*$"
        const val RECIPIENT_MIN_LENGTH = 1
        const val RECIPIENT_MAX_LENGTH = 30
        const val PHONE_PATTERN = "^01[0-9]-?[0-9]{3,4}-?[0-9]{4}$"
        const val POSTAL_CODE_PATTERN = "^[0-9]{5}$"
        const val ADDRESS1_PATTERN = "^(?![ \\t\\r\\n]+$)[\\s\\S]*$"
        const val ADDRESS1_MIN_LENGTH = 1
        const val ADDRESS1_MAX_LENGTH = 100
        const val ADDRESS2_MAX_LENGTH = 100
        const val MEMO_MAX_LENGTH = 100
    }
}
