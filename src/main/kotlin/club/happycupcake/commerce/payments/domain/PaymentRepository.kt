package club.happycupcake.commerce.payments.domain

import org.springframework.data.jpa.repository.JpaRepository

interface PaymentRepository : JpaRepository<Payment, Long> {

    fun findByPaymentKey(paymentKey: String): Payment?

    /** 주문의 승인된 결제. 승인은 주문마다 하나뿐이다. 환불한 뒤에도 결제 정보로 보여 준다. */
    fun findFirstByOrderIdAndApprovedAtIsNotNull(orderId: Long): Payment?
}
