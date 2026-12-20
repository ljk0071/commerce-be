package club.happycupcake.commerce.payments

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.common.UuidV7
import club.happycupcake.commerce.orders.service.OrderExpiry
import club.happycupcake.commerce.orders.service.OrderService
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.FakeTossServer
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import com.zaxxer.hikari.HikariDataSource
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.sql.DataSource
import org.assertj.core.api.Assertions.assertThat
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

/** 결제한 주문의 취소와 환불(BACKEND_GUIDE "결제한 주문 취소와 환불"). 토스는 [FakeTossServer]가 흉내 낸다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class, FakeTossConfiguration::class)
class OrderRefundApiTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val toss: FakeTossServer,
    @Autowired private val orderService: OrderService,
    @Autowired private val expiry: OrderExpiry,
    @Autowired private val dataSource: DataSource,
    @Autowired private val jdbc: JdbcTemplate,
) {

    private data class Paid(val user: SignedIn, val orderId: UUID, val paymentKey: String, val product: Product)

    @Test
    fun `결제한 주문을 취소하면 토스로 전액 환불하고 CANCELLED가 되고 재고가 돌아온다`() {
        val paid = pay("pay_")

        val result = cancel(paid)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(result).bodyJson().extractingPath("$.paidAt").isNotNull()
        assertThat(result).bodyJson().extractingPath("$.cancelledAt").isNotNull()
        assertThat(result).bodyJson().extractingPath("$.payment.method").isEqualTo("카드")
        assertThat(stock(paid.product)).isEqualTo(10)
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("CANCELLED")

        val refund = toss.requestsFor(paid.paymentKey).single { it.path.endsWith("/cancel") }
        assertThat(refund.path).isEqualTo("/v1/payments/${paid.paymentKey}/cancel")
        assertThat(refund.idempotencyKey).isEqualTo(TossPayments.idempotencyKey("cancel", paid.paymentKey))
        assertThat(refund.body).containsEntry("cancelReason", "구매자 요청 취소").doesNotContainKey("cancelAmount")
    }

    @Test
    fun `환불이 실패하면 500이고 주문은 PAID, 재고와 결제도 그대로다`() {
        val paid = pay("norefund_")

        val result = cancel(paid)

        assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INTERNAL_ERROR")
        assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("환불")
        assertThat(get(paid)).bodyJson().extractingPath("$.status").isEqualTo("PAID")
        assertThat(stock(paid.product)).isEqualTo(9)
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("DONE")
    }

    @Test
    fun `토스가 한 번 거절한 환불도 다시 취소하면 새로 요청해 환불한다`() {
        val paid = pay("norefund_")
        assertThat(cancel(paid)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        toss.allowRefund(paid.paymentKey)

        assertThat(cancel(paid)).hasStatus(HttpStatus.OK)

        assertThat(get(paid)).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("CANCELLED")
        assertThat(stock(paid.product)).isEqualTo(10)
    }

    @Test
    fun `환불된 뒤 주문 취소를 커밋하지 못하면 정리 작업이 같은 토스 키로 확인하고 주문 취소와 재고 반환까지 끝낸다`() {
        val paid = pay("pay_")
        // 재고를 돌려줄 때 integer 범위를 넘어, 토스 환불이 성공한 뒤의 커밋만 실패한다.
        jdbc.update("update products set stock_quantity = 2147483647 where id = ?", paid.product.id)

        assertThat(cancel(paid).response.status).isGreaterThanOrEqualTo(400)

        assertThat(toss.requestsFor(paid.paymentKey).filter { it.path.endsWith("/cancel") }).hasSize(1)
        assertThat(get(paid)).bodyJson().extractingPath("$.status").isEqualTo("PAID")
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("REFUNDING")
        jdbc.update("update products set stock_quantity = 9 where id = ?", paid.product.id)

        expiry.run()

        assertThat(get(paid)).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("CANCELLED")
        assertThat(stock(paid.product)).isEqualTo(10)
        assertThat(toss.requestsFor(paid.paymentKey).filter { it.path.endsWith("/cancel") }.map { it.idempotencyKey }.toSet())
            .containsExactly(TossPayments.idempotencyKey("cancel", paid.paymentKey))
    }

    @Test
    fun `환불 결과를 모르면 500이고, 다시 취소하면 환불을 확인해 주문을 취소한다`() {
        val paid = pay("pay_")
        toss.outage(paid.paymentKey, cancelOnly = true)

        val unknown = cancel(paid)

        assertThat(unknown).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(unknown).bodyJson().extractingPath("$.detail").asString().contains("환불이 확인되면 주문이 취소됩니다")
        assertThat(get(paid)).bodyJson().extractingPath("$.status").isEqualTo("PAID")
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("REFUNDING")
        toss.recover(paid.paymentKey)

        assertThat(cancel(paid)).hasStatus(HttpStatus.OK)
        assertThat(get(paid)).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(stock(paid.product)).isEqualTo(10)
    }

    @Test
    fun `토스에 환불을 요청하는 동안 커넥션을 쥐지 않는다`() {
        val paid = pay("pay_")
        val held = CopyOnWriteArrayList<Int>()
        toss.onCancel(paid.paymentKey) { held += dataSource.unwrap(HikariDataSource::class.java).hikariPoolMXBean.activeConnections }

        assertThat(cancel(paid)).hasStatus(HttpStatus.OK)

        assertThat(held).containsExactly(0)
    }

    @Test
    fun `토스에서 이미 취소된 결제는 환불된 것으로 보고 주문을 취소한다`() {
        val paid = pay("precanceled_")

        assertThat(cancel(paid)).hasStatus(HttpStatus.OK)
        assertThat(get(paid)).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("CANCELLED")
    }

    @Test
    fun `동시에 여러 번 취소해도 환불 요청과 재고 반환은 한 번이다`() {
        val paid = pay("pay_")

        val pool = Executors.newFixedThreadPool(4)
        try {
            pool.invokeAll((1..4).map { Callable { orderService.cancelOrder(paid.user.userId, paid.orderId) } }).forEach { it.get() }
        } finally {
            pool.shutdown()
        }

        assertThat(toss.requestsFor(paid.paymentKey).filter { it.path.endsWith("/cancel") }).hasSize(1)
        assertThat(stock(paid.product)).isEqualTo(10)
    }

    @Test
    fun `배송이 시작된 결제 주문은 환불하지 않고 409다`() {
        val paid = pay("pay_")
        jdbc.update("update orders set status = 'SHIPPED' where id = ?", paid.orderId)

        assertThat(cancel(paid)).hasStatus(HttpStatus.CONFLICT)
        assertThat(toss.requestsFor(paid.paymentKey).filter { it.path.endsWith("/cancel") }).isEmpty()
    }

    @Test
    fun `결과를 모르는 승인이 토스에서 승인됐으면 결제 대기 주문을 취소할 때 환불하고 취소한다`() {
        val pending = pendingWithUnknownApproval("pay_")
        toss.recover(pending.paymentKey)
        toss.approved(pending.paymentKey, pending.tossOrderId, pending.total)

        val result = cancel(pending.paid)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(paymentStatus(pending.paymentKey)).isEqualTo("CANCELLED")
        assertThat(toss.requestsFor(pending.paymentKey).filter { it.path.endsWith("/cancel") }).hasSize(1)
        assertThat(stock(pending.paid.product)).isEqualTo(10)
    }

    @Test
    fun `결과를 모르는 승인이 토스에서 만료됐으면 거절로 적고 결제 대기 주문을 취소한다`() {
        val pending = pendingWithUnknownApproval("pay_")
        toss.recover(pending.paymentKey)
        toss.approved(pending.paymentKey, pending.tossOrderId, pending.total, status = "EXPIRED")

        val result = cancel(pending.paid)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(paymentStatus(pending.paymentKey)).isEqualTo("REJECTED")
        assertThat(toss.requestsFor(pending.paymentKey).filter { it.path.endsWith("/cancel") }).isEmpty()
        assertThat(stock(pending.paid.product)).isEqualTo(10)
    }

    @Test
    fun `승인 결과를 아직 모르면 결제 대기 주문을 취소하지 않고 500이다`() {
        val pending = pendingWithUnknownApproval("pay_")

        val result = cancel(pending.paid)

        assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INTERNAL_ERROR")
        assertThat(get(pending.paid)).bodyJson().extractingPath("$.status").isEqualTo("PENDING_PAYMENT")
        assertThat(paymentStatus(pending.paymentKey)).isEqualTo("CONFIRMING")
        assertThat(stock(pending.paid.product)).isEqualTo(9)
    }

    @Test
    fun `결과를 모르던 승인이 승인됐는데 환불이 실패하면 500이고 주문은 PAID로 남는다`() {
        val pending = pendingWithUnknownApproval("norefund_")
        toss.recover(pending.paymentKey)
        toss.approved(pending.paymentKey, pending.tossOrderId, pending.total)

        val result = cancel(pending.paid)

        assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(get(pending.paid)).bodyJson().extractingPath("$.status").isEqualTo("PAID")
        assertThat(paymentStatus(pending.paymentKey)).isEqualTo("DONE")
        assertThat(stock(pending.paid.product)).isEqualTo(9)
    }

    @Test
    fun `토스가 환불을 아직 처리 중이라고 답하면 잠시 뒤 같은 키로 다시 보낸다`() {
        val paid = pay("pay_")
        toss.busyCancels(paid.paymentKey, 2)

        val result = cancel(paid)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("CANCELLED")
        val refunds = toss.requestsFor(paid.paymentKey).filter { it.path.endsWith("/cancel") }
        assertThat(refunds).hasSize(3)
        assertThat(refunds.map { it.idempotencyKey }.toSet()).containsExactly(TossPayments.idempotencyKey("cancel", paid.paymentKey))
    }

    @Test
    fun `승인된 결제가 둘이면 환불하지 않은 결제를 주문의 결제로 보고 환불한다`() {
        val refundedKey = "old_${UUID.randomUUID()}"
        val paid = pay("pay_") { orderId, tossOrderId, total -> refundedPayment(orderId, refundedKey, tossOrderId, total) }

        assertThat(get(paid)).bodyJson().extractingPath("$.payment.method").isEqualTo("카드")
        assertThat(cancel(paid)).hasStatus(HttpStatus.OK)

        assertThat(toss.requestsFor(paid.paymentKey).filter { it.path.endsWith("/cancel") }).hasSize(1)
        assertThat(paymentStatus(paid.paymentKey)).isEqualTo("CANCELLED")
    }

    private data class Pending(val paid: Paid, val paymentKey: String, val tossOrderId: String, val total: Long)

    /** 결제 대기 주문을 만들고, 토스가 응답하지 않아 결과를 모르는 승인 시도(CONFIRMING)를 남긴다. 토스는 [FakeTossServer.recover]까지 500이다. */
    private fun pendingWithUnknownApproval(prefix: String): Pending {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 10)
        val (orderId, tossOrderId, total) = order(user, product)
        val paymentKey = "$prefix${UUID.randomUUID()}"
        toss.outage(paymentKey)
        assertThat(confirm(user, orderId, paymentKey, tossOrderId, total)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
        return Pending(Paid(user, orderId, paymentKey, product), paymentKey, tossOrderId, total)
    }

    /** 먼저 승인되었다가 환불된 결제. 주문의 결제보다 먼저 들어간 행이다. */
    private fun refundedPayment(orderId: UUID, paymentKey: String, tossOrderId: String, total: Long) {
        jdbc.update(
            """
            insert into payments (id, order_id, payment_key, toss_order_id, amount, status, method, approved_at, attempted_at, version, created_at, updated_at)
            values (?, ?, ?, ?, ?, 'CANCELLED', '간편결제', now() - interval '10 minutes', now(), 0, now(), now())
            """.trimIndent(),
            UuidV7.generate(), orderId, paymentKey, tossOrderId, total,
        )
    }

    /** 재고 10개인 상품 하나를 주문하고 [prefix]로 시작하는 paymentKey로 결제한다. [beforePaying]은 결제하기 전에 부른다. */
    private fun pay(prefix: String, beforePaying: (UUID, String, Long) -> Unit = { _, _, _ -> }): Paid {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 10)
        val (orderId, tossOrderId, total) = order(user, product)
        beforePaying(orderId, tossOrderId, total)
        val paymentKey = "$prefix${UUID.randomUUID()}"
        assertThat(confirm(user, orderId, paymentKey, tossOrderId, total)).hasStatus(HttpStatus.OK)
        return Paid(user, orderId, paymentKey, product)
    }

    /** [product] 하나를 주문한다. 주문 id, tossOrderId, 결제 금액. */
    private fun order(user: SignedIn, product: Product): Triple<UUID, String, Long> {
        assertThat(
            mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange(),
        ).hasStatus(HttpStatus.OK)
        val order = mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        val orderId = UUID.fromString(JsonPath.read<String>(order.response.contentAsString, "$.id"))
        val total = JsonPath.read<Number>(order.response.contentAsString, "$.total.amount").toLong()
        val tossOrderId = jdbc.queryForObject("select toss_order_id from orders where id = ?", String::class.java, orderId)!!
        return Triple(orderId, tossOrderId, total)
    }

    private fun confirm(user: SignedIn, orderId: UUID, paymentKey: String, tossOrderId: String, total: Long): MvcTestResult =
        mvc.post().uri("/api/v1/orders/{id}/payment/confirm", orderId).signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content("""{"paymentKey":"$paymentKey","tossOrderId":"$tossOrderId","amount":$total}""").exchange()

    private fun cancel(paid: Paid): MvcTestResult = mvc.post().uri("/api/v1/orders/{id}/cancel", paid.orderId).signedIn(paid.user).exchange()

    private fun get(paid: Paid): MvcTestResult = mvc.get().uri("/api/v1/orders/{id}", paid.orderId).signedIn(paid.user).exchange()

    private fun stock(product: Product): Int = jdbc.queryForObject("select stock_quantity from products where id = ?", Int::class.java, product.id)!!

    private fun paymentStatus(paymentKey: String): String? =
        jdbc.queryForList("select status from payments where payment_key = ?", String::class.java, paymentKey).singleOrNull()

    private companion object {
        const val ADDRESS_BODY =
            """{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}"""
    }
}
