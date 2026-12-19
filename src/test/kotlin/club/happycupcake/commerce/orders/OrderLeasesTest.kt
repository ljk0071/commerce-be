package club.happycupcake.commerce.orders

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.orders.service.OrderBusyException
import club.happycupcake.commerce.orders.service.OrderLeases
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatExceptionOfType
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.transaction.support.TransactionTemplate

/** 주문 맡기. 설정은 다른 주문 테스트와 같아서 Spring 컨텍스트를 같이 쓴다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class, FakeTossConfiguration::class)
class OrderLeasesTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val leases: OrderLeases,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val transactionTemplate: TransactionTemplate,
) {

    @Test
    fun `맡은 요청이 끝날 때까지 같은 주문의 다음 요청은 기다린다`() {
        val orderId = order()
        lateinit var next: CompletableFuture<String>

        leases.hold(orderId) {
            next = CompletableFuture.supplyAsync { leases.hold(orderId) { "next" } }
            Thread.sleep(200)
            assertThat(next).isNotDone()
        }

        assertThat(next.get(5, TimeUnit.SECONDS)).isEqualTo("next")
        assertThat(leasedUntil(orderId)).isNull()
    }

    @Test
    fun `다른 요청이 맡은 주문은 정한 시간까지만 기다리고 409 CONFLICT다`() {
        val orderId = order()

        leases.hold(orderId) {
            assertThatExceptionOfType(OrderBusyException::class.java)
                .isThrownBy { leases.hold(orderId, Duration.ofMillis(100)) {} }
                .satisfies({ e ->
                    assertThat(e.statusCode.value()).isEqualTo(409)
                    assertThat(e.body.properties).containsEntry("code", ErrorCode.CONFLICT)
                })
        }
    }

    @Test
    fun `멈춘 요청이 맡은 주문은 시간이 지나면 다음 요청이 맡고, 늦게 끝난 앞 요청은 그 표시를 지우지 않는다`() {
        val orderId = order()

        leases.hold(orderId) {
            jdbc.update("update orders set leased_until = now() - interval '1 second' where id = ?", orderId)
            leases.hold(orderId) { assertThat(leasedUntil(orderId)).isAfter(OffsetDateTime.now()) }
            jdbc.update("update orders set leased_until = now() + interval '1 hour' where id = ?", orderId)
        }

        assertThat(leasedUntil(orderId)).isNotNull()
    }

    @Test
    fun `실패해도 풀고, 트랜잭션 안에서는 맡을 수 없다`() {
        val orderId = order()

        assertThatIllegalStateException().isThrownBy { leases.hold(orderId) { error("실패") } }.withMessage("실패")
        assertThat(leasedUntil(orderId)).isNull()
        assertThatIllegalStateException()
            .isThrownBy { transactionTemplate.executeWithoutResult { leases.hold(orderId) {} } }
            .withMessageContaining("outside a transaction")
    }

    private fun leasedUntil(orderId: UUID): OffsetDateTime? =
        jdbc.queryForObject("select leased_until from orders where id = ?", OffsetDateTime::class.java, orderId)

    private fun order(): UUID {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 10)
        mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange()
        val order =
            mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}""")
                .exchange()
        return UUID.fromString(JsonPath.read(order.response.contentAsString, "$.id"))
    }
}
