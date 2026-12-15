package club.happycupcake.commerce.orders

import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.docs.ApiDocs.document
import club.happycupcake.commerce.docs.ApiDocs.imageFields
import club.happycupcake.commerce.docs.ApiDocs.moneyFields
import club.happycupcake.commerce.docs.ApiDocs.pageFields
import club.happycupcake.commerce.docs.ApiDocs.problemFields
import club.happycupcake.commerce.docs.ApiDocs.validationProblemFields
import club.happycupcake.commerce.docs.ApiDocs.xsrfHeader
import club.happycupcake.commerce.docs.ApiDocsTest
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema.Companion.schema
import com.epages.restdocs.apispec.SimpleType
import com.jayway.jsonpath.JsonPath
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/** 주문 API 문서. 동작은 [OrderApiTest]가 확인한다. */
@ApiDocsTest
@Import(CatalogTestData::class, TestUsers::class)
class OrderApiDocsTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
) {

    @Test
    fun createOrder() {
        val user = userWithCart()

        assertThat(order(user)).hasStatus(HttpStatus.CREATED).apply(document("createOrder", createOrder("OrderResponse", *orderFields())))
    }

    @Test
    fun `createOrder - 같은 키로 다시 보냄`() {
        val user = userWithCart()
        val key = UUID.randomUUID()
        order(user, key)

        assertThat(order(user, key)).hasStatus(HttpStatus.OK).apply(document("createOrder-replayed", createOrder("OrderResponse", *orderFields())))
    }

    @Test
    fun `createOrder - 빈 장바구니`() {
        assertThat(order(users.signUp())).hasStatus(HttpStatus.CONFLICT)
            .apply(document("createOrder-cart-empty", createOrder("Problem", *problemFields())))
    }

    @Test
    fun `createOrder - 재고 부족`() {
        val user = users.signUp()
        val product = data.product(data.category(), name = "한정판 코트", stockQuantity = 2)
        putInCart(user, product.id!!, 2)
        val rival = users.signUp()
        putInCart(rival, product.id!!, 2)
        order(rival)

        assertThat(order(user)).hasStatus(HttpStatus.CONFLICT).apply(document("createOrder-out-of-stock", createOrder("Problem", *problemFields())))
    }

    @Test
    fun `createOrder - 다른 본문에 같은 키`() {
        val user = userWithCart()
        val key = UUID.randomUUID()
        order(user, key)

        assertThat(order(user, key, BODY.replace("김테스트", "박테스트"))).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
            .apply(document("createOrder-key-reused", createOrder("Problem", *problemFields())))
    }

    @Test
    fun `createOrder - 잘못된 배송지`() {
        val result = order(userWithCart(), body = """{"shippingAddress":{"recipient":"김테스트","phone":"02-123","postalCode":"06236","address1":"서울"}}""")

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).apply(document("createOrder-invalid", createOrder("Problem", *validationProblemFields())))
    }

    @Test
    fun listOrders() {
        val user = userWithCart()
        order(user)
        putInCart(user, data.product(data.category(), name = "린넨 셔츠").id!!, 1)
        order(user)

        val result = mvc.perform(get("/api/v1/orders").param("page", "0").param("size", "20").signedIn(user))

        assertThat(result).hasStatus(HttpStatus.OK).apply(
            document(
                "listOrders",
                ResourceSnippetParameters.builder()
                    .tag(TAG)
                    .summary("주문 목록")
                    .description("최신 주문 먼저(createdAt 내림차순, 같으면 id 내림차순). 로그인한 사용자의 주문만 준다.")
                    .queryParameters(
                        parameterWithName("page").type(SimpleType.INTEGER).description("페이지 번호. 0부터, 기본 0").optional(),
                        parameterWithName("size").type(SimpleType.INTEGER).description("페이지 크기. 1에서 60, 기본 20").optional(),
                    )
                    .responseSchema(schema("OrderPageResponse"))
                    .responseFields(
                        *pageFields(),
                        fieldWithPath("content").type(JsonFieldType.ARRAY).description("주문"),
                        fieldWithPath("content[].id").type(JsonFieldType.NUMBER).description("주문 id"),
                        fieldWithPath("content[].orderNumber").type(JsonFieldType.STRING).description("주문번호. 만든 날짜와 id. 예 `20261124-000123`"),
                        fieldWithPath("content[].status").type(JsonFieldType.STRING).description(STATUS),
                        fieldWithPath("content[].createdAt").type(JsonFieldType.STRING).description("주문한 시각"),
                        *moneyFields("content[].total", "결제 금액"),
                        fieldWithPath("content[].firstLineName").type(JsonFieldType.STRING).description("첫 항목의 상품명"),
                        fieldWithPath("content[].lineCount").type(JsonFieldType.NUMBER).description("항목 수"),
                    )
                    .build(),
            ),
        )
    }

    @Test
    fun getOrder() {
        val user = userWithCart()
        val id = JsonPath.read<Number>(order(user).response.contentAsString, "$.id")

        assertThat(mvc.perform(get("/api/v1/orders/{orderId}", id).signedIn(user))).hasStatus(HttpStatus.OK)
            .apply(document("getOrder", getOrder("OrderResponse", *orderFields())))
    }

    @Test
    fun `getOrder - 없거나 남의 주문`() {
        val other = userWithCart()
        val id = JsonPath.read<Number>(order(other).response.contentAsString, "$.id")

        assertThat(mvc.perform(get("/api/v1/orders/{orderId}", id).signedIn(users.signUp()))).hasStatus(HttpStatus.NOT_FOUND)
            .apply(document("getOrder-not-found", getOrder("Problem", *problemFields())))
    }

    private fun userWithCart(): SignedIn {
        val user = users.signUp()
        val category = data.category()
        putInCart(user, data.product(category, name = "울 코트", price = 189_000).id!!, 1)
        putInCart(user, data.product(category, name = "니트 머플러", price = 29_000).id!!, 2)
        return user
    }

    private fun putInCart(user: SignedIn, productId: Long, quantity: Int) {
        val result = mvc.perform(
            put("/api/v1/cart/items/{productId}", productId).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":$quantity}"""),
        )
        assertThat(result).hasStatus(HttpStatus.OK)
    }

    private fun order(user: SignedIn, key: UUID = UUID.randomUUID(), body: String = BODY): MvcTestResult =
        mvc.perform(
            post("/api/v1/orders").signedIn(user).header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body),
        )

    private fun createOrder(responseSchema: String, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("주문 생성")
            .description(
                "지금 장바구니 전체로 주문을 만든다. 한 트랜잭션에서 재고를 예약(차감)하고, 주문을 `PENDING_PAYMENT`로 만들고, 장바구니를 비운다. " +
                    "하나라도 실패하면 아무것도 바뀌지 않는다. 결제 기한은 만든 시각부터 30분이다.\n\n" +
                    "같은 `Idempotency-Key`로 다시 보내면 새 주문 없이 처음 주문을 200으로 준다. 같은 키를 다른 본문에 쓰면 422 `IDEMPOTENCY_KEY_REUSED`다. " +
                    "실패한 요청의 키는 남지 않으므로 같은 키로 다시 보내면 처음부터 처리한다.\n\n" +
                    "빈 장바구니는 409 `CART_EMPTY`, 재고가 모자란 상품이 있으면 409 `OUT_OF_STOCK`이다.",
            )
            .requestHeaders(
                xsrfHeader(),
                headerWithName("Idempotency-Key").description("클라이언트가 만든 UUID. 주문 버튼을 누를 때마다 새로 만들고, 같은 주문을 다시 보낼 때는 같은 값을 쓴다"),
            )
            .requestSchema(schema("CreateOrderRequest"))
            .requestFields(
                fieldWithPath("shippingAddress").type(JsonFieldType.OBJECT).description("배송지"),
                fieldWithPath("shippingAddress.recipient").type(JsonFieldType.STRING).description("받는 사람. 1~30자"),
                fieldWithPath("shippingAddress.phone").type(JsonFieldType.STRING).description("휴대폰 번호. `01X-XXXX-XXXX`, 하이픈은 빼도 된다"),
                fieldWithPath("shippingAddress.postalCode").type(JsonFieldType.STRING).description("우편번호 5자리"),
                fieldWithPath("shippingAddress.address1").type(JsonFieldType.STRING).description("주소. 1~100자"),
                fieldWithPath("shippingAddress.address2").type(JsonFieldType.STRING).description("상세 주소. 100자까지").optional(),
                fieldWithPath("shippingAddress.memo").type(JsonFieldType.STRING).description("배송 메모. 100자까지").optional(),
            )
            .responseSchema(schema(responseSchema))
            .responseFields(*responseFields)
            .build()

    private fun getOrder(responseSchema: String, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("주문 상세")
            .description("없거나 다른 사용자의 주문이면 404다.")
            .pathParameters(parameterWithName("orderId").type(SimpleType.INTEGER).description("주문 id"))
            .responseSchema(schema(responseSchema))
            .responseFields(*responseFields)
            .build()

    private fun orderFields(): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("id").type(JsonFieldType.NUMBER).description("주문 id"),
            fieldWithPath("orderNumber").type(JsonFieldType.STRING).description("주문번호. 만든 날짜와 id. 예 `20261124-000123`"),
            fieldWithPath("status").type(JsonFieldType.STRING).description(STATUS),
            fieldWithPath("createdAt").type(JsonFieldType.STRING).description("주문한 시각. ISO-8601, 오프셋 포함"),
            fieldWithPath("paymentDueAt").type(JsonFieldType.STRING).description("결제 기한. `PENDING_PAYMENT`일 때만 값이 있고 그 밖에는 null").optional(),
            fieldWithPath("paidAt").type(JsonFieldType.STRING).description("결제한 시각. 결제 전이면 null").optional(),
            fieldWithPath("cancelledAt").type(JsonFieldType.STRING).description("취소한 시각. 취소 전이면 null").optional(),
            fieldWithPath("lines").type(JsonFieldType.ARRAY).description("장바구니에 담은 순서대로. 주문할 때의 상품명, 사진, 가격이다"),
            fieldWithPath("lines[].productId").type(JsonFieldType.NUMBER).description("상품 id"),
            fieldWithPath("lines[].name").type(JsonFieldType.STRING).description("주문할 때의 상품명"),
            *imageFields("lines[].thumbnail"),
            *moneyFields("lines[].unitPrice", "주문할 때의 가격"),
            fieldWithPath("lines[].quantity").type(JsonFieldType.NUMBER).description("수량"),
            *moneyFields("lines[].lineTotal", "unitPrice × quantity"),
            *moneyFields("subtotal", "lineTotal의 합"),
            *moneyFields("shippingFee", "주문할 때 정한 배송비"),
            *moneyFields("total", "결제 금액. subtotal + shippingFee"),
            fieldWithPath("shippingAddress").type(JsonFieldType.OBJECT).description("배송지"),
            fieldWithPath("shippingAddress.recipient").type(JsonFieldType.STRING).description("받는 사람"),
            fieldWithPath("shippingAddress.phone").type(JsonFieldType.STRING).description("휴대폰 번호"),
            fieldWithPath("shippingAddress.postalCode").type(JsonFieldType.STRING).description("우편번호"),
            fieldWithPath("shippingAddress.address1").type(JsonFieldType.STRING).description("주소"),
            fieldWithPath("shippingAddress.address2").type(JsonFieldType.STRING).description("상세 주소. 없으면 뺀다").optional(),
            fieldWithPath("shippingAddress.memo").type(JsonFieldType.STRING).description("배송 메모. 없으면 뺀다").optional(),
            fieldWithPath("payment").type(JsonFieldType.OBJECT).description("결제 정보. 결제 전이면 null").optional(),
            fieldWithPath("allowedActions").type(JsonFieldType.ARRAY)
                .description("지금 할 수 있는 행동. `PENDING_PAYMENT`는 `[PAY, CANCEL]`, `PAID`는 `[CANCEL]`, 그 밖에는 `[]`. 프론트엔드는 이 배열로 버튼을 정한다"),
        )

    private companion object {
        const val TAG = "주문"
        const val STATUS = "`PENDING_PAYMENT`, `PAID`, `SHIPPED`, `DELIVERED`, `CANCELLED`"
        const val BODY =
            """{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1","address2":"101호"}}"""
    }
}
