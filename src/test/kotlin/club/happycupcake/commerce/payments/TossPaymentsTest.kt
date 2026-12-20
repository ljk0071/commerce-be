package club.happycupcake.commerce.payments

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.service.UnknownApprovals
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.payments.toss.TossPayments.Cancellation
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
    fun `승인 응답을 받지 못하면 같은 키로 다시 보내 첫 응답을 받는다`() {
        val paymentKey = key()
        server.loseReply(paymentKey)

        val outcome = toss.confirm(paymentKey, "order-1", 1_000)

        assertThat(outcome).isInstanceOf(Outcome.Paid::class.java)
        assertThat(server.requestsFor(paymentKey).map { it.method }).containsExactly("POST", "POST")
    }

    @Test
    fun `거절 응답을 받지 못한 뒤 다시 보내 거절되면 조회해 승인되지 않은 것을 확인한다`() {
        val paymentKey = key("fail_")
        server.loseReply(paymentKey)

        val outcome = toss.confirm(paymentKey, "order-1", 1_000)

        assertThat(outcome).isEqualTo(Outcome.Rejected("ABORTED", "결제가 승인되지 않았습니다. 다시 결제해 주세요."))
        assertThat(server.requestsFor(paymentKey).map { it.method }).containsExactly("POST", "POST", "GET")
    }

    @Test
    fun `토스가 발급하지 않은 paymentKey를 조회하면 거절이다`() {
        assertThat(toss.lookUp(key(), "order-1", 1_000)).isEqualTo(Outcome.Rejected("NOT_FOUND_PAYMENT", "존재하지 않는 결제 정보 입니다."))
    }

    @Test
    fun `조회한 결제가 중단·만료됐으면 거절이고, 아직 끝나지 않았으면 결과를 모른다`() {
        val aborted = key()
        val inProgress = key()
        server.approved(aborted, "order-1", 1_000, status = "ABORTED")
        server.approved(inProgress, "order-1", 1_000, status = "IN_PROGRESS")

        assertThat(toss.lookUp(aborted, "order-1", 1_000)).isEqualTo(Outcome.Rejected("ABORTED", "결제가 승인되지 않았습니다. 다시 결제해 주세요."))
        assertThat(toss.lookUp(inProgress, "order-1", 1_000)).isEqualTo(Outcome.Unknown)
    }

    @Test
    fun `조회한 결제가 입금을 기다리면 취소하고 거절로 본다`() {
        val waiting = key()
        server.approved(waiting, "order-1", 1_000, status = "WAITING_FOR_DEPOSIT")

        assertThat(toss.lookUp(waiting, "order-1", 1_000)).isInstanceOf(Outcome.Rejected::class.java)
        assertThat(server.requestsFor(waiting).map { it.path }).contains("/v1/payments/$waiting/cancel")
    }

    @Test
    fun `취소가 거절되거나 5xx면 조회해 아직 취소되지 않은 것을 확인하고 새 키로 다시 보낸다`() {
        val refused = key("norefund_")
        val failed = key()
        for (paymentKey in listOf(refused, failed)) server.approved(paymentKey, "order-1", 1_000)
        server.outage(failed, cancelOnly = true)
        assertThat(toss.cancel(refused, "테스트")).isEqualTo(Cancellation.REJECTED)
        assertThat(toss.cancel(failed, "테스트")).isEqualTo(Cancellation.UNKNOWN)
        server.allowRefund(refused)
        server.recover(failed)

        for (paymentKey in listOf(refused, failed)) {
            // 처음 키에는 토스가 앞의 오류를 그대로 돌려주므로 그 키로만 보내면 영영 취소되지 않는다.
            assertThat(toss.cancel(paymentKey, "테스트")).isEqualTo(Cancellation.CANCELLED)
            val cancels = server.requestsFor(paymentKey).filter { it.path.endsWith("/cancel") }
            assertThat(cancels.first().idempotencyKey).isEqualTo(TossPayments.idempotencyKey("cancel", paymentKey))
            assertThat(cancels.map { it.idempotencyKey }.toSet()).hasSize(3)
        }
    }

    @Test
    fun `취소에 오류가 와도 조회한 결제가 취소돼 있으면 성공이고, 조회하지 못하면 결과를 모르며 새 키를 쓰지 않는다`() {
        val cancelled = key()
        val unreachable = key()
        server.approved(cancelled, "order-1", 1_000, status = "CANCELED")
        server.outage(cancelled, cancelOnly = true)
        server.outage(unreachable)

        assertThat(toss.cancel(cancelled, "테스트")).isEqualTo(Cancellation.CANCELLED)
        assertThat(toss.cancel(unreachable, "테스트")).isEqualTo(Cancellation.UNKNOWN)
        assertThat(server.requestsFor(unreachable).mapNotNull { it.idempotencyKey }.toSet()).hasSize(1)
    }

    @Test
    fun `토스에 없는 결제는 취소할 수 없다`() {
        assertThat(toss.cancel(key(), "테스트")).isEqualTo(Cancellation.REJECTED)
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
    fun `취소가 처리 중으로 횟수를 넘기거나 계속 응답이 없으면 결과를 모른다`() {
        val busy = key()
        val slow = key()
        for (paymentKey in listOf(busy, slow)) server.approved(paymentKey, "order-1", 1_000)
        server.busyCancels(busy, 10)
        server.onCancel(slow) { Thread.sleep(FakeTossServer.SLOW_MILLIS) }

        assertThat(toss.cancel(busy, "테스트")).isEqualTo(Cancellation.UNKNOWN)
        assertThat(toss.cancel(slow, "테스트")).isEqualTo(Cancellation.UNKNOWN)
        assertThat(server.requestsFor(busy)).hasSize(4)
        // 첫 요청은 타임아웃이고, 다시 보낸 요청에는 아직 처리 중이라는 409가 온다.
        assertThat(server.requestsFor(slow)).hasSize(5)
    }

    @Test
    fun `승인 중이 아닌 결제는 조회해 정리하지 않는다`() {
        val now = Instant.now()
        val done = Payment(UUID.randomUUID(), key(), "order-1", 1_000, now).apply { approve("카드", now, null) }

        assertThatIllegalStateException().isThrownBy { approvals.settle(done) }
        assertThat(server.requestsFor(done.paymentKey)).isEmpty()
    }
}
