package club.happycupcake.commerce.orders

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.orders.service.OrderService
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import java.time.Duration
import java.time.OffsetDateTime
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

/** 주문 취소. 규칙은 BACKEND_GUIDE "주문 상태", "재고 예약"을 따른다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class)
class OrderCancelApiTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val orderService: OrderService,
    @Autowired private val jdbc: JdbcTemplate,
) {

    @Test
    fun `결제 전 주문을 취소하면 CANCELLED가 되고 재고가 돌아온다`() {
        val user = users.signUp()
        val category = data.category()
        val coat = data.product(category, stockQuantity = 5)
        val shirt = data.product(category, stockQuantity = 5)
        val id = order(user, coat to 2, shirt to 1)
        assertThat(stock(coat)).isEqualTo(3)

        val result = cancel(user, id)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED")
        assertThat(result).bodyJson().extractingPath("$.allowedActions").asArray().isEmpty()
        assertThat(result).bodyJson().extractingPath("$.paymentDueAt").isNull()
        assertThat(result).bodyJson().extractingPath("$.cancelledAt").isNotNull()
        assertThat(stock(coat)).isEqualTo(5)
        assertThat(stock(shirt)).isEqualTo(5)
    }

    @Test
    fun `이미 취소한 주문을 다시 취소하면 200이고 재고를 두 번 돌려주지 않는다`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 5)
        val id = order(user, product to 2)
        val first = cancel(user, id)

        val again = cancel(user, id)

        assertThat(again).hasStatus(HttpStatus.OK)
        // 첫 응답은 저장 전 메모리의 시각(나노초), 다시 읽은 응답은 Postgres가 마이크로초로 반올림한 시각이라 1마이크로초까지 다를 수 있다.
        val firstCancelledAt = OffsetDateTime.parse(JsonPath.read<String>(first.response.contentAsString, "$.cancelledAt"))
        val againCancelledAt = OffsetDateTime.parse(JsonPath.read<String>(again.response.contentAsString, "$.cancelledAt"))
        assertThat(Duration.between(firstCancelledAt, againCancelledAt).abs())
            .isLessThanOrEqualTo(Duration.ofNanos(1_000))
        assertThat(stock(product)).isEqualTo(5)
    }

    @Test
    fun `동시에 여러 번 취소해도 재고는 한 번만 돌아온다`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 5)
        val id = order(user, product to 2)

        val pool = Executors.newFixedThreadPool(4)
        try {
            pool.invokeAll((1..4).map { Callable { orderService.cancelOrder(user.userId, id) } }).forEach { it.get() }
        } finally {
            pool.shutdown()
        }

        assertThat(stock(product)).isEqualTo(5)
        assertThat(revisions(id)).isEqualTo(2)
    }

    @Test
    fun `배송이 시작된 주문은 409 ORDER_NOT_CANCELLABLE이고 아무것도 바뀌지 않는다`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 5)
        val id = order(user, product to 2)
        for (status in listOf("SHIPPED", "DELIVERED")) {
            jdbc.update("update orders set status = ? where id = ?", status, id)

            val result = cancel(user, id)

            assertThat(result).hasStatus(HttpStatus.CONFLICT)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ORDER_NOT_CANCELLABLE")
            assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo(
                if (status == "SHIPPED") "배송이 시작된 주문은 취소할 수 없습니다." else "배송이 끝난 주문은 취소할 수 없습니다.",
            )
        }
        assertThat(stock(product)).isEqualTo(3)
    }

    @Test
    fun `남의 주문은 404이고, 세션이 없으면 401, CSRF 토큰이 없으면 403이다`() {
        val owner = users.signUp()
        val product = data.product(data.category(), stockQuantity = 5)
        val id = order(owner, product to 1)

        assertThat(cancel(users.signUp(), id)).hasStatus(HttpStatus.NOT_FOUND)
        val noSession = mvc.post().uri("/api/v1/orders/{id}/cancel", id).cookie(owner.xsrf).header("X-XSRF-TOKEN", owner.xsrf.value).exchange()
        assertThat(noSession).hasStatus(HttpStatus.UNAUTHORIZED)
        assertThat(mvc.post().uri("/api/v1/orders/{id}/cancel", id).cookie(owner.session).exchange()).hasStatus(HttpStatus.FORBIDDEN)
        assertThat(stock(product)).isEqualTo(4)
    }

    private fun order(user: SignedIn, vararg items: Pair<Product, Int>): UUID {
        for ((product, quantity) in items) {
            assertThat(
                mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user)
                    .contentType(MediaType.APPLICATION_JSON).content("""{"quantity":$quantity}""").exchange(),
            ).hasStatus(HttpStatus.OK)
        }
        val result = mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        assertThat(result).hasStatus(HttpStatus.CREATED)
        return UUID.fromString(JsonPath.read<String>(result.response.contentAsString, "$.id"))
    }

    private fun cancel(user: SignedIn, id: UUID): MvcTestResult = mvc.post().uri("/api/v1/orders/{id}/cancel", id).signedIn(user).exchange()

    private fun stock(product: Product): Int =
        jdbc.queryForObject("select stock_quantity from products where id = ?", Int::class.java, product.id)!!

    /** 주문의 변경 이력 수. 만들 때 하나, 상태가 바뀔 때마다 하나다. */
    private fun revisions(orderId: UUID): Int = jdbc.queryForObject("select count(*) from orders_aud where id = ?", Int::class.java, orderId)!!

    private companion object {
        const val ADDRESS_BODY =
            """{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}"""
    }
}
