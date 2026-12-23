package club.happycupcake.commerce.docs

import club.happycupcake.commerce.TestcontainersConfiguration
import com.epages.restdocs.apispec.HeaderDescriptorWithType
import com.epages.restdocs.apispec.ParameterDescriptorWithType
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceDocumentation.resource
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.SimpleType
import org.springframework.boot.restdocs.test.autoconfigure.AutoConfigureRestDocs
import org.springframework.boot.restdocs.test.autoconfigure.RestDocsMockMvcConfigurationCustomizer
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.restdocs.constraints.Constraint
import org.springframework.restdocs.mockmvc.MockMvcRestDocumentation
import org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.snippet.Attributes
import org.springframework.restdocs.snippet.Attributes.key
import org.springframework.test.web.servlet.ResultHandler

/**
 * API 문서를 만드는 테스트. 실제 PostgreSQL과 Redis로 요청을 보내고, 통과한 요청과 응답을 REST Docs 스니펫으로 남긴다.
 * `./gradlew openapi3`가 스니펫을 모아 OpenAPI 문서를 만든다.
 *
 * 문서에 적지 않은 응답 필드가 있으면 테스트가 실패한다. 응답 모양이 바뀌면 문서도 같이 고쳐야 한다.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureRestDocs
@Import(TestcontainersConfiguration::class, ApiDocsTestConfiguration::class)
annotation class ApiDocsTest

@TestConfiguration(proxyBeanMethods = false)
class ApiDocsTestConfiguration {

    @Bean
    fun prettyPrintedDocs() = RestDocsMockMvcConfigurationCustomizer {
        it.operationPreprocessors()
            .withRequestDefaults(prettyPrint())
            .withResponseDefaults(prettyPrint())
    }
}

object ApiDocs {

    /**
     * id의 모양. 계약은 `type: string, format: uuid`다. restdocs-api-spec 0.20.2는 OpenAPI `format`을 쓰지 못하므로 같은 뜻의 `pattern`을 남긴다.
     * 필드 스키마는 `javax.validation.constraints.Pattern` 이름만 읽고 파라미터는 javax와 jakarta를 모두 읽어서 javax 이름을 쓴다.
     */
    const val UUID_PATTERN = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"

    private fun uuidPattern(): Attributes.Attribute =
        key("validationConstraints").value(listOf(Constraint("javax.validation.constraints.Pattern", mapOf("regexp" to UUID_PATTERN))))

    /** 응답의 id 필드. 문자열이고 [UUID_PATTERN] 모양이다. */
    fun idField(path: String, description: String): FieldDescriptor =
        fieldWithPath(path).type(JsonFieldType.STRING).description("$description. UUIDv7 문자열").attributes(uuidPattern())

    /** 경로와 쿼리의 id. UUID 형식이 아니면 400 `VALIDATION_FAILED`다. */
    fun idParameter(name: String, description: String): ParameterDescriptorWithType =
        parameterWithName(name).type(SimpleType.STRING).description("$description. UUID 형식이 아니면 400").attributes(uuidPattern())

    /** 같은 경로와 메서드의 스니펫은 OpenAPI 문서에서 한 operation으로 합쳐지고, 각 스니펫이 응답 예시 하나가 된다. */
    fun document(identifier: String, parameters: ResourceSnippetParameters): ResultHandler =
        MockMvcRestDocumentation.document(identifier, resource(parameters))

    fun xsrfHeader(): HeaderDescriptorWithType =
        headerWithName("X-XSRF-TOKEN").description("`XSRF-TOKEN` 쿠키 값. 상태를 바꾸는 요청에 필요하다. 쿠키는 아무 API 응답에서나 받는다")

    /** 계약의 `Problem` 스키마. 모든 오류 응답이 이 모양이다. */
    fun problemFields(): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("type").type(JsonFieldType.STRING).description("RFC 9457 type. 지금은 늘 `about:blank`"),
            fieldWithPath("title").type(JsonFieldType.STRING).description("HTTP 상태 문구"),
            fieldWithPath("status").type(JsonFieldType.NUMBER).description("HTTP 상태 코드"),
            fieldWithPath("detail").type(JsonFieldType.STRING).description("사용자에게 보여 줄 수 있는 설명"),
            fieldWithPath("instance").type(JsonFieldType.STRING).description("요청 경로").optional(),
            fieldWithPath("code").type(JsonFieldType.STRING).description("오류 코드. 클라이언트는 이 값으로 분기한다"),
            // OpenAPI에는 같은 이름의 스키마가 하나만 남으므로 Problem을 쓰는 모든 문서가 이 선택 필드를 같이 적는다.
            fieldWithPath("tossCode").type(JsonFieldType.STRING).description("`PAYMENT_REJECTED`일 때만. 토스 오류 코드. 예 `REJECT_CARD_PAYMENT`").optional(),
            fieldWithPath("humanCheckSiteKey").type(JsonFieldType.STRING).description("`HUMAN_CHECK_REQUIRED`일 때만. Turnstile 위젯을 그릴 공개 사이트 키").optional(),
        )

    /** `VALIDATION_FAILED`의 필드별 오류. */
    fun validationProblemFields(): Array<FieldDescriptor> =
        problemFields() +
            arrayOf(
                fieldWithPath("errors[].field").type(JsonFieldType.STRING).description("잘못된 요청 필드"),
                fieldWithPath("errors[].message").type(JsonFieldType.STRING).description("그 필드의 오류 설명"),
            )

    fun moneyFields(path: String, description: String): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("$path.amount").type(JsonFieldType.NUMBER).description("$description. 원 단위 정수"),
            fieldWithPath("$path.currency").type(JsonFieldType.STRING).description("항상 `KRW`"),
        )

    /** 할인 중일 때만 오는 정가와 할인율. 할인하지 않으면 필드가 없다(null이 아니다). */
    fun listPriceFields(prefix: String): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("${prefix}listPrice").type(JsonFieldType.OBJECT).description("정가. 할인 중일 때만 있고 price보다 크다").optional(),
            fieldWithPath("${prefix}listPrice.amount").type(JsonFieldType.NUMBER).description("정가. 원 단위 정수").optional(),
            fieldWithPath("${prefix}listPrice.currency").type(JsonFieldType.STRING).description("항상 `KRW`").optional(),
            fieldWithPath("${prefix}discountRate").type(JsonFieldType.NUMBER)
                .description("할인율(%), 1에서 99. `floor((listPrice - price) * 100 / listPrice)`. 프론트엔드는 다시 계산하지 않는다")
                .optional(),
        )

    fun imageFields(path: String): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("$path.url").type(JsonFieldType.STRING).description("사진 주소"),
            fieldWithPath("$path.alt").type(JsonFieldType.STRING).description("대체 텍스트. 장식 사진이면 빈 문자열"),
            fieldWithPath("$path.width").type(JsonFieldType.NUMBER).description("너비(px)"),
            fieldWithPath("$path.height").type(JsonFieldType.NUMBER).description("높이(px)"),
        )

    fun categoryFields(prefix: String): Array<FieldDescriptor> =
        arrayOf(
            idField("${prefix}id", "카테고리 id"),
            fieldWithPath("${prefix}slug").type(JsonFieldType.STRING).description("상품 목록 `category` 필터에 쓰는 값"),
            fieldWithPath("${prefix}name").type(JsonFieldType.STRING).description("카테고리 이름"),
        )

    fun productSummaryFields(prefix: String): Array<FieldDescriptor> =
        arrayOf(
            idField("${prefix}id", "상품 id"),
            fieldWithPath("${prefix}brand").type(JsonFieldType.STRING).description("브랜드 이름"),
            fieldWithPath("${prefix}name").type(JsonFieldType.STRING).description("상품명"),
            *moneyFields("${prefix}price", "지금 파는 가격. 할인 중이면 할인가"),
            *listPriceFields(prefix),
            *imageFields("${prefix}thumbnail"),
            fieldWithPath("${prefix}stockStatus").type(JsonFieldType.STRING).description("`IN_STOCK` 10개 이상, `LOW_STOCK` 1~9개, `SOLD_OUT` 0개"),
            *categoryFields("${prefix}category."),
        )

    /** Spring Data `PagedModel`의 페이지 정보. */
    fun pageFields(): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("page.size").type(JsonFieldType.NUMBER).description("페이지 크기"),
            fieldWithPath("page.number").type(JsonFieldType.NUMBER).description("페이지 번호. 0부터"),
            fieldWithPath("page.totalElements").type(JsonFieldType.NUMBER).description("전체 개수"),
            fieldWithPath("page.totalPages").type(JsonFieldType.NUMBER).description("전체 페이지 수"),
        )

    const val ORDER_STATUS = "`PENDING_PAYMENT`, `PAID`, `SHIPPED`, `DELIVERED`, `CANCELLED`"

    /** `OrderResponse`. 주문을 돌려주는 모든 API가 같이 쓴다. */
    fun orderFields(): Array<FieldDescriptor> =
        arrayOf(
            idField("id", "주문 id"),
            fieldWithPath("orderNumber").type(JsonFieldType.STRING).description("주문번호. 주문한 날짜와 일련번호. 예 `20261124-000123`"),
            fieldWithPath("status").type(JsonFieldType.STRING).description(ORDER_STATUS),
            fieldWithPath("createdAt").type(JsonFieldType.STRING).description("주문한 시각. ISO-8601, 오프셋 포함"),
            fieldWithPath("paymentDueAt").type(JsonFieldType.STRING).description("결제 기한. `PENDING_PAYMENT`일 때만 값이 있고 그 밖에는 null").optional(),
            fieldWithPath("paidAt").type(JsonFieldType.STRING).description("결제한 시각. 결제 전이면 null").optional(),
            fieldWithPath("cancelledAt").type(JsonFieldType.STRING).description("취소한 시각. 취소 전이면 null").optional(),
            fieldWithPath("lines").type(JsonFieldType.ARRAY).description("장바구니에 담은 순서대로. 주문할 때의 상품명, 사진, 가격이다"),
            idField("lines[].productId", "상품 id"),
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
            fieldWithPath("payment.method").type(JsonFieldType.STRING).description("토스 응답의 결제수단 그대로. 예 `카드`, `간편결제`, `계좌이체`").optional(),
            fieldWithPath("payment.approvedAt").type(JsonFieldType.STRING).description("토스가 승인한 시각").optional(),
            fieldWithPath("payment.receiptUrl").type(JsonFieldType.STRING).description("토스 영수증 주소. 없으면 null").optional(),
            fieldWithPath("allowedActions").type(JsonFieldType.ARRAY)
                .description("지금 할 수 있는 행동. `PENDING_PAYMENT`는 `[PAY, CANCEL]`, `PAID`는 `[CANCEL]`, 그 밖에는 `[]`. 프론트엔드는 이 배열로 버튼을 정한다"),
        )
}
