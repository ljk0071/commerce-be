package club.happycupcake.commerce.support

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.springframework.beans.factory.DisposableBean
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.test.context.DynamicPropertyRegistrar
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/**
 * 토스페이먼츠 코어 API를 흉내 내는 HTTP 서버. 네트워크를 쓰지 않고 실제 HTTP로 응답하므로 타임아웃과 5xx도 시험할 수 있다.
 * 상태 코드와 오류 코드는 2026-12-20에 토스 테스트 API를 직접 불러 확인한 값이다. 바꾸려면 실제 API로 다시 확인한다.
 *
 * 결제는 승인 전에 `IN_PROGRESS`이고(결제창에서 인증을 마친 상태), 조회하면 404가 아니라 이 상태가 온다. 404는 토스가 발급하지 않은
 * paymentKey뿐이다. 이 서버는 결제창을 보지 못하므로 처음 온 승인 요청의 주문 id와 금액을 인증한 값으로 본다.
 *
 * paymentKey 접두사로 결과를 고른다.
 *
 * | 접두사        | 승인(confirm)                                      | 그 뒤 조회(GET)           |
 * |---------------|----------------------------------------------------|---------------------------|
 * | `fail_`       | 403 `REJECT_CARD_PAYMENT`                          | `ABORTED`(문서 기준)      |
 * | `vbank_`      | 200, `WAITING_FOR_DEPOSIT`                          | 그 결제                   |
 * | `slow_`       | 읽기 타임아웃보다 늦게 승인한다                    | 승인 전 `IN_PROGRESS`, 뒤 `DONE` |
 * | `down_`       | 500                                                | `IN_PROGRESS`             |
 * | `blackhole_`  | 500                                                | 500                       |
 * | `norefund_`   | 200, `DONE`. 취소는 403 `NOT_CANCELABLE_PAYMENT`    | 그 결제                   |
 * | `precanceled_`| 200, `DONE`. 취소는 400 `ALREADY_CANCELED_PAYMENT`  | 그 결제                   |
 * | `bare_`       | 200, `DONE`. 결제수단, 승인 시각, 영수증이 없다     | 그 결제                   |
 * | `garbled_`    | 400, JSON이 아닌 본문(확인하지 못한 가정)          | 403, JSON이 아닌 본문     |
 * | `truncated_`  | 승인은 되지만 첫 응답 본문이 중간에 끊긴다         | 그 결제                   |
 * | 그 밖         | 200, `DONE`, 카드                                   | 그 결제                   |
 *
 * 같은 시크릿 키, 주소, 메서드, Idempotency-Key의 POST에는 처음 응답을 오류까지 그대로 돌려준다. 응답이 도중에 끊겼어도 다시 보내면 온전한 응답이 온다.
 * 첫 요청이 처리 중이면 409 `IDEMPOTENT_REQUEST_PROCESSING`이고, 이 응답은 기억하지 않는다. 이미 승인한 결제를 다른 키로 승인하면 400이다.
 *
 * 접두사와 따로 [outage], [loseReply], [allowRefund], [busyConfirms], [busyCancels], [onConfirm], [onLookUp], [onCancel]으로 paymentKey 하나의 응답을 바꿀 수 있다.
 */
class FakeTossServer : DisposableBean {

    data class Recorded(val method: String, val path: String, val authorization: String?, val idempotencyKey: String?, val body: Map<String, Any?>)

    private class Reply(val status: Int, val bytes: ByteArray, val contentType: String)

    private val json = JsonMapper.builder().build()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val payments = ConcurrentHashMap<String, Map<String, Any?>>()
    private val outages = ConcurrentHashMap<String, Boolean>()
    private val replies = ConcurrentHashMap<String, Reply>()
    private val processing = ConcurrentHashMap.newKeySet<String>()
    private val lostReplies = ConcurrentHashMap.newKeySet<String>()
    private val refundable = ConcurrentHashMap.newKeySet<String>()
    private val busyConfirms = ConcurrentHashMap<String, AtomicInteger>()
    private val busyCancels = ConcurrentHashMap<String, AtomicInteger>()
    private val confirmHooks = ConcurrentHashMap<String, () -> Unit>()
    private val lookUpHooks = ConcurrentHashMap<String, () -> Unit>()
    private val cancelHooks = ConcurrentHashMap<String, () -> Unit>()

    /** 받은 요청. 테스트마다 다른 paymentKey를 쓰므로 [requestsFor]로 걸러 본다. */
    val requests: MutableList<Recorded> = CopyOnWriteArrayList()

    val baseUrl: String
        get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = Executors.newVirtualThreadPerTaskExecutor()
        server.createContext("/") { exchange -> exchange.use { handle(it) } }
        server.start()
    }

    /** 토스 쪽에 이미 승인된 결제를 둔다. 응답을 받지 못한 승인을 흉내 낼 때 쓴다. [status]로 승인되지 않은 결제도 둘 수 있다. */
    fun approved(paymentKey: String, orderId: String, amount: Long, status: String = "DONE") {
        payments[paymentKey] = payment(paymentKey, orderId, amount, status, "간편결제")
    }

    /** 그 결제의 다음 승인 요청을 처리하고 답하지 않은 채 연결을 끊는다. */
    fun loseReply(paymentKey: String) {
        lostReplies += paymentKey
    }

    /** [recover]까지 그 결제의 요청에 500으로 답한다. [cancelOnly]면 취소만 500이다. */
    fun outage(paymentKey: String, cancelOnly: Boolean = false) {
        outages[paymentKey] = cancelOnly
    }

    fun recover(paymentKey: String) {
        outages.remove(paymentKey)
    }

    /** `norefund_` 결제를 이제부터 취소할 수 있게 한다. 이미 거절한 Idempotency-Key에는 계속 그 거절을 돌려준다. */
    fun allowRefund(paymentKey: String) {
        refundable += paymentKey
    }

    /** 그 결제의 승인 요청 [times]번에 409 `IDEMPOTENT_REQUEST_PROCESSING`으로 답한다. 같은 키의 첫 요청이 아직 처리 중인 경우다. */
    fun busyConfirms(paymentKey: String, times: Int) {
        busyConfirms[paymentKey] = AtomicInteger(times)
    }

    /** 그 결제의 취소 요청 [times]번에 409 `IDEMPOTENT_REQUEST_PROCESSING`으로 답한다. 같은 키의 첫 요청이 아직 처리 중인 경우다. */
    fun busyCancels(paymentKey: String, times: Int) {
        busyCancels[paymentKey] = AtomicInteger(times)
    }

    /** 그 결제의 승인 요청이 오면 응답하기 전에 [hook]을 부른다. */
    fun onConfirm(paymentKey: String, hook: () -> Unit) {
        confirmHooks[paymentKey] = hook
    }

    /** 그 결제를 조회하면 응답하기 전에 [hook]을 부른다. 조회하는 동안의 서버 상태를 볼 때 쓴다. */
    fun onLookUp(paymentKey: String, hook: () -> Unit) {
        lookUpHooks[paymentKey] = hook
    }

    /** 그 결제를 취소하면 응답하기 전에 [hook]을 부른다. */
    fun onCancel(paymentKey: String, hook: () -> Unit) {
        cancelHooks[paymentKey] = hook
    }

    fun requestsFor(paymentKey: String): List<Recorded> = requests.filter { paymentKey in it.path || it.body["paymentKey"] == paymentKey }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val body = exchange.requestBody.readAllBytes().takeIf { it.isNotEmpty() }?.let { json.readValue<Map<String, Any?>>(it) }.orEmpty()
        val authorization = exchange.requestHeaders.getFirst("Authorization")
        val idempotencyKey = exchange.requestHeaders.getFirst("Idempotency-Key")
        requests += Recorded(exchange.requestMethod, path, authorization, idempotencyKey, body)
        val paymentKey = body["paymentKey"] as? String ?: path.removePrefix("/v1/payments/").removeSuffix("/cancel")
        val confirming = path == "/v1/payments/confirm"
        when {
            exchange.requestMethod == "GET" -> send(exchange, if (outages[paymentKey] == false) SERVER_ERROR else lookUp(paymentKey))
            confirming || path.endsWith("/cancel") -> post(exchange, "$authorization $path $idempotencyKey", paymentKey, body, confirming)
            else -> send(exchange, error(404, "NOT_FOUND", "없는 API"))
        }
    }

    private fun post(exchange: HttpExchange, replayKey: String, paymentKey: String, body: Map<String, Any?>, confirming: Boolean) {
        val busy = if (confirming) busyConfirms[paymentKey] else busyCancels[paymentKey]
        if ((busy?.getAndDecrement() ?: 0) > 0 || !processing.add(replayKey)) {
            return send(exchange, error(409, "IDEMPOTENT_REQUEST_PROCESSING", "이전 멱등 요청이 처리중입니다."))
        }
        val replayed = replies[replayKey]
        val reply =
            try {
                replayed ?: (if (confirming) confirm(paymentKey, body) else cancel(paymentKey, body)).also { replies[replayKey] = it }
            } finally {
                // 답을 받은 쪽이 곧바로 다시 보내도 처리 중이 아니도록 보내기 전에 뺀다.
                processing -= replayKey
            }
        if (confirming && lostReplies.remove(paymentKey)) return
        val truncated = confirming && replayed == null && paymentKey.startsWith("truncated_")
        send(exchange, if (truncated) Reply(200, "{\"paymentKey\":".toByteArray(), JSON) else reply)
    }

    private fun confirm(paymentKey: String, body: Map<String, Any?>): Reply {
        val orderId = body["orderId"] as String
        val amount = (body["amount"] as Number).toLong()
        val issued = payments.putIfAbsent(paymentKey, inProgress(paymentKey, orderId, amount))
        if (issued != null) {
            when (issued["status"]) {
                "IN_PROGRESS" -> Unit
                "EXPIRED" -> {
                    payments[paymentKey] = issued + ("status" to "ABORTED")
                    return error(400, "EXPIRED_PAYMENT", "결제 시간이 만료되었습니다.")
                }
                "ABORTED" -> return error(404, "NOT_FOUND_PAYMENT_SESSION", "결제 시간이 만료되어 결제 진행 데이터가 존재하지 않습니다.")
                else -> return error(400, "ALREADY_PROCESSED_PAYMENT", "이미 처리된 결제 입니다.")
            }
            if (issued["orderId"] != orderId || issued["totalAmount"] != amount) return error(403, "FORBIDDEN_REQUEST", "허용되지 않은 요청입니다.")
        }
        if (outages[paymentKey] == false) return SERVER_ERROR
        confirmHooks[paymentKey]?.invoke()
        if (paymentKey.startsWith("slow_")) Thread.sleep(SLOW_MILLIS)
        val (status, method) = if (paymentKey.startsWith("vbank_")) "WAITING_FOR_DEPOSIT" to "가상계좌" else "DONE" to "카드"
        return when {
            paymentKey.startsWith("garbled_") -> Reply(400, "<html>Bad Request</html>".toByteArray(), "text/html")
            paymentKey.startsWith("down_") || paymentKey.startsWith("blackhole_") -> SERVER_ERROR
            paymentKey.startsWith("fail_") -> {
                payments[paymentKey] = payments.getValue(paymentKey) + ("status" to "ABORTED")
                error(403, "REJECT_CARD_PAYMENT", "한도초과 혹은 잔액부족으로 결제에 실패했습니다.")
            }
            else -> ok(payment(paymentKey, orderId, amount, status, method).also { payments[paymentKey] = it })
        }
    }

    private fun lookUp(paymentKey: String): Reply {
        lookUpHooks[paymentKey]?.invoke()
        return when {
            paymentKey.startsWith("garbled_") -> Reply(403, "<html>Forbidden</html>".toByteArray(), "text/html")
            paymentKey.startsWith("blackhole_") -> SERVER_ERROR
            else -> payments[paymentKey]?.let(::ok) ?: NOT_FOUND
        }
    }

    private fun cancel(paymentKey: String, body: Map<String, Any?>): Reply {
        if (outages.containsKey(paymentKey)) return SERVER_ERROR
        cancelHooks[paymentKey]?.invoke()
        val payment = payments[paymentKey] ?: return NOT_FOUND
        return when {
            body["cancelReason"] == null -> error(400, "INVALID_REQUEST", "잘못된 요청입니다.")
            payment["status"] == "CANCELED" || paymentKey.startsWith("precanceled_") -> error(400, "ALREADY_CANCELED_PAYMENT", "이미 취소된 결제 입니다.")
            payment["status"] !in CANCELABLE || (paymentKey.startsWith("norefund_") && paymentKey !in refundable) ->
                error(403, "NOT_CANCELABLE_PAYMENT", "취소 할 수 없는 결제 입니다.")
            else -> ok((payment + ("status" to "CANCELED")).also { payments[paymentKey] = it })
        }
    }

    /** 결제창에서 인증했지만 승인하지 않은 결제. 결제수단, 승인 시각, 영수증은 null이다. */
    private fun inProgress(paymentKey: String, orderId: String, amount: Long): Map<String, Any?> =
        mapOf("paymentKey" to paymentKey, "orderId" to orderId, "status" to "IN_PROGRESS", "totalAmount" to amount)

    /** `bare_` 결제는 결제수단, 승인 시각, 영수증을 빼고 답한다. 토스 응답에서 이 필드는 빠질 수 있다. */
    private fun payment(paymentKey: String, orderId: String, amount: Long, status: String, method: String): Map<String, Any?> =
        mapOf("paymentKey" to paymentKey, "orderId" to orderId, "status" to status, "totalAmount" to amount) +
            if (paymentKey.startsWith("bare_")) {
                emptyMap()
            } else {
                mapOf(
                    "method" to method,
                    "approvedAt" to OffsetDateTime.now(ZoneOffset.ofHours(9)).withNano(0).toString(),
                    "receipt" to mapOf("url" to "https://dashboard.tosspayments.com/receipt/redirection?transactionId=$paymentKey"),
                )
            }

    private fun ok(payment: Map<String, Any?>) = Reply(200, json.writeValueAsBytes(payment), JSON)

    private fun send(exchange: HttpExchange, reply: Reply) {
        exchange.responseHeaders.add("Content-Type", reply.contentType)
        runCatching {
            exchange.sendResponseHeaders(reply.status, reply.bytes.size.toLong())
            exchange.responseBody.write(reply.bytes)
        }
    }

    override fun destroy() = server.stop(0)

    companion object {
        /** 테스트의 읽기 타임아웃([FakeTossConfiguration])보다 길다. */
        const val SLOW_MILLIS = 1_500L
        private const val JSON = "application/json"
        const val CLIENT_KEY = "test_gck_fake_client_key"
        const val SECRET_KEY = "test_gsk_fake_secret_key"
        private val CANCELABLE = setOf("DONE", "WAITING_FOR_DEPOSIT")
        private val SERVER_ERROR = error(500, "FAILED_INTERNAL_SYSTEM_PROCESSING", "내부 시스템 처리 작업이 실패했습니다.")
        private val NOT_FOUND = error(404, "NOT_FOUND_PAYMENT", "존재하지 않는 결제 정보 입니다.")

        private fun error(status: Int, code: String, message: String) = Reply(status, """{"code":"$code","message":"$message"}""".toByteArray(), JSON)
    }
}

/** [FakeTossServer]를 띄우고 토스 클라이언트가 그쪽을 부르게 한다. 읽기 타임아웃을 짧게 둔다. */
@TestConfiguration(proxyBeanMethods = false)
class FakeTossConfiguration {

    @Bean
    fun fakeTossServer() = FakeTossServer()

    @Bean
    fun fakeTossProperties(server: FakeTossServer) =
        DynamicPropertyRegistrar { registry ->
            registry.add("spring.http.serviceclient.toss.base-url", server::baseUrl)
            registry.add("spring.http.serviceclient.toss.read-timeout") { "500ms" }
            registry.add("toss.client-key") { FakeTossServer.CLIENT_KEY }
            registry.add("toss.secret-key") { FakeTossServer.SECRET_KEY }
            registry.add("toss.processing-backoff") { "10ms" }
        }
}
