package club.happycupcake.commerce.catalog

import club.happycupcake.commerce.common.UuidV7
import club.happycupcake.commerce.docs.ApiDocs.categoryFields
import club.happycupcake.commerce.docs.ApiDocs.document
import club.happycupcake.commerce.docs.ApiDocs.idParameter
import club.happycupcake.commerce.docs.ApiDocs.imageFields
import club.happycupcake.commerce.docs.ApiDocs.pageFields
import club.happycupcake.commerce.docs.ApiDocs.problemFields
import club.happycupcake.commerce.docs.ApiDocs.productSummaryFields
import club.happycupcake.commerce.docs.ApiDocs.validationProblemFields
import club.happycupcake.commerce.docs.ApiDocsTest
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema.Companion.schema
import com.epages.restdocs.apispec.SimpleType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.assertj.MockMvcTester

/** 카탈로그 API 문서. 동작은 [CatalogApiTest]가 확인한다. */
@ApiDocsTest
@Import(CatalogTestData::class)
class CatalogApiDocsTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
) {

    @Test
    fun listCategories() {
        data.category(name = "아우터")

        val result = mvc.perform(get("/api/v1/categories"))

        assertThat(result)
            .hasStatus(HttpStatus.OK)
            .apply(
                document(
                    "listCategories",
                    ResourceSnippetParameters.builder()
                        .tag(TAG)
                        .summary("카테고리 목록")
                        .description("전체 카테고리를 표시 순서대로 준다.")
                        .responseSchema(schema("CategoryResponse"))
                        .responseFields(
                            fieldWithPath("[]").type(JsonFieldType.ARRAY).description("카테고리"),
                            *categoryFields("[]."),
                        )
                        .build(),
                ),
            )
    }

    @Test
    fun listProducts() {
        val category = data.category(name = "아우터")
        data.product(
            category,
            name = "울 코트",
            price = 189_000,
            listPrice = 239_000,
            stockQuantity = 4,
        )
        data.product(category, name = "린넨 재킷", price = 129_000)

        val result =
            mvc.perform(
                get("/api/v1/products")
                    .param("category", category.slug)
                    .param("q", "코트")
                    .param("sort", "NEWEST")
                    .param("page", "0")
                    .param("size", "20"),
            )

        assertThat(result)
            .hasStatus(HttpStatus.OK)
            .apply(
                document(
                    "listProducts",
                    listProducts(
                        *pageFields(),
                        fieldWithPath("content").type(JsonFieldType.ARRAY).description("상품"),
                        *productSummaryFields("content[]."),
                    ),
                ),
            )
    }

    @Test
    fun `listProducts - 범위 밖의 size`() {
        val result = mvc.perform(get("/api/v1/products").param("size", "61"))

        assertThat(result)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .apply(document("listProducts-invalid", listProducts(*validationProblemFields())))
    }

    @Test
    fun getProduct() {
        val product =
            data.product(
                data.category(name = "아우터"),
                name = "울 코트",
                price = 189_000,
                listPrice = 239_000,
                stockQuantity = 4,
                maxPerOrder = 2,
            )

        val result = mvc.perform(get("/api/v1/products/{productId}", product.id))

        assertThat(result)
            .hasStatus(HttpStatus.OK)
            .apply(
                document(
                    "getProduct",
                    getProduct(
                        "ProductDetailResponse",
                        *productSummaryFields(""),
                        fieldWithPath("description")
                            .type(JsonFieldType.STRING)
                            .description("상품 설명. 평문이고 HTML을 넣지 않는다"),
                        fieldWithPath("images")
                            .type(JsonFieldType.ARRAY)
                            .description("사진 전부. 첫 장이 thumbnail과 같다"),
                        *imageFields("images[]"),
                        fieldWithPath("stockQuantity")
                            .type(JsonFieldType.NUMBER)
                            .description("남은 재고"),
                        fieldWithPath("maxPerOrder")
                            .type(JsonFieldType.NUMBER)
                            .description("한 주문에 담을 수 있는 최대 수량"),
                    ),
                ),
            )
    }

    @Test
    fun `getProduct - 없는 상품`() {
        val result = mvc.perform(get("/api/v1/products/{productId}", UuidV7.generate()))

        assertThat(result)
            .hasStatus(HttpStatus.NOT_FOUND)
            .apply(document("getProduct-not-found", getProduct("Problem", *problemFields())))
    }

    private fun listProducts(vararg responseFields: FieldDescriptor): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("상품 목록")
            .description(
                "데스크톱 페이지네이션과 모바일 무한 스크롤이 같이 쓴다. 같은 조건이면 순서가 늘 같고, 동점은 id 내림차순이다. " +
                    "마지막 페이지를 넘는 page는 빈 content와 정상 page 정보를 준다. 범위 밖의 page, size는 잘라 쓰지 않고 400이다.",
            )
            .queryParameters(
                parameterWithName("page")
                    .type(SimpleType.INTEGER)
                    .description("페이지 번호. 0부터, 기본 0")
                    .optional(),
                parameterWithName("size")
                    .type(SimpleType.INTEGER)
                    .description("페이지 크기. 1에서 60, 기본 20")
                    .optional(),
                parameterWithName("category")
                    .type(SimpleType.STRING)
                    .description("카테고리 slug. 없는 slug면 빈 페이지")
                    .optional(),
                parameterWithName("q")
                    .type(SimpleType.STRING)
                    .description("상품명 부분 일치 검색어. 대소문자를 가리지 않는다. 앞뒤 공백을 빼고 비면 무시한다. 100자까지")
                    .optional(),
                parameterWithName("sort")
                    .type(SimpleType.STRING)
                    .description("`NEWEST`(기본, 최신순), `PRICE_ASC`, `PRICE_DESC`. 모두 동점이면 id 내림차순")
                    .optional(),
            )
            .responseSchema(
                schema(
                    if (responseFields.any { it.path == "content" }) "ProductPageResponse"
                    else "Problem",
                ),
            )
            .responseFields(*responseFields)
            .build()

    private fun getProduct(
        responseSchema: String,
        vararg responseFields: FieldDescriptor,
    ): ResourceSnippetParameters =
        ResourceSnippetParameters.builder()
            .tag(TAG)
            .summary("상품 상세")
            .description("없는 상품이면 404 `NOT_FOUND`, id가 1보다 작거나 숫자가 아니면 400 `VALIDATION_FAILED`다.")
            .pathParameters(
                idParameter("productId", "상품 id"),
            )
            .responseSchema(schema(responseSchema))
            .responseFields(*responseFields)
            .build()

    private companion object {
        const val TAG = "카탈로그"
    }
}
