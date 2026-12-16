package club.happycupcake.commerce.common.jpa

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.cart.domain.Cart
import club.happycupcake.commerce.cart.domain.CartItem
import club.happycupcake.commerce.cart.domain.CartItemRepository
import club.happycupcake.commerce.cart.domain.CartRepository
import club.happycupcake.commerce.catalog.domain.Category
import club.happycupcake.commerce.catalog.domain.CategoryRepository
import club.happycupcake.commerce.catalog.domain.Product
import club.happycupcake.commerce.catalog.domain.ProductImage
import club.happycupcake.commerce.catalog.domain.ProductRepository
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.transaction.support.TransactionTemplate

/**
 * id를 만들 때 채우는 엔티티를 Spring Data `save()`로 저장하면 SELECT 없이 INSERT 한 번이다.
 * id만 보고 새 엔티티인지 가르면 `merge`가 되어, 없는 행을 SELECT로 확인한 뒤 INSERT하고 넘긴 객체 대신 복사본을 돌려준다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class)
class NewEntitySaveTest(
    @Autowired private val userRepository: UserRepository,
    @Autowired private val categoryRepository: CategoryRepository,
    @Autowired private val productRepository: ProductRepository,
    @Autowired private val cartRepository: CartRepository,
    @Autowired private val cartItemRepository: CartItemRepository,
    @Autowired private val entityManager: EntityManager,
    @Autowired private val transactionTemplate: TransactionTemplate,
    @Autowired entityManagerFactory: EntityManagerFactory,
) {

    private val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics

    @Test
    fun `version이 없는 엔티티(Cart, CartItem)는 Persistable로 새 엔티티임을 알려 INSERT 한 번에 저장한다`() {
        val user = userRepository.save(User("cart-${UUID.randomUUID()}@example.com", "장바구니"))
        val product = product()

        transactionTemplate.executeWithoutResult {
            val cart = Cart(user.id)
            assertThat(cart.isNew).isTrue()
            val (savedCart, cartStatements) = countStatements { cartRepository.save(cart) }
            assertThat(savedCart).isSameAs(cart)
            assertThat(cartStatements).isEqualTo(1)
            assertThat(cart.isNew).isFalse()

            val item = CartItem(cartId = cart.id, productId = product.id, quantity = 1)
            val (savedItem, itemStatements) = countStatements { cartItemRepository.save(item) }
            assertThat(savedItem).isSameAs(item)
            assertThat(itemStatements).isEqualTo(1)
        }
    }

    @Test
    fun `version이 있는 엔티티는 version이 null인지로 가려 INSERT 한 번에 저장한다`() {
        transactionTemplate.executeWithoutResult {
            val category = Category("new-${UUID.randomUUID().toString().take(8)}", "새 카테고리", 99)
            val (saved, statements) = countStatements { categoryRepository.save(category) }

            assertThat(saved).isSameAs(category)
            assertThat(statements).isEqualTo(1)
            assertThat(category.version).isEqualTo(0)
        }
    }

    @Test
    fun `DB에서 읽은 엔티티는 새 엔티티가 아니고 다시 저장해도 INSERT하지 않는다`() {
        val user = userRepository.save(User("loaded-${UUID.randomUUID()}@example.com", "읽기"))
        val product = product()
        val itemId =
            transactionTemplate.execute {
                val cart = cartRepository.save(Cart(user.id))
                cartItemRepository.save(CartItem(cartId = cart.id, productId = product.id, quantity = 1)).id
            }!!

        transactionTemplate.executeWithoutResult {
            val loaded = cartItemRepository.findById(itemId).orElseThrow()
            assertThat(loaded.isNew).isFalse()
            loaded.changeQuantity(2)
            val (_, statements) = countStatements { cartItemRepository.save(loaded) }
            assertThat(statements).isEqualTo(1)
        }
        assertThat(cartItemRepository.findById(itemId).orElseThrow().quantity).isEqualTo(2)
    }

    /** [block]과 flush가 DB에 보낸 문장 수. */
    private fun <T> countStatements(block: () -> T): Pair<T, Long> {
        statistics.isStatisticsEnabled = true
        try {
            statistics.clear()
            val result = block()
            entityManager.flush()
            return result to statistics.prepareStatementCount
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }

    private fun product(): Product {
        val category = categoryRepository.save(Category("c-${UUID.randomUUID().toString().take(8)}", "카테고리", 0))
        return productRepository.saveAndFlush(
            Product(
                category = category,
                brand = "브랜드",
                name = "상품",
                description = "설명",
                price = 1_000,
                listPrice = null,
                stockQuantity = 10,
                maxPerOrder = 5,
                images = listOf(ProductImage(url = "https://images.example.com/x.jpg", alt = "", width = 720, height = 900)),
            ),
        )
    }
}
