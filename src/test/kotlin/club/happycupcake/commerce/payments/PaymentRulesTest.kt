package club.happycupcake.commerce.payments

import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentStatus
import java.time.Instant
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.junit.jupiter.api.Test

/** 결제 상태 전이. CONFIRMING → DONE → (REFUNDING →) CANCELLED, REFUNDING → DONE, CONFIRMING → REJECTED → (다시 시도) CONFIRMING */
class PaymentRulesTest {

    private val at = Instant.parse("2026-12-18T00:00:00Z")

    private fun payment() = Payment(UUID.randomUUID(), "pay_1", "20261218-abcdef", 10_000, at)

    @Test
    fun `거절된 결제는 같은 paymentKey로 다시 시도하면 거절 이유를 지운다`() {
        val payment = payment()
        payment.reject("REJECT_CARD_PAYMENT")
        assertThat(payment.failureCode).isEqualTo("REJECT_CARD_PAYMENT")

        payment.retry(at.plusSeconds(1))

        assertThat(payment.status).isEqualTo(PaymentStatus.CONFIRMING)
        assertThat(payment.failureCode).isNull()
        assertThat(payment.attemptedAt).isEqualTo(at.plusSeconds(1))
    }

    @Test
    fun `환불을 요청한 결제는 결과를 알 때까지 환불을 기다리고, 거절되면 승인된 그대로다`() {
        val payment = payment().apply { approve("카드", at, null) }
        assertThat(payment.awaitsRefund).isFalse()

        payment.requestRefund()
        payment.requestRefund()
        assertThat(payment.status).isEqualTo(PaymentStatus.REFUNDING)
        assertThat(payment.awaitsRefund).isTrue()

        payment.refuseRefund()
        assertThat(payment.status).isEqualTo(PaymentStatus.DONE)
        assertThat(payment.awaitsRefund).isFalse()
        assertThatIllegalStateException().isThrownBy { payment.refuseRefund() }

        payment.requestRefund()
        payment.refund()
        assertThat(payment.status).isEqualTo(PaymentStatus.CANCELLED)
        assertThat(payment.awaitsRefund).isFalse()
        assertThatIllegalStateException().isThrownBy { payment.requestRefund() }
    }

    @Test
    fun `승인 중이 아니면 승인하거나 거절할 수 없고, 승인되지 않았으면 환불할 수 없다`() {
        val confirming = payment()
        assertThatIllegalStateException().isThrownBy { confirming.requireRefund() }
        assertThatIllegalStateException().isThrownBy { confirming.refund() }

        val done = payment().apply { approve("카드", at, null) }
        assertThatIllegalStateException().isThrownBy { done.approve("카드", at, null) }
        assertThatIllegalStateException().isThrownBy { done.reject("REJECT_CARD_PAYMENT") }
        assertThatIllegalStateException().isThrownBy { done.retry(at) }
    }
}
