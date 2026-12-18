package club.happycupcake.commerce.orders

import club.happycupcake.commerce.catalog.domain.ProductImage
import club.happycupcake.commerce.orders.domain.Order
import club.happycupcake.commerce.orders.domain.OrderAddress
import club.happycupcake.commerce.orders.domain.OrderLine
import club.happycupcake.commerce.orders.domain.OrderStatus
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatIllegalArgumentException
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.junit.jupiter.api.Test

/** 주문을 만들 때와 상태를 바꿀 때 지키는 규칙. */
class OrderRulesTest {

    private val line = OrderLine(UUID.randomUUID(), "울 코트", ProductImage("https://images.example.com/coat.jpg", "", 800, 800), 10_000, 1)

    private fun order(lines: List<OrderLine> = listOf(line), shippingFee: Long = 0) =
        Order(
            userId = UUID.randomUUID(),
            orderNumber = "20261218-000001",
            tossOrderId = "20261218-abcdef",
            lines = lines,
            shippingFee = shippingFee,
            address = OrderAddress("홍길동", "01012345678", "04524", "서울 중구 세종대로 110", null, null),
            paymentDueAt = Instant.parse("2026-12-18T00:30:00Z"),
        )

    @Test
    fun `항목이 없거나 배송비가 음수면 만들 수 없다`() {
        assertThatIllegalArgumentException().isThrownBy { order(lines = emptyList()) }.withMessage("an order needs at least one line")
        assertThatIllegalArgumentException().isThrownBy { order(shippingFee = -1) }.withMessage("shippingFee must not be negative")
    }

    @Test
    fun `취소한 주문은 결제하거나 다시 취소할 수 없다`() {
        val order = order()
        order.cancel(Instant.parse("2026-12-18T00:10:00Z"))

        assertThat(order.status).isEqualTo(OrderStatus.CANCELLED)
        assertThatIllegalStateException().isThrownBy { order.markPaid(Instant.parse("2026-12-18T00:20:00Z")) }
        assertThatIllegalStateException().isThrownBy { order.cancel(Instant.parse("2026-12-18T00:20:00Z")) }
    }

    @Test
    fun `합계는 항목 금액의 합과 배송비를 더한 값이다`() {
        runBlocking {
            checkAll(Arb.list(Arb.long(0L..5_000_000L), 1..20), Arb.int(1..99), Arb.long(0L..10_000L)) { prices, quantity, shippingFee ->
                val lines = prices.map { OrderLine(UUID.randomUUID(), "상품", line.thumbnail, it, quantity) }

                val order = order(lines, shippingFee)

                assertThat(order.subtotal).isEqualTo(prices.sum() * quantity)
                assertThat(order.total).isEqualTo(order.subtotal + shippingFee)
            }
        }
    }
}
