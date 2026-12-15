package club.happycupcake.commerce.payments

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.orders.service.OrderService
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.FakeTossServer
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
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
    @Autowired private val jdbc: JdbcTemplate,
) {

    private data class Paid(val user: SignedIn, val orderId: Long, val paymentKey: String, val product: Product)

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

    /** 재고 10개인 상품 하나를 주문하고 [prefix]로 시작하는 paymentKey로 결제한다. */
    private fun pay(prefix: String): Paid {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 10)
        assertThat(
            mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange(),
        ).hasStatus(HttpStatus.OK)
        val order = mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        val orderId = JsonPath.read<Number>(order.response.contentAsString, "$.id").toLong()
        val total = JsonPath.read<Number>(order.response.contentAsString, "$.total.amount").toLong()
        val tossOrderId = jdbc.queryForObject("select toss_order_id from orders where id = ?", String::class.java, orderId)!!
        val paymentKey = "$prefix${UUID.randomUUID()}"
        val confirm = mvc.post().uri("/api/v1/orders/{id}/payment/confirm", orderId).signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content("""{"paymentKey":"$paymentKey","tossOrderId":"$tossOrderId","amount":$total}""").exchange()
        assertThat(confirm).hasStatus(HttpStatus.OK)
        return Paid(user, orderId, paymentKey, product)
    }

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
