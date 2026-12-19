package club.happycupcake.commerce.cart

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.cart.domain.CartItemRepository
import club.happycupcake.commerce.cart.domain.CartRepository
import club.happycupcake.commerce.cart.service.CartService
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.common.UuidV7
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

/** 장바구니. 규칙은 BACKEND_GUIDE "장바구니"를 따른다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class, TestUsers::class)
class CartApiTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val cartService: CartService,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val carts: CartRepository,
    @Autowired private val cartItems: CartItemRepository,
) {

    @Test
    fun `로그인하지 않으면 401이다`() {
        assertThat(mvc.get().uri("/api/v1/cart").exchange()).hasStatus(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `CSRF 토큰 없이 바꾸려 하면 403이다`() {
        val user = users.signUp()
        val product = data.product(data.category())

        val result = mvc.put().uri("/api/v1/cart/items/{id}", product.id).cookie(user.session)
            .contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange()

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN)
    }

    @Test
    fun `빈 장바구니는 금액이 모두 0이고 무료 배송 기준을 알려 준다`() {
        val result = mvc.get().uri("/api/v1/cart").signedIn(users.signUp()).exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty()
        assertThat(result).bodyJson().extractingPath("$.itemCount").isEqualTo(0)
        assertThat(result).bodyJson().extractingPath("$.subtotal.amount").isEqualTo(0)
        assertThat(result).bodyJson().extractingPath("$.shippingFee.amount").isEqualTo(0)
        assertThat(result).bodyJson().extractingPath("$.total.amount").isEqualTo(0)
        assertThat(result).bodyJson().extractingPath("$.freeShippingThreshold.amount").isEqualTo(50_000)
    }

    @Test
    fun `수량은 더하지 않고 지정하고, 같은 요청을 다시 보내도 결과가 같다`() {
        val user = users.signUp()
        val product = data.product(data.category(), price = 12_000, maxPerOrder = 5)

        set(user, product.id, 2)
        set(user, product.id, 2)
        val result = set(user, product.id, 3)

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(1)
        assertThat(result).bodyJson().extractingPath("$.items[0].quantity").isEqualTo(3)
        assertThat(result).bodyJson().extractingPath("$.items[0].lineTotal.amount").isEqualTo(36_000)
    }

    @Test
    fun `항목은 처음 담은 순서대로이고 수량을 바꿔도 순서가 그대로다`() {
        val user = users.signUp()
        val category = data.category()
        val first = data.product(category)
        val second = data.product(category)

        set(user, first.id, 1)
        set(user, second.id, 1)
        val result = set(user, first.id, 4)

        assertThat(productIds(result)).containsExactly(first.id, second.id)
    }

    @Test
    fun `5만 원 미만이면 배송비 3천 원, 이상이면 무료이고 itemCount는 수량 합계다`() {
        val user = users.signUp()
        val category = data.category()
        val shirt = data.product(category, price = 20_000)
        val pants = data.product(category, price = 15_000)

        set(user, shirt.id, 1)
        val below = set(user, pants.id, 2)
        assertThat(below).bodyJson().extractingPath("$.subtotal.amount").isEqualTo(50_000)
        assertThat(below).bodyJson().extractingPath("$.shippingFee.amount").isEqualTo(0)

        val under = set(user, pants.id, 1)
        assertThat(under).bodyJson().extractingPath("$.itemCount").isEqualTo(2)
        assertThat(under).bodyJson().extractingPath("$.subtotal.amount").isEqualTo(35_000)
        assertThat(under).bodyJson().extractingPath("$.shippingFee.amount").isEqualTo(3_000)
        assertThat(under).bodyJson().extractingPath("$.total.amount").isEqualTo(38_000)
    }

    @Test
    fun `maxPerOrder보다 많으면 400, 1보다 적으면 400, 재고보다 많으면 409 OUT_OF_STOCK, 없는 상품은 404, UUID가 아닌 상품 id는 400이다`() {
        val user = users.signUp()
        val category = data.category()
        val product = data.product(category, stockQuantity = 3, maxPerOrder = 5)

        val overLimit = set(user, product.id, 6)
        assertThat(overLimit).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(overLimit).bodyJson().extractingPath("$.errors[0].field").isEqualTo("quantity")

        assertThat(set(user, product.id, 0)).hasStatus(HttpStatus.BAD_REQUEST)

        val overStock = set(user, product.id, 4)
        assertThat(overStock).hasStatus(HttpStatus.CONFLICT)
        assertThat(overStock).bodyJson().extractingPath("$.code").isEqualTo("OUT_OF_STOCK")

        assertThat(set(user, UuidV7.generate(), 1)).hasStatus(HttpStatus.NOT_FOUND)
        for (path in listOf("/api/v1/cart/items/0", "/api/v1/cart/items/not-a-uuid")) {
            val notUuid = mvc.put().uri(path).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""").exchange()
            assertThat(notUuid).describedAs(path).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(notUuid).describedAs(path).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
            assertThat(notUuid).describedAs(path).bodyJson().extractingPath("$.errors[0].field").isEqualTo("productId")
        }
        assertThat(mvc.delete().uri("/api/v1/cart/items/abc").signedIn(user).exchange()).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(cart(user)).bodyJson().extractingPath("$.items").asArray().isEmpty()
    }

    @Test
    fun `maxQuantity는 재고와 maxPerOrder 중 작은 값이고, 담은 뒤 재고가 줄어도 수량은 그대로 둔다`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 8, maxPerOrder = 5)

        val before = set(user, product.id, 4)
        assertThat(before).bodyJson().extractingPath("$.items[0].maxQuantity").isEqualTo(5)

        jdbc.update("update products set stock_quantity = 2 where id = ?", product.id)
        val after = cart(user)
        assertThat(after).bodyJson().extractingPath("$.items[0].quantity").isEqualTo(4)
        assertThat(after).bodyJson().extractingPath("$.items[0].maxQuantity").isEqualTo(2)
        assertThat(after).bodyJson().extractingPath("$.items[0].stockStatus").isEqualTo("LOW_STOCK")

        jdbc.update("update products set stock_quantity = 0 where id = ?", product.id)
        assertThat(cart(user)).bodyJson().extractingPath("$.items[0].maxQuantity").isEqualTo(0)
    }

    @Test
    fun `항목 하나를 지우고, 없는 항목을 지워도 200이다`() {
        val user = users.signUp()
        val category = data.category()
        val keep = data.product(category)
        val drop = data.product(category)
        set(user, keep.id, 1)
        set(user, drop.id, 1)

        assertThat(productIds(remove(user, drop.id))).containsExactly(keep.id)
        assertThat(productIds(remove(user, drop.id))).containsExactly(keep.id)
    }

    @Test
    fun `여러 개를 한 번에 지우고 장바구니에 없는 id와 겹친 id는 무시한다`() {
        val user = users.signUp()
        val category = data.category()
        val (a, b, c) = (1..3).map { data.product(category) }
        listOf(a, b, c).forEach { set(user, it.id, 1) }

        val result = mvc.delete().uri("/api/v1/cart/items?productId=${a.id}&productId=${a.id}&productId=${c.id}&productId=${UuidV7.generate()}")
            .signedIn(user).exchange()

        assertThat(productIds(result)).containsExactly(b.id)
    }

    @Test
    fun `여러 개 지우기에서 id가 없거나 100개를 넘거나 UUID가 아닌 값이 있으면 400이고 아무것도 지우지 않는다`() {
        val user = users.signUp()
        val product = data.product(data.category())
        set(user, product.id, 1)

        val tooMany = (1..101).joinToString("&") { "productId=${UuidV7.generate()}" }
        for (query in listOf("", "productId=", tooMany, "productId=${product.id}&productId=0", "productId=${product.id}&productId=abc")) {
            val result = mvc.delete().uri("/api/v1/cart/items?$query").signedIn(user).exchange()
            assertThat(result).describedAs(query.take(30)).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result).describedAs(query.take(30)).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED")
            assertThat(result).describedAs(query.take(30)).bodyJson().extractingPath("$.errors[0].field").isEqualTo("productId")
        }
        assertThat(productIds(cart(user))).containsExactly(product.id)
    }

    @Test
    fun `처음 쓰는 사용자의 동시 요청도 장바구니 하나에 모두 담긴다`() {
        val user = users.signUp()
        val category = data.category()
        val products = (1..8).map { data.product(category) }

        val pool = Executors.newFixedThreadPool(8)
        try {
            pool.invokeAll(products.map { p -> Callable { cartService.setItem(user.userId, p.id, 1) } }).forEach { it.get() }
        } finally {
            pool.shutdown()
        }

        assertThat(productIds(cart(user))).containsExactlyInAnyOrderElementsOf(products.map { it.id })
        assertThat(jdbc.queryForObject("select count(*) from carts where user_id = ?", Int::class.java, user.userId)).isEqualTo(1)
    }

    @Test
    fun `담은 뒤 판매를 멈춘(삭제된) 상품은 장바구니에 보이지 않고, 그 상품을 빼고 주문한다`() {
        val user = users.signUp()
        val product = data.product(data.category())
        assertThat(set(user, product.id, 1)).hasStatus(HttpStatus.OK)
        val cart = carts.findByUserId(user.userId)!!
        val item = cartItems.findByCartIdAndProductId(cart.id, product.id)!!
        assertThat(listOf(cart.createdAt, cart.updatedAt, item.createdAt, item.updatedAt)).doesNotContainNull()

        jdbc.update("update products set deleted_at = now() where id = ?", product.id)

        assertThat(cart(user)).bodyJson().extractingPath("$.items").asArray().isEmpty()
        fun order(expectedItems: String) =
            mvc.post().uri("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"shippingAddress":{"recipient":"김테스트","phone":"01012345678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}$expectedItems}""")
                .exchange()
        val empty = order("")
        assertThat(empty).hasStatus(HttpStatus.CONFLICT)
        assertThat(empty).bodyJson().extractingPath("$.code").isEqualTo("CART_EMPTY")

        // 주문서는 화면에 보이는 장바구니를 expectedItems로 보낸다.
        val other = data.product(data.category())
        assertThat(set(user, other.id, 1)).hasStatus(HttpStatus.OK)
        val placed = order(""","expectedItems":[{"productId":"${other.id}","quantity":1}]""")
        assertThat(placed).hasStatus(HttpStatus.CREATED)
        assertThat(placed).bodyJson().extractingPath("$.lines[*].productId").asArray().containsExactly(other.id.toString())
        assertThat(cartItems.findByCartIdAndProductId(cart.id, product.id)).isNull()
    }

    private fun set(user: SignedIn, productId: UUID, quantity: Int): MvcTestResult =
        mvc.put().uri("/api/v1/cart/items/{id}", productId).signedIn(user)
            .contentType(MediaType.APPLICATION_JSON).content("""{"quantity":$quantity}""").exchange()

    private fun remove(user: SignedIn, productId: UUID): MvcTestResult =
        mvc.delete().uri("/api/v1/cart/items/{id}", productId).signedIn(user).exchange()

    private fun cart(user: SignedIn): MvcTestResult = mvc.get().uri("/api/v1/cart").signedIn(user).exchange()

    private fun productIds(result: MvcTestResult): List<UUID> {
        assertThat(result).hasStatus(HttpStatus.OK)
        return JsonPath.read<List<String>>(result.response.contentAsString, "$.items[*].productId").map(UUID::fromString)
    }
}
