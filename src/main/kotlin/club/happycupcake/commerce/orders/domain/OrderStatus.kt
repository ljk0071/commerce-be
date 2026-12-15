package club.happycupcake.commerce.orders.domain

/** 사용자가 주문에 할 수 있는 행동. 응답의 `allowedActions`다. */
enum class OrderAction { PAY, CANCEL }

/**
 * 주문 상태와 상태마다 허용하는 행동(BACKEND_GUIDE "주문 상태"). 응답의 `allowedActions`와 결제, 취소 요청의 상태 검사가 모두 [allowedActions]를 읽는다.
 */
enum class OrderStatus(val allowedActions: List<OrderAction>) {
    PENDING_PAYMENT(listOf(OrderAction.PAY, OrderAction.CANCEL)),
    PAID(listOf(OrderAction.CANCEL)),
    SHIPPED(emptyList()),
    DELIVERED(emptyList()),
    CANCELLED(emptyList()),
    ;

    fun allows(action: OrderAction): Boolean = action in allowedActions
}
