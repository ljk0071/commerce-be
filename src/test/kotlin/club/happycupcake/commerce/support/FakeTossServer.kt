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

/**
 * 토스페이먼츠 코어 API를 흉내 내는 HTTP 서버. 네트워크를 쓰지 않고 실제 HTTP로 응답하므로 타임아웃과 5xx도 시험할 수 있다.
 * paymentKey 접두사로 결과를 고른다.
 *
 * | 접두사        | 승인(confirm)                                   | 조회(GET)                 |
 * |---------------|-------------------------------------------------|---------------------------|
 * | `fail_`       | 400 `REJECT_CARD_PAYMENT`                       | 404                       |
 * | `vbank_`      | 200, `WAITING_FOR_DEPOSIT`                       | 그 결제                   |
 * | `slow_`       | 승인은 되지만 읽기 타임아웃보다 늦게 답한다      | `DONE`                    |
 * | `down_`       | 500                                             | 404 `NOT_FOUND_PAYMENT`   |
 * | `blackhole_`  | 500                                             | 500                       |
 * | `norefund_`   | 200, `DONE`. 취소는 403 `NOT_CANCELABLE_PAYMENT`  | 그 결제                   |
 * | `precanceled_`| 200, `DONE`. 취소는 400 `ALREADY_CANCELED_PAYMENT` | 그 결제                  |
 * | `bare_`       | 200, `DONE`. 결제수단, 승인 시각, 영수증이 없다     | 그 결제                   |
 * | `garbled_`    | 400, JSON이 아닌 본문                            | 403, JSON이 아닌 본문     |
 * | `truncated_`  | 승인은 되지만 본문이 중간에 끊긴다                  | 그 결제                   |
 * | `lost_`       | 승인은 되지만 본문이 끊기고, 다시 보내면 400         | 그 결제                   |
 * | 그 밖         | 200, `DONE`, 카드                                | 그 결제                   |
 *
 * POST는 실제 토스처럼 같은 Idempotency-Key에 처음 응답을 오류까지 그대로 돌려준다. 409 `IDEMPOTENT_REQUEST_PROCESSING`은 기억하지 않는다.
 *
 * 접두사와 따로 [outage], [allowRefund], [busyConfirms], [busyCancels], [onConfirm], [onLookUp], [onCancel]으로 paymentKey 하나의 응답을 바꿀 수 있다.
 */
class FakeTossServer : DisposableBean {

    data class Recorded(val method: String, val path: String, val authorization: String?, val idempotencyKey: String?, val body: Map<String, Any?>)

    private class Reply(val status: Int, val bytes: ByteArray, val contentType: String)

    private val json = JsonMapper.builder().build()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val payments = ConcurrentHashMap<String, Map<String, Any?>>()
    private val outages = ConcurrentHashMap<String, Boolean>()
    private val replies = ConcurrentHashMap<String, Reply>()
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
        val body = exchange.requestBody.readAllBytes().takeIf { it.isNotEmpty() }?.let { json.readValue(it, Map::class.java) as Map<String, Any?> }.orEmpty()
        requests += Recorded(exchange.requestMethod, path, exchange.requestHeaders.getFirst("Authorization"), exchange.requestHeaders.getFirst("Idempotency-Key"), body)
        val paymentKey = body["paymentKey"] as? String ?: path.removePrefix("/v1/payments/").removeSuffix("/cancel")
        val cancelling = path.endsWith("/cancel")
        outages[paymentKey]?.let { cancelOnly ->
            if (!cancelOnly || cancelling) return respond(exchange, 500, mapOf("code" to "FAILED_INTERNAL_SYSTEM_PROCESSING", "message" to "내부 시스템 처리 작업이 실패했습니다."))
        }
        val busy = if (cancelling) busyCancels[paymentKey] else busyConfirms[paymentKey].takeIf { path == "/v1/payments/confirm" }
        if ((busy?.getAndDecrement() ?: 0) > 0) {
            return send(exchange, Reply(409, json.writeValueAsBytes(mapOf("code" to "IDEMPOTENT_REQUEST_PROCESSING", "message" to "이전 요청을 처리중 입니다.")), JSON))
        }
        replayKey(exchange)?.let(replies::get)?.let { return send(exchange, it) }
        when {
            exchange.requestMethod == "POST" && path == "/v1/payments/confirm" -> confirm(exchange, body)
            exchange.requestMethod == "POST" && path.endsWith("/cancel") -> cancel(exchange, path.removePrefix("/v1/payments/").removeSuffix("/cancel"))
            exchange.requestMethod == "GET" && path.startsWith("/v1/payments/") -> lookUp(exchange, path.removePrefix("/v1/payments/"))
            else -> respond(exchange, 404, mapOf("code" to "NOT_FOUND", "message" to "없는 API"))
        }
    }

    private fun confirm(exchange: HttpExchange, body: Map<String, Any?>) {
        val paymentKey = body["paymentKey"] as String
        confirmHooks[paymentKey]?.invoke()
        when {
            paymentKey.startsWith("fail_") ->
                respond(exchange, 400, mapOf("code" to "REJECT_CARD_PAYMENT", "message" to "한도초과 혹은 잔액부족으로 결제에 실패했습니다."))
            paymentKey.startsWith("garbled_") -> respondText(exchange, 400, "<html>Bad Request</html>")
            paymentKey.startsWith("down_") || paymentKey.startsWith("blackhole_") ->
                respond(exchange, 500, mapOf("code" to "FAILED_INTERNAL_SYSTEM_PROCESSING", "message" to "내부 시스템 처리 작업이 실패했습니다."))
            paymentKey.startsWith("lost_") && payments.containsKey(paymentKey) ->
                respond(exchange, 400, mapOf("code" to "INVALID_REQUEST", "message" to "잘못된 요청입니다."))
            else -> {
                val waiting = paymentKey.startsWith("vbank_")
                val payment =
                    payment(
                        paymentKey,
                        body["orderId"] as String,
                        (body["amount"] as Number).toLong(),
                        if (waiting) "WAITING_FOR_DEPOSIT" else "DONE",
                        if (waiting) "가상계좌" else "카드",
                    )
                payments[paymentKey] = payment
                if (paymentKey.startsWith("slow_")) Thread.sleep(SLOW_MILLIS)
                val truncated = Reply(200, "{\"paymentKey\":".toByteArray(), JSON)
                if (paymentKey.startsWith("truncated_") || paymentKey.startsWith("lost_")) return send(exchange, truncated)
                respond(exchange, 200, payment)
            }
        }
    }

    private fun lookUp(exchange: HttpExchange, paymentKey: String) {
        lookUpHooks[paymentKey]?.invoke()
        val payment = payments[paymentKey]
        when {
            paymentKey.startsWith("garbled_") -> respondText(exchange, 403, "<html>Forbidden</html>")
            paymentKey.startsWith("blackhole_") -> respond(exchange, 500, mapOf("code" to "FAILED_INTERNAL_SYSTEM_PROCESSING", "message" to "내부 시스템 처리 작업이 실패했습니다."))
            payment == null -> respond(exchange, 404, mapOf("code" to "NOT_FOUND_PAYMENT", "message" to "존재하지 않는 결제 정보 입니다."))
            else -> respond(exchange, 200, payment)
        }
    }

    private fun cancel(exchange: HttpExchange, paymentKey: String) {
        cancelHooks[paymentKey]?.invoke()
        val payment = payments[paymentKey] ?: return respond(exchange, 404, mapOf("code" to "NOT_FOUND_PAYMENT", "message" to "존재하지 않는 결제 정보 입니다."))
        if (paymentKey.startsWith("norefund_") && paymentKey !in refundable) {
            return respond(exchange, 403, mapOf("code" to "NOT_CANCELABLE_PAYMENT", "message" to "취소 할 수 없는 결제 입니다."))
        }
        if (payment["status"] == "CANCELED" || paymentKey.startsWith("precanceled_")) {
            return respond(exchange, 400, mapOf("code" to "ALREADY_CANCELED_PAYMENT", "message" to "이미 취소된 결제 입니다."))
        }
        val cancelled = payment + ("status" to "CANCELED")
        payments[paymentKey] = cancelled
        respond(exchange, 200, cancelled)
    }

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

    private fun respond(exchange: HttpExchange, status: Int, body: Any) = respond(exchange, Reply(status, json.writeValueAsBytes(body), JSON))

    private fun respondText(exchange: HttpExchange, status: Int, body: String) = respond(exchange, Reply(status, body.toByteArray(), "text/html"))

    /** 처음 응답을 Idempotency-Key로 기억하고 보낸다. */
    private fun respond(exchange: HttpExchange, reply: Reply) {
        replayKey(exchange)?.let { replies.putIfAbsent(it, reply) }
        send(exchange, reply)
    }

    private fun replayKey(exchange: HttpExchange): String? =
        exchange.requestHeaders.getFirst("Idempotency-Key")?.let { "${exchange.requestMethod} ${exchange.requestURI.path} $it" }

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
