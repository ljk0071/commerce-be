package club.happycupcake.commerce.orders.domain

/** 사용자가 주문에 할 수 있는 행동. 응답의 `allowedActions`다. */
enum class OrderAction { PAY, CANCEL }

/**
 * 주문 상태와 상태마다 허용하는 행동(BACKEND_GUIDE "주문 상태"). 응답의 `allowedActions`와 결제, 취소 요청의 상태 검사가 모두 [allowedActions]를 읽는다.
 * [phrase]는 "{phrase} 주문은 취소할 수 없습니다."처럼 오류 문구에 쓴다.
 */
enum class OrderStatus(val allowedActions: List<OrderAction>, val phrase: String) {
    PENDING_PAYMENT(listOf(OrderAction.PAY, OrderAction.CANCEL), "결제 대기 중인"),
    PAID(listOf(OrderAction.CANCEL), "결제가 끝난"),
    SHIPPED(emptyList(), "배송이 시작된"),
    DELIVERED(emptyList(), "배송이 끝난"),
    CANCELLED(emptyList(), "취소된"),
    ;

    fun allows(action: OrderAction): Boolean = action in allowedActions
}
