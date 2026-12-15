package club.happycupcake.commerce.cart

import club.happycupcake.commerce.cart.controller.dto.request.SetCartItemRequest
import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.docs.ApiDocs.document
import club.happycupcake.commerce.docs.ApiDocs.imageFields
import club.happycupcake.commerce.docs.ApiDocs.moneyFields
import club.happycupcake.commerce.docs.ApiDocs.problemFields
import club.happycupcake.commerce.docs.ApiDocs.validationProblemFields
import club.happycupcake.commerce.docs.ApiDocs.xsrfHeader
import club.happycupcake.commerce.docs.ApiDocsTest
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
import com.epages.restdocs.apispec.ConstrainedFields
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema.Companion.schema
import com.epages.restdocs.apispec.SimpleType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/** 장바구니 API 문서. 동작은 [CartApiTest]가 확인한다. */
@ApiDocsTest
@Import(CatalogTestData::class, TestUsers::class)
class CartApiDocsTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
) {

    @Test
    fun getCart() {
        val user = users.signUp()
        val category = data.category()
        set(user, data.product(category, name = "울 코트", price = 189_000).id!!, 1)
        set(user, data.product(category, name = "린넨 셔츠", price = 39_000, stockQuantity = 3).id!!, 2)

        val result = mvc.perform(get("/api/v1/cart").signedIn(user))

        assertThat(result).hasStatus(HttpStatus.OK).apply(
            document(
                "getCart",
                ResourceSnippetParameters.builder()
                    .tag(TAG)
                    .summary("장바구니 조회")
                    .description("로그인한 사용자의 장바구니. 비어 있어도 200이다. 금액은 지금 상품 가격으로 서버가 계산한다.")
                    .responseSchema(schema("CartResponse"))
                    .responseFields(*cartFields())
                    .build(),
            ),
        )
    }

    @Test
    fun setCartItem() {
        val user = users.signUp()
        val product = data.product(data.category(), name = "울 코트", price = 189_000)

        val result = set(user, product.id!!, 2)

        assertThat(result).hasStatus(HttpStatus.OK).apply(document("setCartItem", setCartItem("CartResponse", *cartFields())))
    }

    @Test
    fun `setCartItem - maxPerOrder 초과`() {
        val user = users.signUp()
        val product = data.product(data.category(), maxPerOrder = 5)

        val result = set(user, product.id!!, 6)

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).apply(document("setCartItem-invalid", setCartItem("Problem", *validationProblemFields())))
    }

    @Test
    fun `setCartItem - 재고 부족`() {
        val user = users.signUp()
        val product = data.product(data.category(), stockQuantity = 1, maxPerOrder = 5)

        val result = set(user, product.id!!, 2)

        assertThat(result).hasStatus(HttpStatus.CONFLICT).apply(document("setCartItem-out-of-stock", setCartItem("Problem", *problemFields())))
    }

    @Test
    fun `setCartItem - 없는 상품`() {
        val result = set(users.signUp(), Long.MAX_VALUE, 1)

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).apply(document("setCartItem-not-found", setCartItem("Problem", *problemFields())))
    }

    @Test
    fun removeCartItem() {
        val user = users.signUp()
        val category = data.category()
        val product = data.product(category)
        set(user, product.id!!, 1)
        set(user, data.product(category).id!!, 1)

        val result = mvc.perform(delete("/api/v1/cart/items/{productId}", product.id!!).signedIn(user))

        assertThat(result).hasStatus(HttpStatus.OK).apply(
            document(
                "removeCartItem",
                ResourceSnippetParameters.builder()
                    .tag(TAG)
                    .summary("장바구니 항목 삭제")
                    .description("장바구니에 없는 상품이어도 200이다.")
                    .requestHeaders(xsrfHeader())
                    .pathParameters(productIdParameter())
                    .responseSchema(schema("CartResponse"))
                    .responseFields(*cartFields())
                    .build(),
            ),
        )
    }

    @Test
    fun removeCartItems() {
        val user = users.signUp()
        val category = data.category()
        val (a, b, c) = (1..3).map { data.product(category) }
        listOf(a, b, c).forEach { set(user, it.id!!, 1) }

        val result = mvc.perform(delete("/api/v1/cart/items?productId={a}&productId={b}", a.id!!, b.id!!).signedIn(user))

        assertThat(result).hasStatus(HttpStatus.OK).apply(document("removeCartItems", removeCartItems("CartResponse", *cartFields())))
    }

    @Test
    fun `removeCartItems - 잘못된 id`() {
        val result = mvc.perform(delete("/api/v1/cart/items?productId={id}", 0).signedIn(users.signUp()))

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).apply(document("removeCartItems-invalid", removeCartItems("Problem", *validationProblemFields())))
    }

    private fun set(user: SignedIn, productId: Long, quantity: Int): MvcTestResult =
        mvc.perform(
            put("/api/v1/cart/items/{productId}", productId).signedIn(user)
                .contentType(MediaType.APPLICATION_JSON).content("""{"quantity":$quantity}"""),
        )

    private fun setCartItem(responseSchema: String, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("장바구니 수량 지정")
            .description(
                "수량을 더하지 않고 지정한다. 같은 요청을 여러 번 보내도 결과가 같다. 처음 담는 상품은 맨 뒤에 붙고, 이미 담은 상품은 자리를 지킨다. " +
                    "확인 순서는 상품이 있는지(404 `NOT_FOUND`), maxPerOrder(400 `VALIDATION_FAILED`), 재고(409 `OUT_OF_STOCK`)다.",
            )
            .requestHeaders(xsrfHeader())
            .pathParameters(productIdParameter())
            .requestSchema(schema("SetCartItemRequest"))
            .requestFields(ConstrainedFields(SetCartItemRequest::class.java).withPath("quantity").type(JsonFieldType.NUMBER).description("수량. 1 이상, maxPerOrder 이하"))
            .responseSchema(schema(responseSchema))
            .responseFields(*responseFields)
            .build()

    private fun removeCartItems(responseSchema: String, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("장바구니 항목 여러 개 삭제")
            .description(
                "장바구니 화면의 선택 삭제. `?productId=1&productId=2`처럼 이름을 되풀이한다. 한 번에 모두 지우거나 하나도 지우지 않는다. " +
                    "장바구니에 없는 id와 겹친 id는 무시한다. 비었거나 100개를 넘거나 1보다 작은 id가 있으면 400이다.",
            )
            .requestHeaders(xsrfHeader())
            .queryParameters(parameterWithName("productId").type(SimpleType.INTEGER).description("지울 상품 id. 1개 이상 100개 이하"))
            .responseSchema(schema(responseSchema))
            .responseFields(*responseFields)
            .build()

    private fun productIdParameter() = parameterWithName("productId").type(SimpleType.INTEGER).description("상품 id")

    private fun cartFields(): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("items").type(JsonFieldType.ARRAY).description("담은 순서대로"),
            fieldWithPath("items[].productId").type(JsonFieldType.NUMBER).description("상품 id"),
            fieldWithPath("items[].name").type(JsonFieldType.STRING).description("상품명"),
            *imageFields("items[].thumbnail"),
            *moneyFields("items[].unitPrice", "지금 상품 가격"),
            fieldWithPath("items[].quantity").type(JsonFieldType.NUMBER).description("담은 수량. 재고가 줄어도 그대로 둔다"),
            *moneyFields("items[].lineTotal", "unitPrice × quantity"),
            fieldWithPath("items[].stockStatus").type(JsonFieldType.STRING).description("`IN_STOCK`, `LOW_STOCK`, `SOLD_OUT`"),
            fieldWithPath("items[].maxPerOrder").type(JsonFieldType.NUMBER).description("한 주문에 담을 수 있는 최대 수량"),
            fieldWithPath("items[].maxQuantity").type(JsonFieldType.NUMBER)
                .description("지금 지정할 수 있는 최대 수량. min(재고, maxPerOrder). 0이면 품절. quantity보다 작을 수 있다"),
            fieldWithPath("itemCount").type(JsonFieldType.NUMBER).description("수량 합계"),
            *moneyFields("subtotal", "lineTotal의 합"),
            *moneyFields("shippingFee", "배송비. subtotal이 0이거나 freeShippingThreshold 이상이면 0, 아니면 3,000"),
            *moneyFields("freeShippingThreshold", "무료 배송 기준 금액"),
            *moneyFields("total", "subtotal + shippingFee"),
        )

    private companion object {
        const val TAG = "장바구니"
    }
}
