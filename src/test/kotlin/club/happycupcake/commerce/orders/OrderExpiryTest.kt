package club.happycupcake.commerce.orders

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.orders.service.OrderExpiry
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.FakeTossServer
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import java.time.OffsetDateTime
import java.util.UUID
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

/** 결제 기한 만료와 결과를 모르는 승인 정리(BACKEND_GUIDE "결제 기한 만료", "타임아웃과 응답을 못 받은 승인"). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class, FakeTossConfiguration::class)
class OrderExpiryTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val expiry: OrderExpiry,
    @Autowired private val toss: FakeTossServer,
    @Autowired private val jdbc: JdbcTemplate,
) {

    private data class Placed(val user: SignedIn, val orderId: Long, val product: Product, val tossOrderId: String, val amount: Long)

    @Test
    fun `기한이 지난 주문은 조회하기 전에 취소되고 취소 시각은 결제 기한이며 재고가 돌아온다`() {
        val placed = place()
        val dueAt = overdue(placed)

        val result = get(placed)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(result).bodyJson().extractingPath("$.allowedActions").asArray().isEmpty()
        assertThat(result).bodyJson().extractingPath("$.paymentDueAt").isNull()
        assertThat(OffsetDateTime.parse(JsonPath.read(result.response.contentAsString, "$.cancelledAt")).toInstant()).isEqualTo(dueAt.toInstant())
        assertThat(stock(placed.product)).isEqualTo(10)
    }

    @Test
    fun `목록을 보면 그 사용자의 기한 지난 주문이 모두 취소되고 다른 사용자의 주문은 그대로다`() {
        val first = place()
        val second = place(first.user)
        val others = place()
        listOf(first, second, others).forEach(::overdue)

        val list = mvc.get().uri("/api/v1/orders").signedIn(first.user).exchange()

        assertThat(list).bodyJson().extractingPath("$.content[*].status").asArray().containsOnly("CANCELLED")
        assertThat(status(others)).isEqualTo("PENDING_PAYMENT")
    }

    @Test
    fun `기한이 지난 주문에 결제를 보내면 토스를 부르지 않고 409이고 만료는 남는다`() {
        val placed = place()
        overdue(placed)
        val paymentKey = "pay_${UUID.randomUUID()}"

        val result = mvc.post().uri("/api/v1/orders/{id}/payment/confirm", placed.orderId).signedIn(placed.user)
            .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
            .content("""{"paymentKey":"$paymentKey","tossOrderId":"${placed.tossOrderId}","amount":${placed.amount}}""").exchange()

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ORDER_NOT_PAYABLE")
        assertThat(toss.requestsFor(paymentKey)).isEmpty()
        assertThat(status(placed)).isEqualTo("CANCELLED")
        assertThat(stock(placed.product)).isEqualTo(10)
    }

    @Test
    fun `기한이 지난 주문을 취소하면 200이고 재고는 한 번만 돌아온다`() {
        val placed = place()
        overdue(placed)

        val result = mvc.post().uri("/api/v1/orders/{id}/cancel", placed.orderId).signedIn(placed.user).exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(stock(placed.product)).isEqualTo(10)
    }

    @Test
    fun `예약 작업은 기한이 지난 주문만 취소한다`() {
        val overdue = place()
        val fresh = place()
        overdue(overdue)

        expiry.run()

        assertThat(status(overdue)).isEqualTo("CANCELLED")
        assertThat(status(fresh)).isEqualTo("PENDING_PAYMENT")
        assertThat(stock(overdue.product)).isEqualTo(10)
    }

    @Test
    fun `기한이 지났어도 승인 중인 결제가 토스에서 승인됐으면 취소하지 않고 PAID로 적는다`() {
        val placed = place()
        overdue(placed)
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 0)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount)

        expiry.run()

        assertThat(status(placed)).isEqualTo("PAID")
        assertThat(paymentStatus(paymentKey)).isEqualTo("DONE")
        assertThat(stock(placed.product)).isEqualTo(9)
        assertThat(get(placed)).bodyJson().extractingPath("$.payment.method").isEqualTo("간편결제")
    }

    @Test
    fun `기한이 지났고 승인 중인 결제가 토스에 없으면 거절로 적고 주문을 취소한다`() {
        val placed = place()
        overdue(placed)
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 0)

        expiry.run()

        assertThat(status(placed)).isEqualTo("CANCELLED")
        assertThat(paymentStatus(paymentKey)).isEqualTo("REJECTED")
    }

    @Test
    fun `승인 여부를 아직 모르면 기한이 지나도 주문을 취소하지 않고 다음 번으로 미룬다`() {
        val placed = place()
        overdue(placed)
        val paymentKey = "blackhole_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 0)

        expiry.run()

        assertThat(status(placed)).isEqualTo("PENDING_PAYMENT")
        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
        assertThat(stock(placed.product)).isEqualTo(9)
    }

    @Test
    fun `오래 남은 승인 시도는 토스에 조회해 승인됐으면 주문을 PAID로 적는다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 5)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount)

        expiry.run()

        assertThat(status(placed)).isEqualTo("PAID")
        assertThat(paymentStatus(paymentKey)).isEqualTo("DONE")
    }

    @Test
    fun `막 시작한 승인 시도는 진행 중일 수 있으므로 건드리지 않는다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 0)

        expiry.run()

        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
        assertThat(toss.requestsFor(paymentKey)).isEmpty()
    }

    @Test
    fun `이미 취소된 주문의 결제가 뒤늦게 승인됐으면 바로 환불한다`() {
        val placed = place()
        assertThat(mvc.post().uri("/api/v1/orders/{id}/cancel", placed.orderId).signedIn(placed.user).exchange()).hasStatus(HttpStatus.OK)
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 5)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount)

        expiry.run()

        assertThat(status(placed)).isEqualTo("CANCELLED")
        assertThat(paymentStatus(paymentKey)).isEqualTo("CANCELLED")
        assertThat(toss.requestsFor(paymentKey)).anyMatch { it.path.endsWith("/cancel") }
    }

    /** 재고 10개인 상품 하나를 주문한다. */
    private fun place(user: SignedIn = users.signUp()): Placed {
        val product = data.product(data.category(), stockQuantity = 10)
        assertThat(
            mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange(),
        ).hasStatus(HttpStatus.OK)
        val order = mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        assertThat(order).hasStatus(HttpStatus.CREATED)
        val orderId = JsonPath.read<Number>(order.response.contentAsString, "$.id").toLong()
        val tossOrderId = jdbc.queryForObject("select toss_order_id from orders where id = ?", String::class.java, orderId)!!
        return Placed(user, orderId, product, tossOrderId, JsonPath.read<Number>(order.response.contentAsString, "$.total.amount").toLong())
    }

    /** 결제 기한을 1분 전으로 옮긴다. */
    private fun overdue(placed: Placed): OffsetDateTime {
        jdbc.update("update orders set payment_due_at = date_trunc('second', now()) - interval '1 minute' where id = ?", placed.orderId)
        return jdbc.queryForObject("select payment_due_at from orders where id = ?", OffsetDateTime::class.java, placed.orderId)!!
    }

    /** 응답을 받지 못한 승인 시도를 흉내 낸다. */
    private fun confirming(placed: Placed, paymentKey: String, minutesAgo: Int) {
        jdbc.update(
            """
            insert into payments (order_id, payment_key, toss_order_id, amount, status, version, created_at, updated_at)
            values (?, ?, ?, ?, 'CONFIRMING', 0, now() - make_interval(mins => ?), now())
            """.trimIndent(),
            placed.orderId, paymentKey, placed.tossOrderId, placed.amount, minutesAgo,
        )
    }

    private fun get(placed: Placed): MvcTestResult = mvc.get().uri("/api/v1/orders/{id}", placed.orderId).signedIn(placed.user).exchange()

    private fun status(placed: Placed): String = jdbc.queryForObject("select status from orders where id = ?", String::class.java, placed.orderId)!!

    private fun stock(product: Product): Int = jdbc.queryForObject("select stock_quantity from products where id = ?", Int::class.java, product.id)!!

    private fun paymentStatus(paymentKey: String): String? =
        jdbc.queryForList("select status from payments where payment_key = ?", String::class.java, paymentKey).singleOrNull()

    private companion object {
        const val ADDRESS_BODY =
            """{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}"""
    }
}
