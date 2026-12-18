package club.happycupcake.commerce.payments

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.catalog.domain.ProductImage
import club.happycupcake.commerce.orders.domain.Order
import club.happycupcake.commerce.orders.domain.OrderAddress
import club.happycupcake.commerce.orders.domain.OrderLine
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.service.UnknownApprovals
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.payments.toss.TossPayments.Outcome
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.FakeTossServer
import club.happycupcake.commerce.support.TestUsers
import java.time.Instant
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import

/**
 * 토스 응답 해석. 결제 API로는 만들기 어려운 응답(처리 중, JSON이 아닌 본문, 주문과 다른 조회 결과)을 [FakeTossServer]로 직접 만든다.
 * 설정은 [PaymentApiTest]와 같아서 Spring 컨텍스트를 같이 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class, FakeTossConfiguration::class)
class TossPaymentsTest(
    @Autowired private val toss: TossPayments,
    @Autowired private val server: FakeTossServer,
    @Autowired private val approvals: UnknownApprovals,
) {

    private fun key(prefix: String = "pay_") = "$prefix${UUID.randomUUID()}"

    @Test
    fun `승인이 아직 처리 중이면 같은 키로 다시 보낸다`() {
        val paymentKey = key()
        server.busyConfirms(paymentKey, 1)

        val outcome = toss.confirm(paymentKey, "order-1", 1_000)

        assertThat(outcome).isInstanceOf(Outcome.Paid::class.java)
        assertThat(server.requestsFor(paymentKey).map { it.idempotencyKey }).hasSize(2).containsOnly(TossPayments.idempotencyKey("confirm", paymentKey))
    }

    @Test
    fun `오류 본문이 JSON이 아니면 기본 오류로 거절한다`() {
        assertThat(toss.confirm(key("garbled_"), "order-1", 1_000)).isEqualTo(Outcome.Rejected("UNKNOWN", "결제를 처리하지 못했습니다."))
    }

    @Test
    fun `조회한 결제가 주문 id나 금액이 다르면 결과를 모른다`() {
        val paymentKey = key()
        server.approved(paymentKey, "order-1", 1_000)

        assertThat(toss.lookUp(paymentKey, "order-2", 1_000)).isEqualTo(Outcome.Unknown)
        assertThat(toss.lookUp(paymentKey, "order-1", 999)).isEqualTo(Outcome.Unknown)
        assertThat(toss.lookUp(paymentKey, "order-1", 1_000)).isInstanceOf(Outcome.Paid::class.java)
    }

    @Test
    fun `조회한 결제가 중단·만료됐으면 거절이고, 입금 대기처럼 끝나지 않았으면 결과를 모른다`() {
        val aborted = key()
        val waiting = key()
        server.approved(aborted, "order-1", 1_000, status = "ABORTED")
        server.approved(waiting, "order-1", 1_000, status = "WAITING_FOR_DEPOSIT")

        assertThat(toss.lookUp(aborted, "order-1", 1_000)).isEqualTo(Outcome.Rejected("ABORTED", "결제가 승인되지 않았습니다. 다시 결제해 주세요."))
        assertThat(toss.lookUp(waiting, "order-1", 1_000)).isEqualTo(Outcome.Unknown)
    }

    @Test
    fun `조회가 404가 아닌 4xx이거나 타임아웃이면 결과를 모른다`() {
        val slow = key()
        server.approved(slow, "order-1", 1_000)
        server.onLookUp(slow) { Thread.sleep(FakeTossServer.SLOW_MILLIS) }

        assertThat(toss.lookUp(key("garbled_"), "order-1", 1_000)).isEqualTo(Outcome.Unknown)
        assertThat(toss.lookUp(slow, "order-1", 1_000)).isEqualTo(Outcome.Unknown)
    }

    @Test
    fun `취소가 처리 중으로 횟수를 넘기거나 계속 응답이 없으면 실패다`() {
        val busy = key()
        val slow = key()
        for (paymentKey in listOf(busy, slow)) server.approved(paymentKey, "order-1", 1_000)
        server.busyCancels(busy, 10)
        server.onCancel(slow) { Thread.sleep(FakeTossServer.SLOW_MILLIS) }

        assertThat(toss.cancel(busy, "테스트")).isFalse()
        assertThat(toss.cancel(slow, "테스트")).isFalse()
        assertThat(server.requestsFor(busy)).hasSize(4)
        assertThat(server.requestsFor(slow)).hasSize(2)
    }

    @Test
    fun `승인 중이 아닌 결제는 조회해 정리하지 않는다`() {
        val now = Instant.now()
        val order =
            Order(
                userId = UUID.randomUUID(),
                orderNumber = "20261218-000001",
                tossOrderId = "order-1",
                lines = listOf(OrderLine(UUID.randomUUID(), "울 코트", ProductImage("https://images.example.com/coat.jpg", "", 800, 800), 1_000, 1)),
                shippingFee = 0,
                address = OrderAddress("홍길동", "01012345678", "04524", "서울 중구 세종대로 110", null, null),
                paymentDueAt = now.plusSeconds(1_800),
            )
        val done = Payment(order.id, key(), "order-1", 1_000, now).apply { approve("카드", now, null) }

        assertThatIllegalStateException().isThrownBy { approvals.settle(order, done, now) }
        assertThat(server.requestsFor(done.paymentKey)).isEmpty()
    }
}
