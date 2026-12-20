package club.happycupcake.commerce.orders

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.common.UuidV7
import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.service.OrderCanceller
import club.happycupcake.commerce.orders.service.OrderExpiry
import club.happycupcake.commerce.orders.service.OrderLeases
import club.happycupcake.commerce.orders.service.OrderProperties
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.service.Refunds
import club.happycupcake.commerce.payments.service.UnknownApprovals
import club.happycupcake.commerce.payments.toss.TossPayments
import club.happycupcake.commerce.support.FakeTossConfiguration
import club.happycupcake.commerce.support.FakeTossServer
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import com.zaxxer.hikari.HikariDataSource
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.config.AutowireCapableBeanFactory
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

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
    @Autowired private val transactionManager: PlatformTransactionManager,
    @Autowired private val dataSource: DataSource,
    @Autowired private val beans: AutowireCapableBeanFactory,
) {

    private data class Placed(val user: SignedIn, val orderId: UUID, val product: Product, val tossOrderId: String, val amount: Long)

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
    fun `기한이 지났고 승인 중인 결제가 토스에서 만료됐으면 거절로 적고 주문을 취소한다`() {
        val placed = place()
        overdue(placed)
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 0)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount, status = "EXPIRED")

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
    fun `토스를 조회하는 사이 다른 요청이 그 결제를 끝냈으면 조회 결과를 적지 않고 주문도 취소하지 않는다`() {
        for (approvedAtToss in listOf(true, false)) {
            val placed = place()
            overdue(placed)
            val paymentKey = "pay_${UUID.randomUUID()}"
            confirming(placed, paymentKey, minutesAgo = 0)
            toss.approved(paymentKey, placed.tossOrderId, placed.amount, status = if (approvedAtToss) "DONE" else "EXPIRED")
            toss.onLookUp(paymentKey) { payElsewhere(placed, paymentKey) }

            expiry.expire(placed.orderId)

            assertThat(status(placed)).isEqualTo("PAID")
            assertThat(paymentStatus(paymentKey)).isEqualTo("DONE")
            assertThat(stock(placed.product)).isEqualTo(9)
        }
    }

    @Test
    fun `거절된 승인을 조회하는 사이 다른 결제로 결제된 주문은 취소하지 않는다`() {
        val placed = place()
        overdue(placed)
        val rejectedKey = "pay_${UUID.randomUUID()}"
        confirming(placed, rejectedKey, minutesAgo = 0)
        toss.approved(rejectedKey, placed.tossOrderId, placed.amount, status = "EXPIRED")
        toss.onLookUp(rejectedKey) { jdbc.update("update orders set status = 'PAID', paid_at = now(), version = version + 1 where id = ?", placed.orderId) }

        expiry.expire(placed.orderId)

        assertThat(status(placed)).isEqualTo("PAID")
        assertThat(paymentStatus(rejectedKey)).isEqualTo("REJECTED")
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

    @Test
    fun `정리 작업이 주문 잠금을 기다리는 사이 승인이 끝나면 그 결제를 환불하지 않는다`() {
        val placed = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 5)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount)
        val paymentId = jdbc.queryForObject("select id from payments where payment_key = ?", UUID::class.java, paymentKey)!!
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            // 승인 요청이 주문을 잠그고 토스 승인을 기다리는 중이다.
            val confirm =
                pool.submit {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        jdbc.queryForList("select id from orders where id = ? for update", placed.orderId)
                        locked.countDown()
                        release.await()
                        jdbc.update(
                            "update payments set status = 'DONE', method = '카드', approved_at = now(), version = version + 1 where id = ?",
                            paymentId,
                        )
                        jdbc.update("update orders set status = 'PAID', paid_at = now(), version = version + 1 where id = ?", placed.orderId)
                    }
                }
            locked.await()
            val settle = pool.submit { expiry.settle(paymentId) }
            awaitLockWaiter()
            release.countDown()
            confirm.get(10, TimeUnit.SECONDS)
            settle.get(10, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdown()
        }

        assertThat(toss.requestsFor(paymentKey).filter { it.path.endsWith("/cancel") }).isEmpty()
        assertThat(paymentStatus(paymentKey)).isEqualTo("DONE")
        assertThat(status(placed)).isEqualTo("PAID")
    }

    @Test
    fun `같은 paymentKey로 다시 시도한 승인은 막 시작한 것으로 보고 정리 작업이 건드리지 않는다`() {
        val placed = place()
        val paymentKey = "blackhole_${UUID.randomUUID()}"
        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        firstAttemptedMinutesAgo(paymentKey, 5)
        assertThat(confirm(placed, paymentKey)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
        val lookUps = toss.requestsFor(paymentKey).count { it.method == "GET" }

        expiry.run()

        assertThat(toss.requestsFor(paymentKey).count { it.method == "GET" }).isEqualTo(lookUps)
        assertThat(paymentStatus(paymentKey)).isEqualTo("CONFIRMING")
    }

    @Test
    fun `뒤늦게 승인된 결제의 환불이 실패하면 다음 회차에 다시 환불한다`() {
        val placed = place()
        assertThat(mvc.post().uri("/api/v1/orders/{id}/cancel", placed.orderId).signedIn(placed.user).exchange()).hasStatus(HttpStatus.OK)
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 5)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount)
        toss.outage(paymentKey, cancelOnly = true)

        expiry.run()

        assertThat(paymentStatus(paymentKey)).isEqualTo("DONE")
        toss.recover(paymentKey)

        expiry.run()

        assertThat(status(placed)).isEqualTo("CANCELLED")
        assertThat(paymentStatus(paymentKey)).isEqualTo("CANCELLED")
        // 첫 키에는 토스가 앞의 5xx를 그대로 돌려준다. 취소되지 않은 것을 조회로 확인한 뒤 새 키로 환불한다.
        val refunds = toss.requestsFor(paymentKey).filter { it.path.endsWith("/cancel") }
        assertThat(refunds.first().idempotencyKey).isEqualTo(TossPayments.idempotencyKey("cancel", paymentKey))
        assertThat(refunds.map { it.idempotencyKey }.toSet()).hasSizeGreaterThan(1)
    }

    @Test
    fun `멈춘 서버가 맡고 있는 주문은 조회와 정리 작업이 기다리지 않고 넘어가고, 풀린 뒤에 만료한다`() {
        val placed = place()
        overdue(placed)
        jdbc.update("update orders set leased_until = now() + interval '1 hour' where id = ?", placed.orderId)

        assertThat(mvc.get().uri("/api/v1/orders/{id}", placed.orderId).signedIn(placed.user).exchange()).hasStatus(HttpStatus.OK)
        assertThatCode { expiry.run() }.doesNotThrowAnyException()
        assertThat(status(placed)).isEqualTo("PENDING_PAYMENT")

        jdbc.update("update orders set leased_until = now() where id = ?", placed.orderId)
        expiry.run()
        assertThat(status(placed)).isEqualTo("CANCELLED")
    }

    @Test
    fun `한 주문을 처리하다 실패해도 다음 주문과 승인 정리는 계속한다`() {
        val broken = place()
        val next = place()
        val paying = place()
        overdue(broken, minutes = 2)
        overdue(next)
        // 재고를 돌려줄 때 integer 범위를 넘어 이 주문의 취소만 실패한다.
        jdbc.update("update products set stock_quantity = 2147483647 where id = ?", broken.product.id)
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(paying, paymentKey, minutesAgo = 5)
        toss.approved(paymentKey, paying.tossOrderId, paying.amount)
        try {
            assertThatCode { expiry.run() }.doesNotThrowAnyException()

            assertThat(status(broken)).isEqualTo("PENDING_PAYMENT")
            assertThat(status(next)).isEqualTo("CANCELLED")
            assertThat(status(paying)).isEqualTo("PAID")
        } finally {
            jdbc.update("update products set stock_quantity = 9 where id = ?", broken.product.id)
        }
    }

    @Test
    fun `결과를 모르는 주문과 승인 시도가 배치를 채워도 다음 회차에는 그 뒤의 것을 처리한다`() {
        val unknownOrder = place()
        overdue(unknownOrder, minutes = 3)
        confirming(unknownOrder, "blackhole_${UUID.randomUUID()}", minutesAgo = 0)
        val next = place()
        overdue(next)
        val unknownAttempt = place()
        confirming(unknownAttempt, "blackhole_${UUID.randomUUID()}", minutesAgo = 10)
        val paying = place()
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(paying, paymentKey, minutesAgo = 5)
        toss.approved(paymentKey, paying.tossOrderId, paying.amount)
        val oneAtATime = oneAtATime()
        val waiting =
            jdbc.queryForObject("select count(*) from orders where status = 'PENDING_PAYMENT' and payment_due_at <= now()", Int::class.java)!! +
                jdbc.queryForObject("select count(*) from payments where status = 'CONFIRMING'", Int::class.java)!!

        repeat(waiting + 2) { oneAtATime.run() }

        assertThat(status(next)).isEqualTo("CANCELLED")
        assertThat(status(paying)).isEqualTo("PAID")
        assertThat(status(unknownOrder)).isEqualTo("PENDING_PAYMENT")
    }

    @ParameterizedTest
    @ValueSource(strings = ["listOrders", "getOrder", "cancelOrder", "startPaymentCheckout", "confirmPayment"])
    fun `만료 처리는 토스를 조회하는 동안 커넥션을 쥐지 않는다`(api: String) {
        val placed = place()
        overdue(placed)
        val paymentKey = "pay_${UUID.randomUUID()}"
        confirming(placed, paymentKey, minutesAgo = 0)
        toss.approved(paymentKey, placed.tossOrderId, placed.amount)
        val pool = dataSource.unwrap(HikariDataSource::class.java).hikariPoolMXBean
        val held = CopyOnWriteArrayList<Int>()
        toss.onLookUp(paymentKey) { held += pool.activeConnections }

        when (api) {
            "listOrders" -> mvc.get().uri("/api/v1/orders").signedIn(placed.user).exchange()
            "getOrder" -> get(placed)
            "cancelOrder" -> mvc.post().uri("/api/v1/orders/{id}/cancel", placed.orderId).signedIn(placed.user).exchange()
            "startPaymentCheckout" -> mvc.post().uri("/api/v1/orders/{id}/payment/checkout", placed.orderId).signedIn(placed.user).exchange()
            else -> confirm(placed, "pay_${UUID.randomUUID()}")
        }

        assertThat(held).containsExactly(0)
        assertThat(paymentStatus(paymentKey)).isIn("DONE", "CANCELLED")
    }

    /** 재고 10개인 상품 하나를 주문한다. */
    @Test
    fun `없는 주문·결제이거나 정리할 일이 없는 주문·결제는 그대로 둔다`() {
        val pending = place()
        val paid = place()
        val rejected = place()
        assertThat(confirm(paid, "pay_${UUID.randomUUID()}")).hasStatus(HttpStatus.OK)
        val rejectedKey = "fail_${UUID.randomUUID()}"
        assertThat(confirm(rejected, rejectedKey)).hasStatus(HttpStatus.CONFLICT)
        val donePayment = jdbc.queryForObject("select id from payments where order_id = ?", UUID::class.java, paid.orderId)!!
        val rejectedPayment = jdbc.queryForObject("select id from payments where payment_key = ?", UUID::class.java, rejectedKey)!!
        val justStarted = place()
        val justStartedKey = "pay_${UUID.randomUUID()}"
        confirming(justStarted, justStartedKey, minutesAgo = 0)
        val justStartedPayment = jdbc.queryForObject("select id from payments where payment_key = ?", UUID::class.java, justStartedKey)!!
        val requests = toss.requests.size

        expiry.settle(justStartedPayment)
        expiry.expire(UUID.randomUUID())
        expiry.settle(UUID.randomUUID())
        expiry.finishRefund(UUID.randomUUID())
        expiry.expire(pending.orderId)
        expiry.expire(paid.orderId)
        expiry.settle(donePayment)
        expiry.finishRefund(donePayment)
        expiry.finishRefund(rejectedPayment)

        assertThat(listOf(status(pending), status(paid), status(rejected))).containsExactly("PENDING_PAYMENT", "PAID", "PENDING_PAYMENT")
        assertThat(paymentStatus(rejectedKey)).isEqualTo("REJECTED")
        assertThat(paymentStatus(justStartedKey)).isEqualTo("CONFIRMING")
        assertThat(toss.requests).hasSize(requests)
    }

    private fun place(user: SignedIn = users.signUp()): Placed {
        val product = data.product(data.category(), stockQuantity = 10)
        assertThat(
            mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange(),
        ).hasStatus(HttpStatus.OK)
        val order = mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        assertThat(order).hasStatus(HttpStatus.CREATED)
        val orderId = UUID.fromString(JsonPath.read<String>(order.response.contentAsString, "$.id"))
        val tossOrderId = jdbc.queryForObject("select toss_order_id from orders where id = ?", String::class.java, orderId)!!
        return Placed(user, orderId, product, tossOrderId, JsonPath.read<Number>(order.response.contentAsString, "$.total.amount").toLong())
    }

    /** 결제 기한을 [minutes]분 전으로 옮긴다. */
    private fun overdue(placed: Placed, minutes: Int = 1): OffsetDateTime {
        jdbc.update("update orders set payment_due_at = date_trunc('second', now()) - make_interval(mins => ?) where id = ?", minutes, placed.orderId)
        return jdbc.queryForObject("select payment_due_at from orders where id = ?", OffsetDateTime::class.java, placed.orderId)!!
    }

    /** 맡은 시간이 지난 사이 다른 요청이 [paymentKey]로 결제를 끝낸 상태를 만든다. */
    private fun payElsewhere(placed: Placed, paymentKey: String) {
        jdbc.update("update payments set status = 'DONE', method = '카드', approved_at = now(), version = version + 1 where payment_key = ?", paymentKey)
        jdbc.update("update orders set status = 'PAID', paid_at = now(), version = version + 1 where id = ?", placed.orderId)
    }

    /** 응답을 받지 못한 승인 시도를 흉내 낸다. */
    private fun confirming(placed: Placed, paymentKey: String, minutesAgo: Int) {
        jdbc.update(
            """
            insert into payments (id, order_id, payment_key, toss_order_id, amount, status, attempted_at, version, created_at, updated_at)
            values (?, ?, ?, ?, ?, 'CONFIRMING', now() - make_interval(mins => ?), 0, now() - make_interval(mins => ?), now())
            """.trimIndent(),
            UuidV7.generate(), placed.orderId, paymentKey, placed.tossOrderId, placed.amount, minutesAgo, minutesAgo,
        )
    }

    /** 첫 승인 시도를 [minutes]분 전으로 옮긴다. */
    private fun firstAttemptedMinutesAgo(paymentKey: String, minutes: Int) {
        jdbc.update(
            "update payments set created_at = now() - make_interval(mins => ?), attempted_at = now() - make_interval(mins => ?) where payment_key = ?",
            minutes, minutes, paymentKey,
        )
    }

    /** 한 회차에 단계마다 한 건만 처리하는 정리 작업. */
    private fun oneAtATime(): OrderExpiry =
        OrderExpiry(
            beans.getBean(OrderRepository::class.java),
            beans.getBean(PaymentRepository::class.java),
            beans.getBean(OrderCanceller::class.java),
            beans.getBean(UnknownApprovals::class.java),
            beans.getBean(Refunds::class.java),
            beans.getBean(OrderLeases::class.java),
            beans.getBean(OrderProperties::class.java).copy(expiryBatchSize = 1),
            beans.getBean(Clock::class.java),
            transactionManager,
        )

    /** 다른 트랜잭션이 행 잠금을 기다리기 시작할 때까지 기다린다. */
    private fun awaitLockWaiter() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (jdbc.queryForObject("select count(*) from pg_stat_activity where datname = current_database() and wait_event_type = 'Lock'", Int::class.java) == 0) {
            check(System.nanoTime() < deadline) { "no transaction waited for the order lock" }
            Thread.sleep(10)
        }
    }

    private fun confirm(placed: Placed, paymentKey: String): MvcTestResult =
        mvc.post().uri("/api/v1/orders/{id}/payment/confirm", placed.orderId).signedIn(placed.user)
            .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
            .content("""{"paymentKey":"$paymentKey","tossOrderId":"${placed.tossOrderId}","amount":${placed.amount}}""").exchange()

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
