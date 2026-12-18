package club.happycupcake.commerce.cart

import club.happycupcake.commerce.cart.domain.CartItem
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatIllegalArgumentException
import org.junit.jupiter.api.Test

class CartItemRulesTest {

    @Test
    fun `수량은 1 이상이다`() {
        assertThatIllegalArgumentException().isThrownBy { CartItem(UUID.randomUUID(), UUID.randomUUID(), 0) }
        val item = CartItem(UUID.randomUUID(), UUID.randomUUID(), 1)
        assertThatIllegalArgumentException().isThrownBy { item.changeQuantity(0) }
        assertThat(item.quantity).isEqualTo(1)
    }
}
