package club.happycupcake.commerce.catalog

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.common.UuidV7
import com.jayway.jsonpath.JsonPath
import jakarta.persistence.EntityManagerFactory
import java.net.URLDecoder
import java.time.Instant
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.springframework.test.web.servlet.assertj.MvcTestResult

/** 카테고리와 상품 조회. 규칙은 BACKEND_GUIDE "값 형식"과 "페이지"를 따른다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, CatalogTestData::class)
class CatalogApiTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val data: CatalogTestData,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val entityManagerFactory: EntityManagerFactory,
) {

    @Test
    fun `목록은 상품 수와 상관없이 쿼리 몇 개로 끝난다`() {
        val category = data.category()
        repeat(20) { data.product(category) }
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        statistics.clear()

        assertThat(ids(list("category=${category.slug}&size=20"))).hasSize(20)

        // 상품과 카테고리, 전체 개수, 사진(IN으로 한 번)
        assertThat(statistics.prepareStatementCount).isBetween(2L, 3L)
        statistics.isStatisticsEnabled = false
    }

    @Test
    fun `카테고리는 표시 순서대로 온다`() {
        val second = data.category(name = "둘째", displayOrder = 1_000_002)
        val first = data.category(name = "첫째", displayOrder = 1_000_001)

        val result = mvc.get().uri("/api/v1/categories").exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        val slugs = JsonPath.read<List<String>>(result.response.contentAsString, "$[*].slug")
        assertThat(slugs).containsSubsequence(first.slug, second.slug)
    }

    @Test
    fun `목록 기본 정렬은 최신순이고 같은 시각이면 id 내림차순이다`() {
        val category = data.category()
        val old = data.product(category, name = "오래된")
        val tieA = data.product(category, name = "동시A")
        val tieB = data.product(category, name = "동시B")
        setCreatedAt(old.id, Instant.parse("2026-01-01T00:00:00Z"))
        setCreatedAt(tieA.id, Instant.parse("2026-02-01T00:00:00Z"))
        setCreatedAt(tieB.id, Instant.parse("2026-02-01T00:00:00Z"))

        val result = list("category=${category.slug}")

        assertThat(ids(result)).containsExactly(tieB.id, tieA.id, old.id)
    }

    @Test
    fun `가격 정렬도 같은 가격이면 id 내림차순이다`() {
        val category = data.category()
        val cheapA = data.product(category, price = 1_000)
        val cheapB = data.product(category, price = 1_000)
        val expensive = data.product(category, price = 9_000)

        assertThat(ids(list("category=${category.slug}&sort=PRICE_ASC")))
            .containsExactly(cheapB.id, cheapA.id, expensive.id)
        assertThat(ids(list("category=${category.slug}&sort=PRICE_DESC")))
            .containsExactly(expensive.id, cheapB.id, cheapA.id)
    }

    @Test
    fun `동점이 많아도 페이지를 이어 붙이면 모든 상품이 한 번씩 나온다`() {
        val category = data.category()
        val products = (1..7).map { data.product(category, price = 5_000) }
        products.forEach { setCreatedAt(it.id, Instant.parse("2026-03-01T00:00:00Z")) }

        val seen =
            (0..3).flatMap { page ->
                val result = list("category=${category.slug}&size=2&page=$page")
                assertThat(result).bodyJson().extractingPath("$.page.totalElements").isEqualTo(7)
                assertThat(result).bodyJson().extractingPath("$.page.totalPages").isEqualTo(4)
                ids(result)
            }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(products.map { it.id })
    }

    @Test
    fun `마지막 페이지를 넘으면 빈 content와 정상 메타데이터다`() {
        val category = data.category()
        data.product(category)

        val result = list("category=${category.slug}&page=5&size=20")

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.content").asArray().isEmpty()
        assertThat(result).bodyJson().extractingPath("$.page.number").isEqualTo(5)
        assertThat(result).bodyJson().extractingPath("$.page.size").isEqualTo(20)
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").isEqualTo(1)
        assertThat(result).bodyJson().extractingPath("$.page.totalPages").isEqualTo(1)
    }

    @Test
    fun `범위 밖의 page, size와 모르는 sort는 400 VALIDATION_FAILED다`() {
        for (query in listOf("size=0", "size=61", "page=-1", "sort=CHEAPEST", "page=abc")) {
            val result = list(query)
            assertThat(result).describedAs(query).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result)
                .describedAs(query)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo("VALIDATION_FAILED")
            assertThat(result)
                .describedAs(query)
                .bodyJson()
                .extractingPath("$.errors[0].field")
                .isEqualTo(query.substringBefore("="))
        }
    }

    @Test
    fun `검색어는 상품명 부분 일치이고 대소문자를 가리지 않으며 앞뒤 공백을 무시한다`() {
        val category = data.category()
        val linen = data.product(category, name = "Linen 셔츠")
        data.product(category, name = "울 코트")

        assertThat(ids(list("category=${category.slug}&q=%20LINEN%20"))).containsExactly(linen.id)
        assertThat(ids(list("category=${category.slug}&q=%20%20"))).hasSize(2)
    }

    @Test
    fun `검색어의 퍼센트와 밑줄은 글자 그대로 찾는다`() {
        val category = data.category()
        val percent = data.product(category, name = "100% 면")
        data.product(category, name = "1000 면")

        assertThat(ids(list("category=${category.slug}&q=0%25"))).containsExactly(percent.id)
        assertThat(ids(list("category=${category.slug}&q=_"))).isEmpty()
    }

    @Test
    fun `101자 검색어는 400이다`() {
        val result = list("q=${"가".repeat(101)}")

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("q")
    }

    @Test
    fun `없는 카테고리 slug는 200과 빈 페이지다`() {
        val result = list("category=no-such-category")

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.content").asArray().isEmpty()
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").isEqualTo(0)
    }

    @Test
    fun `할인하지 않는 상품은 listPrice와 discountRate를 빼고, 할인 중이면 내림한 할인율을 준다`() {
        val category = data.category()
        val plain = data.product(category, price = 10_000)
        val discounted = data.product(category, price = 6_670, listPrice = 10_000)

        val plainJson =
            mvc.get().uri("/api/v1/products/{id}", plain.id).exchange().response.contentAsString
        assertThat(plainJson).doesNotContain("listPrice").doesNotContain("discountRate")

        val result = mvc.get().uri("/api/v1/products/{id}", discounted.id).exchange()
        assertThat(result).bodyJson().extractingPath("$.price.amount").isEqualTo(6_670)
        assertThat(result).bodyJson().extractingPath("$.price.currency").isEqualTo("KRW")
        assertThat(result).bodyJson().extractingPath("$.listPrice.amount").isEqualTo(10_000)
        assertThat(result).bodyJson().extractingPath("$.discountRate").isEqualTo(33)
    }

    @Test
    fun `재고가 10개 이상이면 IN_STOCK, 1에서 9개면 LOW_STOCK, 0개면 SOLD_OUT이다`() {
        val category = data.category()
        val expected = mapOf(10 to "IN_STOCK", 9 to "LOW_STOCK", 1 to "LOW_STOCK", 0 to "SOLD_OUT")

        for ((stock, status) in expected) {
            val product = data.product(category, stockQuantity = stock)
            assertThat(mvc.get().uri("/api/v1/products/{id}", product.id).exchange())
                .describedAs("stock $stock")
                .bodyJson()
                .extractingPath("$.stockStatus")
                .isEqualTo(status)
        }
    }

    @Test
    fun `상세는 사진 전부와 재고, 주문 한도를 주고 첫 사진이 대표 사진이다`() {
        val product =
            data.product(
                data.category(name = "아우터"),
                name = "코트",
                stockQuantity = 3,
                maxPerOrder = 2,
            )

        val result = mvc.get().uri("/api/v1/products/{id}", product.id).exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.images").asArray().hasSize(2)
        assertThat(result)
            .bodyJson()
            .extractingPath("$.thumbnail.url")
            .asString()
            .endsWith("-1.jpg")
        assertThat(result).bodyJson().extractingPath("$.thumbnail.alt").isEqualTo("코트 앞")
        assertThat(result).bodyJson().extractingPath("$.stockQuantity").isEqualTo(3)
        assertThat(result).bodyJson().extractingPath("$.maxPerOrder").isEqualTo(2)
        assertThat(result).bodyJson().extractingPath("$.category.name").isEqualTo("아우터")
    }

    @Test
    fun `없는 상품은 404, UUID가 아닌 id는 400이다`() {
        assertThat(mvc.get().uri("/api/v1/products/{id}", UuidV7.generate()).exchange())
            .hasStatus(HttpStatus.NOT_FOUND)
        for (id in listOf("0", "abc", "01a05a43-fc00-7000-8200", "01a05a43-fc00-7000-8200-0000000000zz")) {
            val result = mvc.get().uri("/api/v1/products/$id").exchange()
            assertThat(result).describedAs(id).hasStatus(HttpStatus.BAD_REQUEST)
            assertThat(result)
                .describedAs(id)
                .bodyJson()
                .extractingPath("$.errors[0].field")
                .isEqualTo("productId")
        }
    }

    /** [query]는 `a=b&c=d` 꼴이고 값은 URL 인코딩한 문자열이다. */
    private fun list(query: String): MvcTestResult {
        val request = mvc.get().uri("/api/v1/products")
        for (pair in query.split("&")) {
            request.param(
                pair.substringBefore("="),
                URLDecoder.decode(pair.substringAfter("="), Charsets.UTF_8),
            )
        }
        return request.exchange()
    }

    private fun ids(result: MvcTestResult): List<UUID> {
        assertThat(result).hasStatus(HttpStatus.OK)
        return JsonPath.read<List<String>>(result.response.contentAsString, "$.content[*].id").map(UUID::fromString)
    }

    private fun setCreatedAt(id: UUID, at: Instant) {
        jdbc.update(
            "update products set created_at = ? where id = ?",
            java.sql.Timestamp.from(at),
            id,
        )
    }
}
