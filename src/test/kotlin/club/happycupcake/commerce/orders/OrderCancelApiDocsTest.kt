package club.happycupcake.commerce.orders

import club.happycupcake.commerce.catalog.CatalogTestData
import club.happycupcake.commerce.docs.ApiDocs.document
import club.happycupcake.commerce.docs.ApiDocs.orderFields
import club.happycupcake.commerce.docs.ApiDocs.problemFields
import club.happycupcake.commerce.docs.ApiDocs.xsrfHeader
import club.happycupcake.commerce.docs.ApiDocsTest
import club.happycupcake.commerce.support.SignedIn
import club.happycupcake.commerce.support.TestUsers
import club.happycupcake.commerce.support.signedIn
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
import org.springframework.test.web.servlet.assertj.MockMvcTester

/** 주문 취소 API 문서. 동작은 [OrderCancelApiTest]가 확인한다. 환불 실패 예시는 [club.happycupcake.commerce.payments.PaymentApiDocsTest]에 있다. */
@ApiDocsTest
@Import(CatalogTestData::class, TestUsers::class)
class OrderCancelApiDocsTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val users: TestUsers,
    @Autowired private val jdbc: JdbcTemplate,
) {

    @Test
    fun cancelOrder() {
        val user = users.signUp()
        val id = order(user)

        assertThat(mvc.perform(post("/api/v1/orders/{orderId}/cancel", id).signedIn(user))).hasStatus(HttpStatus.OK)
            .apply(document("cancelOrder", cancelOrder("OrderResponse", *orderFields())))
    }

    @Test
    fun `cancelOrder - 배송이 시작된 주문`() {
        val user = users.signUp()
        val id = order(user)
        jdbc.update("update orders set status = 'SHIPPED' where id = ?", id)

        assertThat(mvc.perform(post("/api/v1/orders/{orderId}/cancel", id).signedIn(user))).hasStatus(HttpStatus.CONFLICT)
            .apply(document("cancelOrder-not-cancellable", cancelOrder("Problem", *problemFields())))
    }

    private fun order(user: SignedIn): Long {
        val product = data.product(data.category(), name = "울 코트", price = 189_000)
        assertThat(
            mvc.perform(put("/api/v1/cart/items/{productId}", product.id!!).signedIn(user).contentType(MediaType.APPLICATION_JSON).content("""{"quantity":1}""")),
        ).hasStatus(HttpStatus.OK)
        val result = mvc.perform(
            post("/api/v1/orders").signedIn(user).header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"shippingAddress":{"recipient":"김테스트","phone":"010-1234-5678","postalCode":"06236","address1":"서울시 강남구 테헤란로 1"}}"""),
        )
        return JsonPath.read<Number>(result.response.contentAsString, "$.id").toLong()
    }

    companion object {
        /** 취소 문서. 환불 실패 예시를 적는 결제 문서 테스트도 같은 설명을 쓴다. */
        fun cancelOrder(responseSchema: String, vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
            ResourceSnippetParameters.builder()
                .tag("주문")
                .summary("주문 취소")
                .description(
                    "`PENDING_PAYMENT`나 `PAID` 주문을 `CANCELLED`로 바꾸고 예약한 재고를 돌려준다. `PAID`였다면 먼저 토스로 환불한다. " +
                        "이미 취소한 주문은 200과 현재 주문이다. `SHIPPED`, `DELIVERED`는 409 `ORDER_NOT_CANCELLABLE`이다. " +
                        "주문 행을 잠그고 처리하므로 같은 주문의 결제, 취소, 만료가 동시에 와도 하나씩 처리된다. " +
                        "환불이 실패하면 500 `INTERNAL_ERROR`이고 주문은 `PAID` 그대로다.",
                )
                .requestHeaders(xsrfHeader())
                .pathParameters(parameterWithName("orderId").type(SimpleType.INTEGER).description("주문 id"))
                .responseSchema(schema(responseSchema))
                .responseFields(*responseFields)
                .build()
    }
}
