package club.happycupcake.commerce.payments.domain

import club.happycupcake.commerce.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.Instant
import org.hibernate.envers.Audited

/** 결제 상태. [CONFIRMING]은 승인을 요청했지만 결과를 아직 모르는 상태다. */
enum class PaymentStatus { CONFIRMING, DONE, REJECTED, CANCELLED }

/**
 * 토스페이먼츠 결제 한 건. 승인을 요청하기 전에 [PaymentStatus.CONFIRMING]으로 먼저 커밋해 둔다(BACKEND_GUIDE "confirmPayment" 5번).
 * [paymentKey]는 토스가 준 그대로 저장하는 불투명한 문자열이다.
 */
@Entity
@Table(name = "payments")
@Audited
class Payment(orderId: Long, paymentKey: String, tossOrderId: String, amount: Long) : BaseEntity() {

    @Column(name = "order_id", nullable = false, updatable = false)
    val orderId: Long = orderId

    @Column(name = "payment_key", nullable = false, updatable = false, length = 200)
    val paymentKey: String = paymentKey

    @Column(name = "toss_order_id", nullable = false, updatable = false, length = 64)
    val tossOrderId: String = tossOrderId

    @Column(name = "amount", nullable = false, updatable = false)
    val amount: Long = amount

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    var status: PaymentStatus = PaymentStatus.CONFIRMING
        protected set

    /** 토스 응답의 `method` 그대로. 예 `카드`, `간편결제` */
    @Column(name = "method", length = 50)
    var method: String? = null
        protected set

    @Column(name = "approved_at")
    var approvedAt: Instant? = null
        protected set

    @Column(name = "receipt_url", length = 2000)
    var receiptUrl: String? = null
        protected set

    /** 거절된 이유. 토스 오류 코드나 결제 상태(`ABORTED` 등) */
    @Column(name = "failure_code", length = 100)
    var failureCode: String? = null
        protected set

    /** 같은 paymentKey로 승인을 다시 시도한다. 결과를 몰랐거나 거절됐던 시도다. */
    fun retry() {
        check(status == PaymentStatus.CONFIRMING || status == PaymentStatus.REJECTED) { "payment $id in $status cannot be retried" }
        status = PaymentStatus.CONFIRMING
        failureCode = null
    }

    fun approve(method: String, approvedAt: Instant, receiptUrl: String?) {
        check(status == PaymentStatus.CONFIRMING) { "payment $id in $status cannot be approved" }
        status = PaymentStatus.DONE
        this.method = method
        this.approvedAt = approvedAt
        this.receiptUrl = receiptUrl
    }

    /** 토스에서 전액 취소(환불)했다. 결제 정보는 그대로 남는다. */
    fun refund() {
        check(status == PaymentStatus.DONE) { "payment $id in $status cannot be refunded" }
        status = PaymentStatus.CANCELLED
    }

    fun reject(code: String) {
        check(status == PaymentStatus.CONFIRMING) { "payment $id in $status cannot be rejected" }
        status = PaymentStatus.REJECTED
        failureCode = code
    }
}
