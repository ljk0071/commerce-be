package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.catalog.domain.ProductRepository
import club.happycupcake.commerce.orders.domain.Order
import java.time.Instant
import org.springframework.stereotype.Component

/** 잠근 주문을 취소하고 예약한 재고를 돌려준다. 사용자 취소와 만료가 함께 쓴다. 부르는 쪽 트랜잭션 안에서 쓴다. */
@Component
class OrderCanceller(private val productRepository: ProductRepository) {

    /** 여러 상품은 예약할 때처럼 id 오름차순이다. */
    fun cancelAndRelease(order: Order, at: Instant) {
        order.cancel(at)
        order.lines.groupBy { it.productId }.toSortedMap().forEach { (productId, lines) ->
            productRepository.releaseStock(productId, lines.sumOf { it.quantity })
        }
    }
}
