package club.happycupcake.commerce.payments

import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.docs.ApiDocs.document
import club.happycupcake.commerce.docs.ApiDocs.moneyFields
import club.happycupcake.commerce.docs.ApiDocs.orderFields
import club.happycupcake.commerce.docs.ApiDocs.problemFields
import club.happycupcake.commerce.docs.ApiDocs.validationProblemFields
import club.happycupcake.commerce.docs.ApiDocs.xsrfHeader
import club.happycupcake.commerce.docs.ApiDocsTest
import club.happycupcake.commerce.orders.OrderCancelApiDocsTest
import club.happycupcake.commerce.support.FakeTossConfiguration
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
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/** 결제 API 문서. 동작은 [PaymentApiTest]가 확인한다. 토스는 가짜 서버가 흉내 낸다. */
@ApiDocsTest
@Import(CatalogTestData::class, TestUsers::class, FakeTossConfiguration::class)
class PaymentApiDocsTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val jdbc: JdbcTemplate,
) {

    private data class Placed(val user: SignedIn, val orderId: Long, val tossOrderId: String, val amount: Long)

    @Test
    fun startPaymentCheckout() {
        val placed = place()

        assertThat(checkout(placed)).hasStatus(HttpStatus.OK).apply(
            document(
                "startPaymentCheckout",
                checkout(
                    "PaymentCheckoutResponse",
                    fieldWithPath("clientKey").type(JsonFieldType.STRING).description("결제위젯 연동 클라이언트 키(`test_gck_`, `live_gck_`). 백엔드 설정에서 온다"),
                    fieldWithPath("customerKey").type(JsonFieldType.STRING).description("사용자마다 고정된 UUID. 추측할 수 없는 값이다"),
                    fieldWithPath("tossOrderId").type(JsonFieldType.STRING).description("토스에 넘길 주문 id. 주문마다 다르다. `^[A-Za-z0-9_-]{6,64}$`"),
                    fieldWithPath("orderName").type(JsonFieldType.STRING).description("첫 상품명과 \"외 N건\". 100자까지"),
                    *moneyFields("amount", "결제 금액. 주문의 total. 위젯에 그대로 넘기고 바꾸지 않는다"),
                    fieldWithPath("customerName").type(JsonFieldType.STRING).description("사용자 이름"),
                    fieldWithPath("customerEmail").type(JsonFieldType.STRING).description("사용자 이메일. 토스가 결제 내역 메일을 보낸다"),
                ),
            ),
        )
    }

    @Test
    fun `startPaymentCheckout - 결제할 수 없는 주문`() {
        val placed = place()
        jdbc.update("update orders set payment_due_at = now() - interval '1 second' where id = ?", placed.orderId)

        assertThat(checkout(placed)).hasStatus(HttpStatus.CONFLICT)
            .apply(document("startPaymentCheckout-not-payable", checkout("Problem", *problemFields())))
    }

    @Test
    fun confirmPayment() {
        val placed = place()

        assertThat(confirm(placed, "pay_${UUID.randomUUID()}")).hasStatus(HttpStatus.OK)
            .apply(document("confirmPayment", confirm("OrderResponse", *orderFields())))
    }

    @Test
    fun `confirmPayment - 토스 거절`() {
        val placed = place()

        assertThat(confirm(placed, "fail_${UUID.randomUUID()}")).hasStatus(HttpStatus.CONFLICT)
            .apply(document("confirmPayment-rejected", confirm("Problem", *problemFields())))
    }

    @Test
    fun `confirmPayment - 금액이 다름`() {
        val placed = place()

        assertThat(confirm(placed.copy(amount = 1), "pay_${UUID.randomUUID()}")).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
            .apply(document("confirmPayment-amount-mismatch", confirm("Problem", *problemFields())))
    }

    @Test
    fun `confirmPayment - 잘못된 본문`() {
        val placed = place()

        assertThat(confirm(placed.copy(tossOrderId = "bad id!"), "pay_${UUID.randomUUID()}")).hasStatus(HttpStatus.BAD_REQUEST)
            .apply(document("confirmPayment-invalid", confirm("Problem", *validationProblemFields())))
    }

    @Test
    fun `cancelOrder - 환불 실패`() {
        val placed = place()
        assertThat(confirm(placed, "norefund_${UUID.randomUUID()}")).hasStatus(HttpStatus.OK)

        assertThat(mvc.perform(post("/api/v1/orders/{orderId}/cancel", placed.orderId).signedIn(placed.user)))
            .hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
            .apply(document("cancelOrder-refund-failed", OrderCancelApiDocsTest.cancelOrder("Problem", *problemFields())))
    }

    private fun place(): Placed {
        val user = users.signUp()
        val category = data.category()
        for ((name, price) in listOf("울 코트" to 189_000L, "니트 머플러" to 29_000L)) {
            val product = data.product(category, name = name, price = price)
            assertThat(
                mvc.perform(put("/api/v1/cart/items/{productId}", product.id!!).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""")),
            ).hasStatus(HttpStatus.OK)
        }
        val order = mvc.perform(
            post("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}"""),
        )
        val body = order.response.contentAsString
        val orderId = JsonPath.read<Number>(body, "$.id").toLong()
        val tossOrderId = jdbc.queryForObject("select toss_order_id from orders where id = ?", String::class.java, orderId)!!
        return Placed(user, orderId, tossOrderId, JsonPath.read<Number>(body, "$.total.amount").toLong())
    }

    private fun checkout(placed: Placed): MvcTestResult = mvc.perform(post("/api/v1/orders/{orderId}/payment/checkout", placed.orderId).signedIn(placed.user))

    private fun confirm(placed: Placed, paymentKey: String): MvcTestResult =
        mvc.perform(
            post("/api/v1/orders/{orderId}/payment/confirm", placed.orderId).signedIn(placed.user)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"paymentKey":"$paymentKey","tossOrderId":"${placed.tossOrderId}","amount":${placed.amount}}"""),
        )

    private fun checkout(responseSchema: String, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("결제창에 넘길 값 받기")
            .description(
                "토스페이먼츠 결제위젯(SDK v2)을 그릴 값을 준다. 상태를 바꾸지 않으므로 여러 번 불러도 된다. " +
                    "결제 대기가 아니거나 결제 기한이 지났으면 409 `ORDER_NOT_PAYABLE`이다.",
            )
            .requestHeaders(xsrfHeader())
            .pathParameters(parameterWithName("orderId").type(SimpleType.INTEGER).description("주문 id"))
            .responseSchema(schema(responseSchema))
            .responseFields(*responseFields)
            .build()

    private fun confirm(responseSchema: String, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("결제 승인")
            .description(
                "결제창이 successUrl로 돌려준 값으로 결제를 승인한다. `PENDING_PAYMENT` → `PAID`.\n\n" +
                    "1. 결제 대기가 아니거나 기한이 지났으면 토스를 부르지 않고 409 `ORDER_NOT_PAYABLE`.\n" +
                    "2. tossOrderId나 amount가 주문과 다르면 토스를 부르지 않고 422 `PAYMENT_AMOUNT_MISMATCH`.\n" +
                    "3. 토스 승인 API를 부른다. 거절하면 409 `PAYMENT_REJECTED`(`detail`은 토스 메시지, `tossCode`는 토스 코드). 주문은 결제 대기로 남는다.\n" +
                    "4. 승인되면 `PAID`로 바꾸고 주문을 준다. 입금을 기다리는 결제수단(가상계좌)은 바로 취소하고 409 `PAYMENT_REJECTED`다.\n\n" +
                    "같은 paymentKey로 이미 결제한 주문은 토스를 다시 부르지 않고 200이다. 같은 `Idempotency-Key`를 다른 본문이나 다른 주문에 쓰면 " +
                    "422 `IDEMPOTENCY_KEY_REUSED`다. 토스 응답을 받지 못해 승인 여부를 끝내 모르면 500 `INTERNAL_ERROR`이고, 같은 키로 다시 보내면 된다.",
            )
            .requestHeaders(
                xsrfHeader(),
                headerWithName("Idempotency-Key").description("UUID. 프론트엔드는 paymentKey로 만든 UUID v5를 써서 새로 고침해도 같은 값이 온다"),
            )
            .pathParameters(parameterWithName("orderId").type(SimpleType.INTEGER).description("주문 id"))
            .requestSchema(schema("ConfirmPaymentRequest"))
            .requestFields(
                fieldWithPath("paymentKey").type(JsonFieldType.STRING).description("토스가 준 결제 키. 공백 없는 ASCII 200자까지"),
                fieldWithPath("tossOrderId").type(JsonFieldType.STRING).description("successUrl의 `orderId`. startPaymentCheckout이 준 값과 같아야 한다"),
                fieldWithPath("amount").type(JsonFieldType.NUMBER).description("successUrl의 `amount`. 주문 금액과 같아야 한다"),
            )
            .responseSchema(schema(responseSchema))
            .responseFields(*responseFields)
            .build()

    private companion object {
        const val TAG = "결제"
    }
}
