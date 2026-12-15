package club.happycupcake.commerce.payments.toss

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import java.time.OffsetDateTime
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.service.annotation.GetExchange
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange

/**
 * 토스페이먼츠 코어 API(https://docs.tosspayments.com/reference). 주소, 타임아웃은 `spring.http.serviceclient.toss`,
 * 인증 헤더는 [TossClientConfiguration]이 정한다. 4xx는 `HttpClientErrorException`(본문 [TossError]), 5xx는
 * `HttpServerErrorException`, 타임아웃과 연결 오류는 `ResourceAccessException`으로 온다.
 */
@HttpExchange("/v1/payments", contentType = "application/json", accept = ["application/json"])
interface TossPaymentsApi {

    /** 결제 승인. 같은 [idempotencyKey]로 다시 보내면 토스는 다시 처리하지 않고 처음 응답을 준다. */
    @PostExchange("/confirm")
    fun confirm(@RequestHeader("Idempotency-Key") idempotencyKey: String, @RequestBody request: TossConfirmRequest): TossPayment

    /** paymentKey로 결제 조회. 주문서형 시크릿 키로는 주문번호 조회(`/orders/{orderId}`)를 부를 수 없다. */
    @GetExchange("/{paymentKey}")
    fun get(@PathVariable paymentKey: String): TossPayment

    /** 결제 취소. `cancelAmount`를 빼면 전액 취소다. */
    @PostExchange("/{paymentKey}/cancel")
    fun cancel(
        @PathVariable paymentKey: String,
        @RequestHeader("Idempotency-Key") idempotencyKey: String,
        @RequestBody request: TossCancelRequest,
    ): TossPayment
}

/** @param orderId 우리 주문의 `tossOrderId` */
data class TossConfirmRequest(val paymentKey: String, val orderId: String, val amount: Long)

data class TossCancelRequest(val cancelReason: String)

/** 토스 Payment 객체에서 쓰는 필드. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class TossPayment(
    val paymentKey: String,
    val orderId: String,
    /** `DONE`, `WAITING_FOR_DEPOSIT`, `CANCELED`, `ABORTED`, `EXPIRED` 등 */
    val status: String,
    val totalAmount: Long,
    val method: String? = null,
    val approvedAt: OffsetDateTime? = null,
    val receipt: Receipt? = null,
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Receipt(val url: String? = null)
}

/** 토스 오류 응답 본문. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class TossError(val code: String = "UNKNOWN", val message: String = "결제를 처리하지 못했습니다.")
