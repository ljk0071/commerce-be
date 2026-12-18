package club.happycupcake.commerce.payments

import club.happycupcake.commerce.orders.OrdersConstraints
import club.happycupcake.commerce.payments.service.PaymentService
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.support.isWellFormed
import club.happycupcake.commerce.support.text
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 토스에 넘기는 값의 성질. 어떤 상품명, paymentKey가 와도 지켜야 한다. */
class TossValuesPropertyTest {

    private val paymentKeys = Arb.string(1..200, Codepoint.alphanumeric())
    private val actions = Arb.element("confirm", "cancel")

    @Test
    fun `주문명은 계약 길이 안이고, 이모지를 반으로 자르지 않으며, 다 들어가면 자르지 않는다`() {
        runBlocking {
            checkAll(Arb.text(1..150), Arb.int(1..120)) { firstName, lineCount ->
                val full = firstName + if (lineCount > 1) " 외 ${lineCount - 1}건" else ""

                val name = PaymentService.orderName(firstName, lineCount)

                assertThat(name.length).isLessThanOrEqualTo(OrdersConstraints.PaymentCheckoutResponse.ORDER_NAME_MAX_LENGTH)
                assertThat(name.isWellFormed()).isTrue()
                assertThat(full).startsWith(name)
                if (full.length <= OrdersConstraints.PaymentCheckoutResponse.ORDER_NAME_MAX_LENGTH) assertThat(name).isEqualTo(full)
            }
        }
    }

    @Test
    fun `토스 Idempotency-Key는 300자 이하이고 같은 결제의 같은 동작이면 늘 같다`() {
        runBlocking {
            checkAll(actions, paymentKeys) { action, paymentKey ->
                val key = TossPayments.idempotencyKey(action, paymentKey)

                assertThat(key).hasSizeLessThanOrEqualTo(300).matches("[0-9a-f]+")
                assertThat(TossPayments.idempotencyKey(action, paymentKey)).isEqualTo(key)
            }
        }
    }

    @Test
    fun `결제나 동작이 다르면 토스 Idempotency-Key도 다르다`() {
        runBlocking {
            checkAll(actions, paymentKeys, actions, paymentKeys) { action, paymentKey, otherAction, otherKey ->
                if (action != otherAction || paymentKey != otherKey) {
                    assertThat(TossPayments.idempotencyKey(action, paymentKey)).isNotEqualTo(TossPayments.idempotencyKey(otherAction, otherKey))
                }
            }
        }
    }
}
