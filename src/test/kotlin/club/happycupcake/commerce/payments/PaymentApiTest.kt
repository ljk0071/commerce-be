package club.happycupcake.commerce.payments

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.orders.controller.dto.request.ConfirmPaymentRequest
import club.happycupcake.commerce.orders.service.IdempotencyRecords
import club.happycupcake.commerce.orders.service.IdempotentOperation
import club.happycupcake.commerce.orders.service.OrderExpiry
import club.happycupcake.commerce.orders.service.OrderNotFoundException
import club.happycupcake.commerce.payments.service.PaymentService
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.payments.toss.TossPaymentsApi
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.FakeTossServer
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import com.zaxxer.hikari.HikariDataSource
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.sql.DataSource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatExceptionOfType
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult
import org.springframework.transaction.support.TransactionTemplate

/** 토스페이먼츠 결제. 규칙은 BACKEND_GUIDE "토스페이먼츠 결제"를 따른다. 토스는 [FakeTossServer]가 흉내 낸다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class, FakeTossConfiguration::class)
class PaymentApiTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val toss: FakeTossServer,
    @Autowired private val tossApi: TossPaymentsApi,
    @Autowired private val expiry: OrderExpiry,
    @Autowired private val paymentService: PaymentService,
    @Autowired private val idempotencyRecords: IdempotencyRecords,
    @Autowired private val transactionTemplate: TransactionTemplate,
    @Autowired private val dataSource: DataSource,
    @Autowired private val jdbc: JdbcTemplate,
) {

    /** 주문 하나와 결제창에 넘길 값. */
    private data class Placed(val user: SignedIn, val orderId: UUID, val tossOrderId: String, val amount: Long)

    @Test
    fun `결제창 값은 주문에서 만들고 customerKey는 사용자마다 같다`() {
        val placed = place(names = listOf("울 코트", "니트 머플러", "양말"))

        val first = checkout(placed)
        val again = checkout(placed)

        assertThat(first).hasStatus(HttpStatus.OK)
        val body = first.response.contentAsString
        assertThat(JsonPath.read<String>(body, "$.clientKey")).isEqualTo(FakeTossServer.CLIENT_KEY)
        assertThat(JsonPath.read<String>(body, "$.orderName")).isEqualTo("울 코트 외 2건")
        assertThat(JsonPath.read<String>(body, "$.tossOrderId")).matches("^[A-Za-z0-9_-]{6,64}$").isEqualTo(placed.tossOrderId)
        assertThat(JsonPath.read<Number>(body, "$.amount.amount").toLong()).isEqualTo(placed.amount)
        assertThat(JsonPath.read<String>(body, "$.customerName")).isEqualTo("회원")
        assertThat(JsonPath.read<String>(body, "$.customerEmail")).endsWith("@example.com")
        val customerKey = JsonPath.read<String>(body, "$.customerKey")
        assertThat(UUID.fromString(customerKey)).isNotNull()
        assertThat(JsonPath.read<String>(again.response.contentAsString, "$.customerKey")).isEqualTo(customerKey)
        val dueAt = jdbc.queryForObject("select payment_due_at from orders where id = ?", java.sql.Timestamp::class.java, placed.orderId)!!.toInstant()
        assertThat(OffsetDateTime.parse(JsonPath.read(body, "$.paymentDueAt")).toInstant()).isEqualTo(dueAt)
        assertThat(body).doesNotContain(FakeTossServer.SECRET_KEY)
    }

    @Test
    fun `주문한 뒤 탈퇴한 사용자의 주문은 결제창을 열 수 없다`() {
        val placed = place()
        jdbc.update("update users set deleted_at = now() where id = ?", placed.user.userId)

        assertThatExceptionOfType(OrderNotFoundException::class.java).isThrownBy { paymentService.startCheckout(placed.user.userId, placed.orderId) }
    }

    @Test
    fun `취소했거나 기한이 지난 주문은 결제창을 열 수 없다(기한이 지난 주문은 먼저 취소된다)`() {
        val cancelled = place()
        assertThat(mvc.post().uri("/api/v1/orders/{id}/cancel", cancelled.orderId).signedIn(cancelled.user).exchange()).hasStatus(HttpStatus.OK)
        val expired = place()
        jdbc.update("update orders set payment_due_at = now() - interval '1 second' where id = ?", expired.orderId)

        for ((placed, detail) in listOf(cancelled to "취소된 주문은 결제할 수 없습니다.", expired to "취소된 주문은 결제할 수 없습니다.")) {
            val result = checkout(placed)
            assertThat(result).hasStatus(HttpStatus.CONFLICT)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ORDER_NOT_PAYABLE")
            assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo(detail)
        }
    }

    @Test
    fun `승인되면 PAID가 되고 결제 정보를 준다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"

        val result = confirm(placed, paymentKey)

        assertThat(result).hasStatus(HttpStatus.OK)
        val json = assertThat(result).bodyJson()
        json.extractingPath("$.status").isEqualTo("PAID")
        json.extractingPath("$.allowedActions").asArray().containsExactly("CANCEL")
        json.extractingPath("$.paymentDueAt").isNull()
        json.extractingPath("$.paidAt").isNotNull()
        json.extractingPath("$.payment.method").isEqualTo("카드")
        json.extractingPath("$.payment.approvedAt").isNotNull()
        json.extractingPath("$.payment.receiptUrl").asString().startsWith("https://dashboard.tosspayments.com/")

        val sent = toss.requestsFor(paymentKey).single()
        assertThat(sent.path).isEqualTo("/v1/payments/confirm")
        assertThat(sent.authorization).isEqualTo("Basic " + Base64.getEncoder().encodeToString("${FakeTossServer.SECRET_KEY}:".toByteArray()))
        assertThat(sent.idempotencyKey).isEqualTo(TossPayments.idempotencyKey("confirm", paymentKey))
        assertThat(sent.body).containsEntry("orderId", placed.tossOrderId).containsEntry("paymentKey", paymentKey)
        assertThat((sent.body["amount"] as Number).toLong()).isEqualTo(placed.amount)
        assertThat(get(placed)).bodyJson().extractingPath("$.payment.method").isEqualTo("카드")
    }

    @Test
    fun `같은 키로 다시 보내거나 새 키로 같은 paymentKey를 보내도 토스를 다시 부르지 않고 200이다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        val key = UUID.randomUUID()

        assertThat(confirm(placed, paymentKey, key)).hasStatus(HttpStatus.OK)
        assertThat(confirm(placed, paymentKey, key)).hasStatus(HttpStatus.OK)
        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.OK)

        assertThat(toss.requestsFor(paymentKey)).hasSize(1)
    }

    @Test
    fun `같은 키를 다른 본문에 쓰면 422이고, 결제한 주문을 다른 paymentKey로 결제하면 409다`() {
        val placed = place()
        val key = UUID.randomUUID()
        assertThat(confirm(placed, "pay_${UUID.randomUUID()}", key)).hasStatus(HttpStatus.OK)

        val reused = confirm(placed, "pay_${UUID.randomUUID()}", key)
        assertThat(reused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(reused).bodyJson().extractingPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED")

        val paidAgain = confirm(placed, "pay_${UUID.randomUUID()}")
        assertThat(paidAgain).hasStatus(HttpStatus.CONFLICT)
        assertThat(paidAgain).bodyJson().extractingPath("$.code").isEqualTo("ORDER_NOT_PAYABLE")
        assertThat(paidAgain).bodyJson().extractingPath("$.detail").isEqualTo("결제가 끝난 주문은 결제할 수 없습니다.")
    }

    @Test
    fun `금액이나 tossOrderId가 주문과 다르면 토스를 부르지 않고 422다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"

        val amount = confirm(placed.copy(amount = placed.amount - 1), paymentKey)
        val orderId = confirm(placed.copy(tossOrderId = "20261216-someoneelse"), paymentKey)

        for (result in listOf(amount, orderId)) {
            assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("PAYMENT_AMOUNT_MISMATCH")
        }
        assertThat(toss.requestsFor(paymentKey)).isEmpty()
        assertThat(get(placed)).bodyJson().extractingPath("$.status").isEqualTo("PENDING_PAYMENT")
    }

    @Test
    fun `토스가 거절하면 409 PAYMENT_REJECTED와 tossCode이고, 실패한 키로 다른 결제를 다시 보낼 수 있다`() {
        val placed = place()
        val key = UUID.randomUUID()
        val failed = "fail_${UUID.randomUUID()}"

        val result = confirm(placed, failed, key)

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("PAYMENT_REJECTED")
        assertThat(result).bodyJson().extractingPath("$.tossCode").isEqualTo("REJECT_CARD_PAYMENT")
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("한도초과 혹은 잔액부족으로 결제에 실패했습니다.")
        assertThat(get(placed)).bodyJson().extractingPath("$.status").isEqualTo("PENDING_PAYMENT")
        assertThat(paymentStatus(failed)).isEqualTo("REJECTED")

        assertThat(confirm(placed, "pay_${UUID.randomUUID()}", key)).hasStatus(HttpStatus.OK)
    }

    @Test
    fun `입금을 기다리는 결제는 토스에서 바로 취소하고 409 PAYMENT_REJECTED다`() {
        val placed = place()
        val paymentKey = "vbank_${UUID.randomUUID()}"

        val result = confirm(placed, paymentKey)

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.tossCode").isEqualTo("WAITING_FOR_DEPOSIT")
        val cancel = toss.requestsFor(paymentKey).single { it.path.endsWith("/cancel") }
        assertThat(cancel.idempotencyKey).isEqualTo(TossPayments.idempotencyKey("cancel", paymentKey))
        assertThat(get(placed)).bodyJson().extractingPath("$.status").isEqualTo("PENDING_PAYMENT")
    }

    @Test
    fun `입금을 기다리는 결제를 취소하지 못하면 거절로 끝내지 않고 정리 작업이 다시 조회해 취소한다`() {
        val placed = place()
        val paymentKey = "vbank_${UUID.randomUUID()}"
        toss.outage(paymentKey, cancelOnly = true)

        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
        toss.recover(paymentKey)
        jdbc.update("update payments set attempted_at = now() - interval '5 minutes' where payment_key = ?", paymentKey)
        expiry.settle(jdbc.queryForObject("select id from payments where payment_key = ?", UUID::class.java, paymentKey)!!)

        assertThat(paymentStatus(paymentKey)).isEqualTo("REJECTED")
        assertThat(tossApi.get(paymentKey).status).isEqualTo("CANCELED")
        assertThat(get(placed)).bodyJson().extractingPath("$.status").isEqualTo("PENDING_PAYMENT")
    }

    @Test
    fun `타임아웃 뒤에도 토스가 승인을 처리 중이면 500이고, 승인이 끝난 뒤 같은 요청을 다시 보내면 PAID다`() {
        val placed = place()
        val paymentKey = "slow_${UUID.randomUUID()}"

        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
        while (tossApi.get(paymentKey).status == "IN_PROGRESS") Thread.sleep(50)
        val result = confirm(placed, paymentKey)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("PAID")
        val confirms = toss.requestsFor(paymentKey).filter { it.path == "/v1/payments/confirm" }
        assertThat(confirms).hasSize(3).extracting<String?> { it.idempotencyKey }.containsOnly(TossPayments.idempotencyKey("confirm", paymentKey))
        assertThat(paymentStatus(paymentKey)).isEqualTo("DONE")
    }

    @Test
    fun `승인 응답 본문이 중간에 끊기면 같은 키로 다시 보내 첫 응답을 받는다`() {
        val placed = place()
        val paymentKey = "truncated_${UUID.randomUUID()}"

        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.OK)

        assertThat(toss.requestsFor(paymentKey).map { it.method }).containsExactly("POST", "POST")
        assertThat(paymentStatus(paymentKey)).isEqualTo("DONE")
    }

    @Test
    fun `토스 5xx 뒤 조회한 결제가 아직 승인 전이면 다시 보내도 500이고, 토스에서 만료된 뒤 거절로 정리한다`() {
        val placed = place()
        val paymentKey = "down_${UUID.randomUUID()}"

        // 토스는 같은 키에 처음 5xx를 그대로 돌려준다.
        repeat(2) { assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR) }
        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
        toss.approved(paymentKey, placed.tossOrderId, placed.amount, status = "EXPIRED")
        jdbc.update("update payments set attempted_at = now() - interval '5 minutes' where payment_key = ?", paymentKey)
        expiry.settle(jdbc.queryForObject("select id from payments where payment_key = ?", UUID::class.java, paymentKey)!!)

        assertThat(paymentStatus(paymentKey)).isEqualTo("REJECTED")
        assertThat(get(placed)).bodyJson().extractingPath("$.status").isEqualTo("PENDING_PAYMENT")
    }

    @Test
    fun `다시 보내고 조회해도 결과를 모르면 500이고 승인 시도는 CONFIRMING으로 남고 키는 남지 않는다`() {
        val placed = place()
        val paymentKey = "blackhole_${UUID.randomUUID()}"
        val key = UUID.randomUUID()

        val result = confirm(placed, paymentKey, key)

        assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INTERNAL_ERROR")
        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
        assertThat(jdbc.queryForObject("select count(*) from idempotency_record where idempotency_key = ?", Int::class.java, key)).isZero()
    }

    @Test
    fun `기한이 지난 주문은 토스를 부르지 않고 409이고, 남의 주문은 404다`() {
        val expired = place()
        jdbc.update("update orders set payment_due_at = now() - interval '1 second' where id = ?", expired.orderId)
        val paymentKey = "pay_${UUID.randomUUID()}"

        val result = confirm(expired, paymentKey)
        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ORDER_NOT_PAYABLE")
        assertThat(toss.requestsFor(paymentKey)).isEmpty()

        val placed = place()
        assertThat(confirm(placed.copy(user = users.signUp()), "pay_${UUID.randomUUID()}")).hasStatus(HttpStatus.NOT_FOUND)
        assertThat(checkout(placed.copy(user = users.signUp()))).hasStatus(HttpStatus.NOT_FOUND)
    }

    @Test
    fun `Idempotency-Key가 없거나 본문이 형식에 맞지 않으면 400이다`() {
        val placed = place()
        val missing = mvc.post().uri("/api/v1/orders/{id}/payment/confirm", placed.orderId).signedIn(placed.user)
            .contentType(MediaType.APPLICATION_JSON).content(body("pay_x", placed.tossOrderId, placed.amount)).exchange()
        assertThat(missing).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(missing).bodyJson().extractingPath("$.errors[0].field").isEqualTo("Idempotency-Key")

        val cases = listOf(
            "paymentKey" to body("", placed.tossOrderId, placed.amount),
            "paymentKey" to body("k".repeat(201), placed.tossOrderId, placed.amount),
            "tossOrderId" to body("pay_x", "bad id!", placed.amount),
            "amount" to body("pay_x", placed.tossOrderId, -1),
        )
        for ((field, content) in cases) {
            val result = mvc.post().uri("/api/v1/orders/{id}/payment/confirm", placed.orderId).signedIn(placed.user)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON).content(content).exchange()
            assertThat(result).describedAs(content).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).describedAs(content).bodyJson().extractingPath("$.errors[0].field").isEqualTo(field)
        }
    }

    @Test
    fun `같은 결제를 동시에 여러 번 승인해도 토스는 한 번만 부른다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        val request = ConfirmPaymentRequest(paymentKey = paymentKey, tossOrderId = placed.tossOrderId, amount = placed.amount)

        val pool = Executors.newFixedThreadPool(4)
        try {
            pool.invokeAll((1..4).map { Callable { paymentService.confirm(placed.user.userId, placed.orderId, UUID.randomUUID(), request) } })
                .forEach { assertThat(it.get().status.value).isEqualTo("PAID") }
        } finally {
            pool.shutdown()
        }

        assertThat(toss.requestsFor(paymentKey)).hasSize(1)
    }

    @Test
    fun `토스에 승인을 요청하는 동안 커넥션을 쥐지 않는다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        val held = CopyOnWriteArrayList<Int>()
        toss.onConfirm(paymentKey) { held += dataSource.unwrap(HikariDataSource::class.java).hikariPoolMXBean.activeConnections }

        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.OK)

        assertThat(held).containsExactly(0)
    }

    @Test
    fun `커넥션 풀보다 많은 주문을 동시에 승인해도 모두 결제된다`() {
        val poolSize = dataSource.unwrap(HikariDataSource::class.java).maximumPoolSize
        val confirms =
            (1..poolSize * 2).map {
                val placed = place()
                val paymentKey = "pay_${UUID.randomUUID()}"
                toss.onConfirm(paymentKey) { Thread.sleep(100) }
                Callable {
                    val request = ConfirmPaymentRequest(paymentKey = paymentKey, tossOrderId = placed.tossOrderId, amount = placed.amount)
                    paymentService.confirm(placed.user.userId, placed.orderId, UUID.randomUUID(), request).status.value
                }
            }

        val statuses = Executors.newVirtualThreadPerTaskExecutor().use { pool -> pool.invokeAll(confirms).map { it.get() } }

        assertThat(statuses).containsOnly("PAID")
    }

    @Test
    fun `서버가 승인 도중에 멈춰 키만 남은 요청은 같은 키로 다시 보내면 처음부터 처리한다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        val key = UUID.randomUUID()
        val request = ConfirmPaymentRequest(paymentKey = paymentKey, tossOrderId = placed.tossOrderId, amount = placed.amount)
        transactionTemplate.executeWithoutResult {
            idempotencyRecords.claim(placed.user.userId, key, IdempotentOperation.CONFIRM_PAYMENT, idempotencyRecords.hash(placed.orderId, request))
        }

        assertThat(confirm(placed, paymentKey, key)).hasStatus(HttpStatus.OK)
        assertThat(confirm(placed, paymentKey, key)).hasStatus(HttpStatus.OK)

        assertThat(toss.requestsFor(paymentKey)).hasSize(1)
    }

    @Test
    fun `상품 하나짜리 주문의 결제창 주문명은 그 상품명이다`() {
        assertThat(checkout(place())).bodyJson().extractingPath("$.orderName").isEqualTo("울 코트")
    }

    @Test
    fun `주문 생성에 쓴 Idempotency-Key를 결제 승인에 쓰거나 그 반대로 쓰면 422다`() {
        val placed = place()
        val product = data.product(data.category(), name = "니트", price = 20_000)
        mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(placed.user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange()
        val orderKey = UUID.randomUUID()
        val order =
            mvc.post().uri("/api/v1/orders").signedIn(placed.user).header("Idempotency-Key", orderKey.toString())
                .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        val paymentKey = UUID.randomUUID()
        assertThat(confirm(placed, "pay_${UUID.randomUUID()}", paymentKey)).hasStatus(HttpStatus.OK)

        val confirmWithOrderKey = confirm(placed, "pay_${UUID.randomUUID()}", orderKey)
        val orderWithPaymentKey =
            mvc.post().uri("/api/v1/orders").signedIn(placed.user).header("Idempotency-Key", paymentKey.toString())
                .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()

        assertThat(order).hasStatus(HttpStatus.CREATED)
        for (result in listOf(confirmWithOrderKey, orderWithPaymentKey)) {
            assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED")
        }
    }

    @Test
    fun `다른 주문에서 쓴 paymentKey로 결제하면 토스를 부르지 않고 422다`() {
        val first = place()
        val second = place()
        val paymentKey = "fail_${UUID.randomUUID()}"
        assertThat(confirm(first, paymentKey)).hasStatus(HttpStatus.CONFLICT)

        val result = confirm(second, paymentKey)

        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("PAYMENT_AMOUNT_MISMATCH")
        assertThat(toss.requestsFor(paymentKey)).hasSize(1)
    }

    @Test
    fun `토스 응답에 결제수단·승인 시각·영수증이 없으면 기타, 받은 시각, 영수증 없음으로 적는다`() {
        val placed = place()

        val result = confirm(placed, "bare_${UUID.randomUUID()}")

        assertThat(result).hasStatus(HttpStatus.OK)
        val json = assertThat(result).bodyJson()
        json.extractingPath("$.payment.method").isEqualTo("기타")
        json.extractingPath("$.payment.approvedAt").isNotNull()
        assertThat(JsonPath.read<Any?>(result.response.contentAsString, "$.payment.receiptUrl")).isNull()
    }

    @Test
    fun `결과를 모르던 승인이 취소할 때 승인으로 확인되면 환불하고, 토스가 결제수단을 주지 않았으면 기타로 적는다`() {
        val placed = place()
        val paymentKey = "bare_${UUID.randomUUID()}"
        toss.outage(paymentKey)
        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        toss.recover(paymentKey)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount)

        val cancelled = mvc.post().uri("/api/v1/orders/{id}/cancel", placed.orderId).signedIn(placed.user).exchange()

        assertThat(cancelled).hasStatus(HttpStatus.OK)
        assertThat(cancelled).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(jdbc.queryForMap("select status, method, receipt_url from payments where payment_key = ?", paymentKey))
            .containsEntry("status", "CANCELLED").containsEntry("method", "기타").containsEntry("receipt_url", null)
    }

    @Test
    fun `기한이 지났는데 승인 결과를 몰라 취소하지 못한 주문은 결제 기한이 지났다고 거절한다`() {
        val placed = place()
        assertThat(confirm(placed, "blackhole_${UUID.randomUUID()}")).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        jdbc.update("update orders set payment_due_at = now() - interval '1 second' where id = ?", placed.orderId)

        val result = checkout(placed)

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("결제 기한이 지난 주문은 결제할 수 없습니다.")
    }

    private fun place(names: List<String> = listOf("울 코트")): Placed {
        val user = users.signUp()
        val category = data.category()
        for (name in names) {
            val product = data.product(category, name = name, price = 20_000)
            assertThat(
                mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user)
                    .contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange(),
            ).hasStatus(HttpStatus.OK)
        }
        val order = mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        assertThat(order).hasStatus(HttpStatus.CREATED)
        val orderBody = order.response.contentAsString
        val orderId = UUID.fromString(JsonPath.read<String>(orderBody, "$.id"))
        val tossOrderId = jdbc.queryForObject("select toss_order_id from orders where id = ?", String::class.java, orderId)!!
        return Placed(user, orderId, tossOrderId, JsonPath.read<Number>(orderBody, "$.total.amount").toLong())
    }

    private fun checkout(placed: Placed): MvcTestResult =
        mvc.post().uri("/api/v1/orders/{id}/payment/checkout", placed.orderId).signedIn(placed.user).exchange()

    private fun confirm(placed: Placed, paymentKey: String, key: UUID = UUID.randomUUID()): MvcTestResult =
        mvc.post().uri("/api/v1/orders/{id}/payment/confirm", placed.orderId).signedIn(placed.user).header("Idempotency-Key", key.toString())
            .contentType(MediaType.APPLICATION_JSON).content(body(paymentKey, placed.tossOrderId, placed.amount)).exchange()

    private fun get(placed: Placed): MvcTestResult = mvc.get().uri("/api/v1/orders/{id}", placed.orderId).signedIn(placed.user).exchange()

    private fun paymentStatus(paymentKey: String): String? =
        jdbc.queryForList("select status from payments where payment_key = ?", String::class.java, paymentKey).singleOrNull()

    private fun body(paymentKey: String, tossOrderId: String, amount: Long) =
        """{"paymentKey":"$paymentKey","tossOrderId":"$tossOrderId","amount":$amount}"""

    private companion object {
        const val ADDRESS_BODY =
            """{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}"""
    }
}
