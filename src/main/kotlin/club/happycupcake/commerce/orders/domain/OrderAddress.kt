package club.happycupcake.commerce.orders.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable

/** 배송지. 요청에서 검증한 값을 그대로 둔다. */
@Embeddable
class OrderAddress(
    @Column(name = "recipient", nullable = false, length = 30)
    val recipient: String,
    @Column(name = "phone", nullable = false, length = 13)
    val phone: String,
    @Column(name = "postal_code", nullable = false, length = 5)
    val postalCode: String,
    @Column(name = "address1", nullable = false, length = 100)
    val address1: String,
    @Column(name = "address2", length = 100)
    val address2: String?,
    @Column(name = "memo", length = 100)
    val memo: String?,
)
