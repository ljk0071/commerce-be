package club.happycupcake.commerce.payments.toss

import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.RestClientException

/**
 * 토스 API 호출과 그 결과 해석(BACKEND_GUIDE "토스페이먼츠 결제"). 4xx는 거절이고, 타임아웃, 연결 오류, 5xx는 결과를 모르는 것이다.
 * 응답 본문을 읽다가 끊기거나 본문을 해석하지 못해도([RestClientException]) 모르는 것이다.
 * 결과를 모르면 같은 토스 Idempotency-Key로 다시 보내고, 그래도 모르면 paymentKey로 조회한다.
 */
@Component
class TossPayments(private val api: TossPaymentsApi, private val properties: TossProperties) {

    private val log = LoggerFactory.getLogger(javaClass)

    sealed interface Outcome {
        /** 승인됐다(`DONE`). */
        data class Paid(val payment: TossPayment) : Outcome

        data class Rejected(val code: String, val message: String) : Outcome

        /** 다시 보내고 조회해도 결과를 모른다. */
        data object Unknown : Outcome
    }

    /** 결제 취소 결과. [UNKNOWN]이면 토스에서는 취소됐을 수도 있다. */
    enum class Cancellation { CANCELLED, REJECTED, UNKNOWN }

    fun confirm(paymentKey: String, tossOrderId: String, amount: Long): Outcome {
        val request = TossConfirmRequest(paymentKey = paymentKey, orderId = tossOrderId, amount = amount)
        val key = idempotencyKey("confirm", paymentKey)
        var unknown = false
        repeat(ATTEMPTS) { attempt ->
            try {
                return outcomeOf(paymentKey, api.confirm(key, request))
            } catch (e: HttpClientErrorException) {
                val error = error(e)
                // 같은 키의 첫 요청이 아직 처리 중이다. 잠시 뒤 같은 키로 다시 보낸다.
                if (isProcessing(e, error)) {
                    Thread.sleep(properties.processingBackoff)
                } else if (unknown) {
                    // 앞 시도가 승인됐을 수 있으므로 뒤이은 거절만 보고 거절로 끝내지 않는다.
                    log.warn("토스 승인 {}번째 시도 거절: {}. 앞 시도의 결과를 조회한다", attempt + 1, error.code)
                } else {
                    return Outcome.Rejected(error.code, error.message)
                }
            } catch (e: HttpServerErrorException) {
                unknown = true
                log.warn("토스 승인 {}번째 시도 실패: {}", attempt + 1, e.statusCode)
            } catch (e: RestClientException) {
                unknown = true
                log.warn("토스 승인 {}번째 시도 응답 없음: {}", attempt + 1, e.message)
            }
        }
        return lookUp(paymentKey, tossOrderId, amount)
    }

    /** 승인 결과를 모를 때 paymentKey로 조회한다. 금액과 주문 id가 맞는 `DONE`만 승인으로 본다. */
    fun lookUp(paymentKey: String, tossOrderId: String, amount: Long): Outcome =
        try {
            val payment = api.get(paymentKey)
            if (payment.orderId != tossOrderId || payment.totalAmount != amount) {
                log.error("토스 결제 조회 결과가 주문과 다르다: 주문의 tossOrderId={}, 조회한 tossOrderId={}", tossOrderId, payment.orderId)
                Outcome.Unknown
            } else {
                outcomeOf(paymentKey, payment)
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
        } catch (e: RestClientException) {
            log.warn("토스 결제 조회 응답 없음: {}", e.message)
            Outcome.Unknown
        }

    /**
     * 가상계좌처럼 입금을 기다리는 결제는 받지 않으므로 바로 취소하고 거절로 본다. 취소를 확인하지 못하면 결과를 모르는 것이다. 거절로 끝내면
     * 나중에 입금된 돈을 아무도 돌려주지 않는다. 모르는 채로 두면 정리 작업이 다시 조회해 취소한다.
     */
    private fun outcomeOf(paymentKey: String, payment: TossPayment): Outcome =
        when (payment.status) {
            "DONE" -> Outcome.Paid(payment)
            "WAITING_FOR_DEPOSIT" ->
                if (cancel(paymentKey, "지원하지 않는 결제수단") == Cancellation.CANCELLED) {
                    Outcome.Rejected(payment.status, "지원하지 않는 결제수단입니다. 다른 결제수단으로 다시 결제해 주세요.")
                } else {
                    Outcome.Unknown
                }
            in NOT_APPROVED -> Outcome.Rejected(payment.status, "결제가 승인되지 않았습니다. 다시 결제해 주세요.")
            else -> Outcome.Unknown
        }

    /**
     * 결제를 전액 취소한다. 이미 취소된 결제(`ALREADY_CANCELED_PAYMENT`)도 성공으로 본다.
     *
     * 토스는 같은 키에 처음 응답을, 오류까지 그대로 돌려준다. 그래서 한 번 거절되거나 5xx를 받은 키로는 아무리 다시 보내도 취소되지 않는다.
     * 오류를 받으면 결제를 조회해 아직 취소되지 않은 것을 확인한 뒤에만 새 키로 한 번 더 보낸다. 전액 취소라서 그사이 앞 요청이 처리됐어도
     * `ALREADY_CANCELED_PAYMENT`가 올 뿐 두 번 환불되지 않는다. 응답이 없었으면 아직 처리 중일 수 있으므로 새 키를 쓰지 않는다.
     */
    fun cancel(paymentKey: String, reason: String): Cancellation {
        var reply = Reply.NONE
        for (key in listOf(idempotencyKey("cancel", paymentKey), UUID.randomUUID().toString())) {
            reply = requestCancel(paymentKey, key, reason)
            if (reply == Reply.CANCELLED) return Cancellation.CANCELLED
            if (reply == Reply.NONE) return Cancellation.UNKNOWN
            val cancelled = isCancelled(paymentKey) ?: return Cancellation.UNKNOWN
            if (cancelled) return Cancellation.CANCELLED
        }
        return if (reply == Reply.REFUSED) Cancellation.REJECTED else Cancellation.UNKNOWN
    }

    /** 취소 요청에 토스가 한 답. [REFUSED]는 4xx, [FAILED]는 5xx이고, [NONE]은 답이 없거나 아직 처리 중이다. */
    private enum class Reply { CANCELLED, REFUSED, FAILED, NONE }

    /**
     * 취소를 [key]로 보낸다. 5xx이거나 답이 없으면 같은 키로 한 번 더 보낸다.
     * 같은 키의 첫 요청이 아직 처리 중이면(409 `IDEMPOTENT_REQUEST_PROCESSING`) 잠시 뒤 같은 키로 `toss.processing-retries`번까지 다시 보낸다.
     */
    private fun requestCancel(paymentKey: String, key: String, reason: String): Reply {
        var reply = Reply.NONE
        var failures = 0
        var processing = 0
        while (failures < ATTEMPTS) {
            try {
                api.cancel(paymentKey, key, TossCancelRequest(reason))
                return Reply.CANCELLED
            } catch (e: HttpClientErrorException) {
                val error = error(e)
                if (error.code == "ALREADY_CANCELED_PAYMENT") return Reply.CANCELLED
                if (!isProcessing(e, error)) {
                    log.warn("토스 결제 취소 거절: {} {}", error.code, error.message)
                    return Reply.REFUSED
                }
                if (processing == properties.processingRetries) return Reply.NONE
                processing++
                log.info("토스 결제 취소가 아직 처리 중이다. 같은 키로 다시 보낸다: {}번째", processing)
                Thread.sleep(properties.processingBackoff)
            } catch (e: HttpServerErrorException) {
                reply = Reply.FAILED
                log.warn("토스 결제 취소 {}번째 시도 실패: {}", ++failures, e.statusCode)
            } catch (e: RestClientException) {
                reply = Reply.NONE
                log.warn("토스 결제 취소 {}번째 시도 응답 없음: {}", ++failures, e.message)
            }
        }
        return reply
    }

    /** 토스에서 취소된 결제인지 조회한다. 조회하지 못하면 null이다. 토스에 없는 결제는 취소되지 않은 것이다. */
    private fun isCancelled(paymentKey: String): Boolean? =
        try {
            api.get(paymentKey).status == "CANCELED"
        } catch (_: HttpClientErrorException.NotFound) {
            false
        } catch (e: RestClientException) {
            log.warn("취소하지 못한 결제를 조회하지 못했다: {}", e.javaClass.simpleName)
            null
        }

    private fun isProcessing(e: HttpClientErrorException, error: TossError): Boolean =
        e.statusCode == HttpStatus.CONFLICT && error.code == "IDEMPOTENT_REQUEST_PROCESSING"

    private fun error(e: HttpClientErrorException): TossError = runCatching { e.getResponseBodyAs(TossError::class.java) }.getOrNull() ?: TossError()

    companion object {
        private const val ATTEMPTS = 2
        private val NOT_APPROVED = setOf("ABORTED", "EXPIRED", "CANCELED", "PARTIAL_CANCELED")

        /** 토스용 Idempotency-Key. 같은 결제의 같은 동작은 항상 같은 키라서 토스가 두 번 처리하지 않는다. 300자 이하. */
        fun idempotencyKey(action: String, paymentKey: String): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("$action:$paymentKey".toByteArray()))
    }
}
