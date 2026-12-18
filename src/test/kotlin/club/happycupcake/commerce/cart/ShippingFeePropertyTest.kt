package club.happycupcake.commerce.cart

import club.happycupcake.commerce.cart.service.ShippingProperties
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 배송비 규칙. 기준 금액과 배송비를 바꿔도 지켜야 한다. */
class ShippingFeePropertyTest {

    @Test
    fun `배송비는 0이나 정한 금액이고, 빈 장바구니와 기준 이상은 무료다`() {
        runBlocking {
            checkAll(Arb.long(1L..1_000_000L), Arb.long(0L..10_000L), Arb.long(0L..2_000_000L)) { threshold, fee, subtotal ->
                val shipping = ShippingProperties(freeThreshold = threshold, fee = fee)

                val charged = shipping.feeFor(subtotal)

                assertThat(charged).isEqualTo(if (subtotal == 0L || subtotal >= threshold) 0L else fee)
                assertThat(subtotal + charged).isGreaterThanOrEqualTo(subtotal)
            }
        }
    }
}
