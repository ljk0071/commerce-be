package club.happycupcake.commerce.orders

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.common.UuidV7
import club.happycupcake.commerce.orders.controller.dto.request.CreateOrderRequest
import club.happycupcake.commerce.orders.controller.dto.response.ShippingAddress
import club.happycupcake.commerce.orders.service.OrderService
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.jayway.jsonpath.JsonPath
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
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
import org.springframework.web.ErrorResponseException

/** 주문 만들기와 조회. 규칙은 BACKEND_GUIDE "주문 생성과 Idempotency-Key", "재고 예약"을 따른다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class)
class OrderApiTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val orderService: OrderService,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val transactionTemplate: TransactionTemplate,
) {

    @Test
    fun `로그인하지 않으면 401, CSRF 토큰이 없으면 403이다`() {
        assertThat(mvc.get().uri("/api/v1/orders").exchange()).hasStatus(HttpStatus.UNAUTHORIZED)

        val user = users.signUp()
        val result = mvc.post().uri("/api/v1/orders").cookie(user.session).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        assertThat(result).hasStatus(HttpStatus.FORBIDDEN)
    }

    @Test
    fun `장바구니로 주문을 만들고 재고를 예약하고 장바구니를 비운다`() {
        val user = users.signUp()
        val category = data.category()
        val coat = data.product(category, name = "울 코트", price = 30_000, stockQuantity = 10)
        val shirt = data.product(category, name = "셔츠", price = 9_000, stockQuantity = 10)
        putInCart(user, shirt, 2)
        putInCart(user, coat, 1)

        val result = order(user)

        assertThat(result).hasStatus(HttpStatus.CREATED)
        val json = assertThat(result).bodyJson()
        json.extractingPath("$.status").isEqualTo("PENDING_PAYMENT")
        json.extractingPath("$.allowedActions").asArray().containsExactly("PAY", "CANCEL")
        json.extractingPath("$.lines[*].productId").asArray().containsExactly(shirt.id.toString(), coat.id.toString())
        json.extractingPath("$.lines[0].name").isEqualTo("셔츠")
        json.extractingPath("$.lines[0].lineTotal.amount").isEqualTo(18_000)
        json.extractingPath("$.subtotal.amount").isEqualTo(48_000)
        json.extractingPath("$.shippingFee.amount").isEqualTo(3_000)
        json.extractingPath("$.total.amount").isEqualTo(51_000)
        json.extractingPath("$.shippingAddress.recipient").isEqualTo("김테스트")
        json.extractingPath("$.paidAt").isNull()
        json.extractingPath("$.cancelledAt").isNull()
        json.extractingPath("$.payment").isNull()

        val body = result.response.contentAsString
        val id = UUID.fromString(JsonPath.read<String>(body, "$.id"))
        val createdAt = OffsetDateTime.parse(JsonPath.read(body, "$.createdAt"))
        assertThat(JsonPath.read<String>(body, "$.createdAt")).endsWith("+09:00")
        assertThat(OffsetDateTime.parse(JsonPath.read(body, "$.paymentDueAt"))).isCloseTo(createdAt.plusMinutes(30), within(1, ChronoUnit.SECONDS))
        val orderNumber = JsonPath.read<String>(body, "$.orderNumber")
        assertThat(orderNumber).matches("^\\d{8}-\\d{6,}$").startsWith(createdAt.toLocalDate().toString().replace("-", "") + "-")
        assertThat(jdbc.queryForObject("select order_number from orders where id = ?", String::class.java, id)).isEqualTo(orderNumber)

        assertThat(stock(coat)).isEqualTo(9)
        assertThat(stock(shirt)).isEqualTo(8)
        assertThat(cart(user)).bodyJson().extractingPath("$.items").asArray().isEmpty()
    }

    @Test
    fun `같은 키로 다시 보내면 새 주문 없이 처음 주문을 200으로 주고, 다른 본문이면 422다`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 10)
        putInCart(user, product, 2)
        val key = UUID.randomUUID()

        val first = order(user, key)
        val again = order(user, key)
        val other = order(user, key, ADDRESS_BODY.replace("김테스트", "박테스트"))

        assertThat(first).hasStatus(HttpStatus.CREATED)
        assertThat(again).hasStatus(HttpStatus.OK)
        assertThat(id(again)).isEqualTo(id(first))
        assertThat(other).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(other).bodyJson().extractingPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED")
        assertThat(stock(product)).isEqualTo(8)
        assertThat(orderCount(user)).isEqualTo(1)
    }

    @Test
    fun `빈 장바구니는 409 CART_EMPTY이고, 실패한 키는 남지 않아 다시 쓸 수 있다`() {
        val user = users.signUp()
        val key = UUID.randomUUID()

        val empty = order(user, key)
        assertThat(empty).hasStatus(HttpStatus.CONFLICT)
        assertThat(empty).bodyJson().extractingPath("$.code").isEqualTo("CART_EMPTY")

        putInCart(user, data.product(data.category()), 1)
        assertThat(order(user, key)).hasStatus(HttpStatus.CREATED)
    }

    @Test
    fun `재고가 모자란 상품이 하나라도 있으면 409 OUT_OF_STOCK이고 아무것도 바뀌지 않는다`() {
        val user = users.signUp()
        val category = data.category()
        val plenty = data.product(category, stockQuantity = 10)
        val scarce = data.product(category, name = "한정판", stockQuantity = 3)
        putInCart(user, plenty, 2)
        putInCart(user, scarce, 3)
        jdbc.update("update products set stock_quantity = 2 where id = ?", scarce.id)

        val result = order(user)

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("OUT_OF_STOCK")
        assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("한정판")
        assertThat(stock(plenty)).isEqualTo(10)
        assertThat(stock(scarce)).isEqualTo(2)
        assertThat(cart(user)).bodyJson().extractingPath("$.items").asArray().hasSize(2)
        assertThat(orderCount(user)).isEqualTo(0)
    }

    @Test
    fun `Idempotency-Key가 없거나 UUID가 아니거나 배송지가 틀리면 400이다`() {
        val user = users.signUp()
        putInCart(user, data.product(data.category()), 1)

        val missing = mvc.post().uri("/api/v1/orders").signedIn(user).contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        assertThat(missing).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(missing).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
        assertThat(missing).bodyJson().extractingPath("$.errors[0].field").isEqualTo("Idempotency-Key")

        val notUuid = mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", "abc")
            .contentType(MediaType.APPLICATION_JSON).content(ADDRESS_BODY).exchange()
        assertThat(notUuid).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(notUuid).bodyJson().extractingPath("$.errors[0].field").isEqualTo("Idempotency-Key")

        val badAddress = order(user, body = """{"shippingAddress":{"recipient":"","phone":"02-123","postalCode":"1234","address1":"서울"}}""")
        assertThat(badAddress).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(badAddress).bodyJson().extractingPath("$.errors[*].field").asArray()
            .containsExactlyInAnyOrder("shippingAddress.recipient", "shippingAddress.phone", "shippingAddress.postalCode")
        assertThat(orderCount(user)).isEqualTo(0)
    }

    @Test
    fun `받는 사람이나 주소가 공백뿐이면 400이고 주문은 생기지 않는다`() {
        val user = users.signUp()
        putInCart(user, data.product(data.category()), 1)

        val blank = order(user, body = """{"shippingAddress":{"recipient":"  ","phone":"010-1234-5678","postalCode":"06236","address1":"\t "}}""")

        assertThat(blank).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(blank).bodyJson().extractingPath("$.errors[*].field").asArray()
            .containsExactlyInAnyOrder("shippingAddress.recipient", "shippingAddress.address1")
        assertThat(blank).bodyJson().extractingPath("$.errors[0].message").isEqualTo("형식이 올바르지 않습니다.")
        assertThat(orderCount(user)).isEqualTo(0)
    }

    @Test
    fun `담은 뒤 한 주문 한도가 줄었으면 주문할 수 없고 재고는 그대로다`() {
        val user = users.signUp()
        val product = data.product(data.category(), name = "울 코트", stockQuantity = 10)
        putInCart(user, product, 3)
        jdbc.update("update products set max_per_order = 2 where id = ?", product.id)

        val result = order(user)

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("OUT_OF_STOCK")
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("울 코트 상품은 한 번에 2개까지 주문할 수 있습니다.")
        assertThat(stock(product)).isEqualTo(10)
        putInCart(user, product, 2)
        assertThat(order(user)).hasStatus(HttpStatus.CREATED)
    }

    @Test
    fun `결제하지 않은 주문은 한 사람이 다섯 건까지 둘 수 있고, 하나를 취소하면 다시 주문할 수 있다`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 10)
        val ids = (1..5).map { putInCart(user, product, 1); id(order(user)) }
        putInCart(user, product, 1)

        val result = order(user)

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("CONFLICT")
        assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("결제하지 않은 주문이 5건")
        assertThat(stock(product)).isEqualTo(5)
        assertThat(mvc.post().uri("/api/v1/orders/{id}/cancel", ids.first()).signedIn(user).exchange()).hasStatus(HttpStatus.OK)
        assertThat(order(user)).hasStatus(HttpStatus.CREATED)
    }

    @Test
    fun `마지막 재고를 두 사람이 동시에 주문하면 한 사람만 성공하고 재고는 0 아래로 내려가지 않는다`() {
        val product = data.product(data.category(), stockQuantity = 1)
        val buyers = (1..2).map { users.signUp().also { u -> putInCart(u, product, 1) } }

        val results = concurrently(buyers.map { u -> { orderService.createOrder(u.userId, UUID.randomUUID(), REQUEST) } })

        assertThat(results.count { it == null }).isEqualTo(1)
        assertThat(results.filterNotNull()).singleElement().extracting { it.statusCode.value() }.isEqualTo(409)
        assertThat(stock(product)).isEqualTo(0)
    }

    @Test
    fun `커넥션 풀보다 많은 주문이 한 상품에 몰려 오래 기다려도 모두 성공하고 그동안 조회도 된다`() {
        val product = data.product(data.category(), stockQuantity = 100)
        val buyers = (1..25).map { users.signUp().also { u -> putInCart(u, product, 1) } }
        lateinit var orders: CompletableFuture<List<ErrorResponseException?>>

        // 상품 행을 커넥션 대기 시간(2초)보다 오래 잠근다. 주문이 커넥션을 쥐고 줄을 서면 풀(20개)이 바닥난다.
        transactionTemplate.executeWithoutResult {
            jdbc.queryForList("select id from products where id = ? for update", product.id)
            orders = CompletableFuture.supplyAsync {
                concurrently(buyers.map { u -> { orderService.createOrder(u.userId, UUID.randomUUID(), REQUEST) } })
            }
            Thread.sleep(2_500)
            assertThat(mvc.get().uri("/api/v1/products/{id}", product.id).exchange()).hasStatus(HttpStatus.OK)
        }

        assertThat(orders.join()).hasSize(25).containsOnlyNulls()
        assertThat(stock(product)).isEqualTo(75)
    }

    @Test
    fun `같은 키로 동시에 보내도 주문은 하나다`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 10)
        putInCart(user, product, 1)
        val key = UUID.randomUUID()

        val results = concurrently((1..4).map { { orderService.createOrder(user.userId, key, REQUEST) } })

        assertThat(results).containsOnlyNulls()
        assertThat(orderCount(user)).isEqualTo(1)
        assertThat(stock(product)).isEqualTo(9)
    }

    @Test
    fun `주문 뒤에 상품 가격이 바뀌어도 주문 금액은 그대로다`() {
        val user = users.signUp()
        val product = data.product(data.category(), price = 10_000)
        putInCart(user, product, 1)
        val id = id(order(user))

        jdbc.update("update products set price = 99000 where id = ?", product.id)

        assertThat(get(user, id)).bodyJson().extractingPath("$.lines[0].unitPrice.amount").isEqualTo(10_000)
    }

    @Test
    fun `목록은 최신 주문 먼저이고 남의 주문은 목록에도 상세에도 없다`() {
        val user = users.signUp()
        val other = users.signUp()
        val category = data.category()
        val ids = (1..3).map { putInCart(user, data.product(category), 1); id(order(user)) }
        putInCart(other, data.product(category), 1)
        val othersOrder = id(order(other))

        val page = mvc.get().uri("/api/v1/orders?size=2").signedIn(user).exchange()
        assertThat(page).hasStatus(HttpStatus.OK)
        assertThat(page).bodyJson().extractingPath("$.content[*].id").asArray().containsExactly(ids[2].toString(), ids[1].toString())
        assertThat(page).bodyJson().extractingPath("$.content[0].lineCount").isEqualTo(1)
        assertThat(page).bodyJson().extractingPath("$.page.totalElements").isEqualTo(3)

        assertThat(get(user, othersOrder)).hasStatus(HttpStatus.NOT_FOUND)
        assertThat(get(user, UuidV7.generate())).hasStatus(HttpStatus.NOT_FOUND)
        assertThat(mvc.get().uri("/api/v1/orders?size=61").signedIn(user).exchange()).hasStatus(HttpStatus.BAD_REQUEST)
    }

    @Test
    fun `주문번호는 주문한 날짜와 시퀀스 번호이고, 나중 주문의 번호가 더 크다`() {
        val user = users.signUp()
        val category = data.category()
        val numbers =
            (1..2).map {
                putInCart(user, data.product(category), 1)
                JsonPath.read<String>(order(user).response.contentAsString, "$.orderNumber")
            }

        assertThat(numbers.map { it.substringBefore('-') }).containsOnly(numbers[0].substringBefore('-'))
        assertThat(numbers[1].substringAfter('-').toLong()).isGreaterThan(numbers[0].substringAfter('-').toLong())
    }

    @Test
    fun `UUID가 아닌 주문 id는 400 VALIDATION_FAILED이고 필드 이름은 orderId다`() {
        val user = users.signUp()

        val requests =
            mapOf(
                "GET 0" to mvc.get().uri("/api/v1/orders/0"),
                "GET not-a-uuid" to mvc.get().uri("/api/v1/orders/not-a-uuid"),
                "cancel" to mvc.post().uri("/api/v1/orders/0/cancel"),
                "checkout" to mvc.post().uri("/api/v1/orders/abc/payment/checkout"),
            )
        for ((path, request) in requests) {
            val result = request.signedIn(user).exchange()
            assertThat(result).describedAs(path).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).describedAs(path).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
            assertThat(result).describedAs(path).bodyJson().extractingPath("$.errors[0].field").isEqualTo("orderId")
        }
    }

    /** 각 작업을 동시에 실행한다. 성공은 null, 실패는 그 예외다. */
    @Test
    fun `주문서에서 확인한 장바구니와 지금 장바구니가 같을 때만 주문한다`() {
        val user = users.signUp()
        val category = data.category()
        val coat = data.product(category, name = "울 코트", price = 30_000, stockQuantity = 10)
        val shirt = data.product(category, name = "셔츠", price = 9_000, stockQuantity = 10)
        putInCart(user, coat, 1)
        putInCart(user, shirt, 2)
        fun withExpected(vararg items: Pair<Product, Int>): String =
            ADDRESS_BODY.dropLast(1) + ""","expectedItems":[""" +
                items.joinToString(",") { (product, quantity) -> """{"productId":"${product.id}","quantity":$quantity}""" } + "]}"

        // 다른 탭에서 수량을 바꿨거나, 항목을 더했거나 뺐다
        for (changed in listOf(withExpected(coat to 1, shirt to 1), withExpected(coat to 1), withExpected(coat to 1, shirt to 2, coat to 1))) {
            val result = order(user, body = changed)

            assertThat(result).hasStatus(HttpStatus.CONFLICT)
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("CART_CHANGED")
        }
        assertThat(orderCount(user)).isZero()
        assertThat(stock(coat)).isEqualTo(10)
        assertThat(JsonPath.read<List<Any>>(cart(user).response.contentAsString, "$.items")).hasSize(2)

        // 순서는 보지 않는다
        assertThat(order(user, body = withExpected(shirt to 2, coat to 1))).hasStatus(HttpStatus.CREATED)
    }

    private fun concurrently(tasks: List<() -> Any>): List<ErrorResponseException?> {
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            return pool.invokeAll(tasks.map { task -> Callable { task() } }).map {
                try {
                    it.get()
                    null
                } catch (e: ExecutionException) {
                    e.cause as? ErrorResponseException ?: throw e
                }
            }
        } finally {
            pool.shutdown()
        }
    }

    private fun putInCart(user: SignedIn, product: Product, quantity: Int) {
        val result = mvc.put().uri("/api/v1/cart/items/{id}", product.id).signedIn(user)
            .contentType(MediaType.APPLICATION_JSON).content("""{"quantity":$quantity}""").exchange()
        assertThat(result).hasStatus(HttpStatus.OK)
    }

    private fun order(user: SignedIn, key: UUID = UUID.randomUUID(), body: String = ADDRESS_BODY): MvcTestResult =
        mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", key.toString())
            .contentType(MediaType.APPLICATION_JSON).content(body).exchange()

    private fun get(user: SignedIn, id: UUID): MvcTestResult = mvc.get().uri("/api/v1/orders/{id}", id).signedIn(user).exchange()

    private fun cart(user: SignedIn): MvcTestResult = mvc.get().uri("/api/v1/cart").signedIn(user).exchange()

    private fun id(result: MvcTestResult): UUID = UUID.fromString(JsonPath.read<String>(result.response.contentAsString, "$.id"))

    private fun stock(product: Product): Int =
        jdbc.queryForObject("select stock_quantity from products where id = ?", Int::class.java, product.id)!!

    private fun orderCount(user: SignedIn): Int =
        jdbc.queryForObject("select count(*) from orders where user_id = ?", Int::class.java, user.userId)!!

    private companion object {
        const val ADDRESS_BODY =
            """{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}"""
        val REQUEST =
            CreateOrderRequest(
                ShippingAddress(recipient = "김테스트", phone = "010-1234-5678", postalCode = "06236", address1 = "서울시 강남구 테헤란로 1"),
            )
    }
}
