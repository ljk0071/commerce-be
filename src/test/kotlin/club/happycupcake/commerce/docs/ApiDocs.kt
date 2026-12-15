package club.happycupcake.commerce.docs

import club.happycupcake.commerce.TestcontainersConfiguration
import com.epages.restdocs.apispec.HeaderDescriptorWithType
import com.epages.restdocs.apispec.ResourceDocumentation.headerWithName
import com.epages.restdocs.apispec.ResourceDocumentation.resource
import com.epages.restdocs.apispec.ResourceSnippetParameters
import org.springframework.boot.restdocs.test.autoconfigure.AutoConfigureRestDocs
import org.springframework.boot.restdocs.test.autoconfigure.RestDocsMockMvcConfigurationCustomizer
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.restdocs.mockmvc.MockMvcRestDocumentation
import org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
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
            fieldWithPath("${prefix}id").type(JsonFieldType.NUMBER).description("카테고리 id"),
            fieldWithPath("${prefix}slug").type(JsonFieldType.STRING).description("상품 목록 `category` 필터에 쓰는 값"),
            fieldWithPath("${prefix}name").type(JsonFieldType.STRING).description("카테고리 이름"),
        )

    fun productSummaryFields(prefix: String): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("${prefix}id").type(JsonFieldType.NUMBER).description("상품 id"),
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
}
