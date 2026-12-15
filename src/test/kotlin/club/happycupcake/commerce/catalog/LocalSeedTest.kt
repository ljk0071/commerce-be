package club.happycupcake.commerce.catalog

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.catalog.domain.CategoryRepository
import club.happycupcake.commerce.catalog.domain.ProductRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.assertj.MockMvcTester

/**
 * local 프로필의 시드(db/seed)가 BACKEND_GUIDE "호환성 확인"의 조건을 채우는지 본다. 프론트엔드 e2e가 이 데이터에 기댄다.
 * 다른 테스트가 만든 데이터와 섞이지 않게 시드가 넣은 카테고리 slug와 상품 id로 센다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class LocalSeedTest(
    @Autowired private val mvc: MockMvcTester,
    @Autowired private val categoryRepository: CategoryRepository,
    @Autowired private val productRepository: ProductRepository,
) {

    private val seedSlugs = setOf("outer", "top", "bottom", "shoes", "bag", "accessory")

    @Test
    fun `카테고리 6개와 상품 45개 이상이 있다`() {
        assertThat(categoryRepository.findAll().map { it.slug }).containsAll(seedSlugs)
        assertThat(seedProducts()).hasSize(120)
    }

    @Test
    fun `재고가 1인 상품과 재고가 2 이상 maxPerOrder 이하인 상품이 있다`() {
        val products = seedProducts()

        assertThat(products).anyMatch { it.stockQuantity == 1 }
        assertThat(products).anyMatch { it.stockQuantity in 2..it.maxPerOrder }
    }

    @Test
    fun `size 20으로 3페이지 이상이다`() {
        val result = mvc.get().uri("/api/v1/products").param("size", "20").param("page", "2").exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.content").asArray().isNotEmpty()
    }

    @Test
    fun `데모 사용자로 로그인할 수 있다`() {
        val xsrf = mvc.get().uri("/api/v1/categories").exchange().response.getCookie("XSRF-TOKEN")!!

        val result = mvc.post().uri("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"email":"demo@example.com","password":"demo1234!"}""")
            .header("X-XSRF-TOKEN", xsrf.value)
            .cookie(xsrf)
            .exchange()

        assertThat(result).hasStatus(HttpStatus.OK)
        assertThat(result).bodyJson().extractingPath("$.user.name").isEqualTo("데모 사용자")
    }

    /** 시드 상품은 id 1~120이다. 다른 테스트가 만든 상품은 그 뒤 id를 받는다. */
    private fun seedProducts() = productRepository.findAllById((1L..120L).toList())
}
