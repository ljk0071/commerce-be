package club.happycupcake.commerce.payments.toss

import java.security.MessageDigest
import java.util.HexFormat
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException

/**
 * 토스 API 호출과 그 결과 해석(BACKEND_GUIDE "토스페이먼츠 결제"). 4xx는 거절이고, 타임아웃, 연결 오류, 5xx는 결과를 모르는 것이다.
 * 결과를 모르면 같은 토스 Idempotency-Key로 다시 보내고, 그래도 모르면 paymentKey로 조회한다.
 */
@Component
class TossPayments(private val api: TossPaymentsApi, private val properties: TossProperties) {

    private val log = LoggerFactory.getLogger(javaClass)

    sealed interface Outcome {
        /** 토스가 결제를 돌려줬다. `DONE`이 아닐 수도 있다(가상계좌의 `WAITING_FOR_DEPOSIT`). */
        data class Paid(val payment: TossPayment) : Outcome

        data class Rejected(val code: String, val message: String) : Outcome

        /** 다시 보내고 조회해도 결과를 모른다. */
        data object Unknown : Outcome
    }

    fun confirm(paymentKey: String, tossOrderId: String, amount: Long): Outcome {
        val request = TossConfirmRequest(paymentKey = paymentKey, orderId = tossOrderId, amount = amount)
        val key = idempotencyKey("confirm", paymentKey)
        repeat(CONFIRM_ATTEMPTS) { attempt ->
            try {
                return Outcome.Paid(api.confirm(key, request))
            } catch (e: HttpClientErrorException) {
                val error = error(e)
                // 같은 키의 첫 요청이 아직 처리 중이다. 잠시 뒤 같은 키로 다시 보낸다.
                if (isProcessing(e, error)) {
                    Thread.sleep(properties.processingBackoff)
                } else {
                    return Outcome.Rejected(error.code, error.message)
                }
            } catch (e: HttpServerErrorException) {
                log.warn("토스 승인 {}번째 시도 실패: {}", attempt + 1, e.statusCode)
            } catch (e: ResourceAccessException) {
                log.warn("토스 승인 {}번째 시도 응답 없음: {}", attempt + 1, e.message)
            }
        }
        return lookUp(paymentKey, tossOrderId, amount)
    }

    /** 승인 결과를 모를 때 paymentKey로 조회한다. 금액과 주문 id가 맞는 `DONE`만 승인으로 본다. */
    fun lookUp(paymentKey: String, tossOrderId: String, amount: Long): Outcome =
        try {
            val payment = api.get(paymentKey)
            when {
                payment.orderId != tossOrderId || payment.totalAmount != amount -> {
                    log.error("토스 결제 조회 결과가 주문과 다르다: paymentKey={}, orderId={}", paymentKey, payment.orderId)
                    Outcome.Unknown
                }
                payment.status == "DONE" -> Outcome.Paid(payment)
                payment.status in NOT_APPROVED -> Outcome.Rejected(payment.status, "결제가 승인되지 않았습니다. 다시 결제해 주세요.")
                else -> Outcome.Unknown
            }
        } catch (e: HttpClientErrorException) {
            if (e.statusCode == HttpStatus.NOT_FOUND) {
                error(e).let { Outcome.Rejected(it.code, it.message) }
            } else {
                log.warn("토스 결제 조회 실패: {}", e.statusCode)
                Outcome.Unknown
            }
        } catch (e: HttpServerErrorException) {
            log.warn("토스 결제 조회 실패: {}", e.statusCode)
            Outcome.Unknown
        } catch (e: ResourceAccessException) {
            log.warn("토스 결제 조회 응답 없음: {}", e.message)
            Outcome.Unknown
        }

    /**
     * 결제를 전액 취소한다. 이미 취소된 결제(`ALREADY_CANCELED_PAYMENT`)도 성공으로 본다. 결과를 모르면 같은 키로 한 번 더 보낸다.
     * 같은 키의 첫 요청이 아직 처리 중이면(409 `IDEMPOTENT_REQUEST_PROCESSING`) 잠시 뒤 같은 키로 `toss.processing-retries`번까지 다시 보낸다.
     * @return 취소되었으면 true
     */
    fun cancel(paymentKey: String, reason: String): Boolean {
        val key = idempotencyKey("cancel", paymentKey)
        var failures = 0
        var processing = 0
        while (true) {
            try {
                api.cancel(paymentKey, key, TossCancelRequest(reason))
                return true
            } catch (e: HttpClientErrorException) {
                val error = error(e)
                if (error.code == "ALREADY_CANCELED_PAYMENT") return true
                if (isProcessing(e, error) && processing < properties.processingRetries) {
                    processing++
                    log.info("토스 결제 취소가 아직 처리 중이다. 같은 키로 다시 보낸다: {}번째", processing)
                    Thread.sleep(properties.processingBackoff)
                    continue
                }
                log.warn("토스 결제 취소 거절: {} {}", error.code, error.message)
                return false
            } catch (e: HttpServerErrorException) {
                log.warn("토스 결제 취소 {}번째 시도 실패: {}", ++failures, e.statusCode)
            } catch (e: ResourceAccessException) {
                log.warn("토스 결제 취소 {}번째 시도 응답 없음: {}", ++failures, e.message)
            }
            if (failures >= CONFIRM_ATTEMPTS) return false
        }
    }

    private fun isProcessing(e: HttpClientErrorException, error: TossError): Boolean =
        e.statusCode == HttpStatus.CONFLICT && error.code == "IDEMPOTENT_REQUEST_PROCESSING"

    private fun error(e: HttpClientErrorException): TossError = runCatching { e.getResponseBodyAs(TossError::class.java) }.getOrNull() ?: TossError()

    companion object {
        private const val CONFIRM_ATTEMPTS = 2
        private val NOT_APPROVED = setOf("ABORTED", "EXPIRED", "CANCELED", "PARTIAL_CANCELED")

        /** 토스용 Idempotency-Key. 같은 결제의 같은 동작은 항상 같은 키라서 토스가 두 번 처리하지 않는다. 300자 이하. */
        fun idempotencyKey(action: String, paymentKey: String): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("$action:$paymentKey".toByteArray()))
    }
}
