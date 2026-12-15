package club.happycupcake.commerce.cart.service

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 배송비 규칙. 장바구니와 주문이 같은 값을 쓴다. 응답의 `freeShippingThreshold`도 이 값이다.
 *
 * @param freeThreshold 상품 금액 합계가 이 금액 이상이면 배송비가 없다 (원)
 * @param fee 그보다 적을 때의 배송비 (원)
 */
@ConfigurationProperties("commerce.shipping")
data class ShippingProperties(
    val freeThreshold: Long = 50_000,
    val fee: Long = 3_000,
) {

    /** 빈 장바구니(합계 0)는 배송비가 없다. */
    fun feeFor(subtotal: Long): Long = if (subtotal == 0L || subtotal >= freeThreshold) 0 else fee
}
